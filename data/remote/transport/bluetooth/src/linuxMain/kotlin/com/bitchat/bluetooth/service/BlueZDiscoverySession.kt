package com.bitchat.bluetooth.service

import cnames.structs.DBusConnection
import cnames.structs.DBusMessage
import com.bitchat.bluetooth.protocol.logError
import com.bitchat.bluetooth.protocol.logInfo
import dbus.*
import kotlin.concurrent.AtomicInt
import kotlinx.cinterop.*
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.async
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.posix.getenv

/**
 * Discovery the app asks BlueZ for itself, when the session gattlib started is gone.
 *
 * BlueZ frees every discovery session when the adapter powers off and starts none when it comes
 * back, and gattlib cannot be asked to scan again: its disable returns at once while BlueZ is not
 * discovering, and enabling again would leave its first signal handlers connected for good. Those
 * handlers watch BlueZ's object manager, not a session, so they deliver what any session finds.
 *
 * A discovery session lasts as long as the connection that asked for it, so this one is kept for
 * the life of the process: a private connection (see [BlueZDeviceBus] for why not the shared one),
 * opened when first needed and again when it was lost, used only on its own thread. Nothing reads
 * from it but the replies waited for here, and what else arrives is dropped before each use.
 *
 * Nothing in here throws: a failure is one log line.
 */
@OptIn(ExperimentalForeignApi::class)
internal object BlueZDiscoverySession {
    private const val TAG = "BLUEZ_SCAN"
    private const val STEP_TIMEOUT_MS = 5_000
    private const val CALL_LIMIT_MS = 15_000L
    private const val SYSTEM_BUS_ADDRESS = "unix:path=/run/dbus/system_bus_socket"
    private const val ADAPTER_PATH = "/org/bluez/hci0"
    private const val IN_PROGRESS = "org.bluez.Error.InProgress"

    @OptIn(ExperimentalCoroutinesApi::class, DelicateCoroutinesApi::class)
    private val thread by lazy { newSingleThreadContext("bluez-discovery") }

    // 1 while a request is on that thread, whether or not anybody still waits for it.
    private val running = AtomicInt(0)

    // Only touched on [thread].
    private var connection: CPointer<DBusConnection>? = null

    /**
     * Ask BlueZ to discover devices with [serviceUuid], the filter gattlib sets. True when BlueZ
     * started discovery for this connection or already had; false when it refused; null when the
     * request could not be made, did not finish within [CALL_LIMIT_MS], or an earlier one still
     * runs.
     */
    @OptIn(DelicateCoroutinesApi::class)
    suspend fun resume(serviceUuid: String): Boolean? {
        if (!running.compareAndSet(0, 1)) {
            logInfo(TAG, "An earlier request for discovery has not returned; not asking again yet")
            return null
        }
        // Not a child of the caller: a caller that stops waiting must not then wait for this.
        val work = GlobalScope.async(thread) {
            try {
                ask(serviceUuid)
            } catch (t: Throwable) {
                logError(TAG, "Could not ask BlueZ for discovery: ${t.message ?: t::class.simpleName}")
                null
            } finally {
                running.value = 0
            }
        }
        return withTimeoutOrNull(CALL_LIMIT_MS) { work.await() } ?: run {
            if (work.isActive) logInfo(TAG, "BlueZ did not answer the request for discovery within ${CALL_LIMIT_MS}ms")
            null
        }
    }

    private fun ask(serviceUuid: String): Boolean? {
        val bus = keptConnection() ?: return null
        dropUnread(bus)
        val filterError = call(bus, "SetDiscoveryFilter") { message -> appendUuidFilter(message, serviceUuid) }
            ?: return null
        if (filterError.isNotEmpty()) {
            logError(TAG, "BlueZ refused the discovery filter: $filterError")
            return false
        }
        val startError = call(bus, "StartDiscovery") { true } ?: return null
        return when {
            startError.isEmpty() -> true
            startError.startsWith(IN_PROGRESS) -> true
            else -> {
                logError(TAG, "BlueZ refused to start discovery: $startError")
                false
            }
        }
    }

    private fun keptConnection(): CPointer<DBusConnection>? {
        connection?.let { kept ->
            if (dbus_connection_get_is_connected(kept) != 0u) return kept
            logInfo(TAG, "The connection discovery was asked on is gone; opening another")
            connection = null
            dbus_connection_close(kept)
            dbus_connection_unref(kept)
        }
        return memScoped {
            val error = alloc<DBusError>()
            dbus_error_init(error.ptr)
            val address = getenv("DBUS_SYSTEM_BUS_ADDRESS")?.toKString() ?: SYSTEM_BUS_ADDRESS
            val opened = dbus_connection_open_private(address.cstr.ptr, error.ptr)
            if (opened == null || dbus_error_is_set(error.ptr) != 0u) {
                logError(TAG, "Could not open BlueZ's system bus: ${takeError(error.ptr)}")
                opened?.let {
                    dbus_connection_close(it)
                    dbus_connection_unref(it)
                }
                return@memScoped null
            }
            // Before anything else: libdbus would exit the process when this connection drops.
            dbus_connection_set_exit_on_disconnect(opened, 0u)
            if (helloError(opened) != "") {
                dbus_connection_close(opened)
                dbus_connection_unref(opened)
                return@memScoped null
            }
            connection = opened
            opened
        }
    }

    private fun dropUnread(bus: CPointer<DBusConnection>) {
        while (true) {
            val message = dbus_connection_pop_message(bus) ?: return
            dbus_message_unref(message)
        }
    }

    private fun helloError(bus: CPointer<DBusConnection>): String? = memScoped {
        val message = dbus_message_new_method_call(
            "org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "Hello"
        ) ?: return@memScoped null
        blockingCall(bus, message, "Hello").also { if (it != "") logError(TAG, "BlueZ's system bus did not take Hello: $it") }
    }

    /**
     * Call [member] on the adapter: "" when BlueZ answered with a method return, the error name and
     * message when it answered with an error, null when it did not answer.
     */
    private fun call(
        bus: CPointer<DBusConnection>,
        member: String,
        append: (CPointer<DBusMessage>) -> Boolean
    ): String? {
        val message = dbus_message_new_method_call("org.bluez", ADAPTER_PATH, "org.bluez.Adapter1", member) ?: run {
            logError(TAG, "Could not create BlueZ $member request")
            return null
        }
        if (!append(message)) {
            dbus_message_unref(message)
            logError(TAG, "Could not build BlueZ $member request")
            return null
        }
        return blockingCall(bus, message, member)
    }

    private fun blockingCall(bus: CPointer<DBusConnection>, message: CPointer<DBusMessage>, member: String): String? = memScoped {
        val error = alloc<DBusError>()
        dbus_error_init(error.ptr)
        val reply = try {
            dbus_connection_send_with_reply_and_block(bus, message, STEP_TIMEOUT_MS, error.ptr)
        } finally {
            dbus_message_unref(message)
        }
        reply?.let { dbus_message_unref(it) }
        if (dbus_error_is_set(error.ptr) == 0u) return@memScoped if (reply == null) null else ""
        val name = error.name?.toKString() ?: "unknown error"
        val text = takeError(error.ptr)
        // libdbus reports its own time-out and a dropped connection as errors too; neither is BlueZ's answer.
        if (name == "org.freedesktop.DBus.Error.NoReply" || name == "org.freedesktop.DBus.Error.Disconnected") {
            logInfo(TAG, "No answer to $member: $text")
            null
        } else {
            "$name: $text"
        }
    }

    /**
     * Append `{"UUIDs": [serviceUuid]}`; false when libdbus could not, with every container it had
     * opened abandoned, as its iterator rules require before the message is dropped.
     */
    private fun appendUuidFilter(message: CPointer<DBusMessage>, serviceUuid: String): Boolean = memScoped {
        val open = ArrayDeque<Pair<CPointer<DBusMessageIter>, CPointer<DBusMessageIter>>>()
        fun fail(): Boolean {
            while (open.isNotEmpty()) {
                val (parent, sub) = open.removeLast()
                dbus_message_iter_abandon_container(parent, sub)
            }
            return false
        }
        fun openIn(parent: CPointer<DBusMessageIter>, type: Int, signature: String?): CPointer<DBusMessageIter>? {
            val sub = alloc<DBusMessageIter>().ptr
            if (dbus_message_iter_open_container(parent, type, signature, sub) == 0u) return null
            open.addLast(parent to sub)
            return sub
        }
        fun closeLast(): Boolean {
            val (parent, sub) = open.removeLast()
            // A failed close has closed the sub-iterator all the same; only those outside it are left.
            return dbus_message_iter_close_container(parent, sub) != 0u
        }
        fun appendString(iter: CPointer<DBusMessageIter>, value: String): Boolean {
            val text = alloc<CPointerVar<ByteVar>>()
            text.value = value.cstr.ptr
            return dbus_message_iter_append_basic(iter, DBUS_TYPE_STRING, text.ptr) != 0u
        }

        val root = alloc<DBusMessageIter>()
        dbus_message_iter_init_append(message, root.ptr)
        val dict = openIn(root.ptr, DBUS_TYPE_ARRAY, "{sv}") ?: return@memScoped fail()
        val entry = openIn(dict, DBUS_TYPE_DICT_ENTRY, null) ?: return@memScoped fail()
        if (!appendString(entry, "UUIDs")) return@memScoped fail()
        val variant = openIn(entry, DBUS_TYPE_VARIANT, "as") ?: return@memScoped fail()
        val array = openIn(variant, DBUS_TYPE_ARRAY, "s") ?: return@memScoped fail()
        if (!appendString(array, serviceUuid)) return@memScoped fail()
        while (open.isNotEmpty()) if (!closeLast()) return@memScoped fail()
        true
    }

    private fun takeError(error: CPointer<DBusError>): String {
        if (dbus_error_is_set(error) == 0u) return "Unknown error"
        val message = error.pointed.message?.toKString() ?: "Unknown error"
        dbus_error_free(error)
        return message
    }
}
