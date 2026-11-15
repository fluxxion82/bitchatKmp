package com.bitchat.bluetooth.manager

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * What BlueZ last reported about the adapter's power and discovery, and what the app has to ask for
 * again because of it.
 *
 * BlueZ frees every discovery session when the adapter powers off and starts none when it comes back
 * (`adapter_stop`), so an adapter that went off has no discovery, whatever the signal said. It keeps
 * the advertisement it was given, but the kernel's attempt to turn it on again can fail and nobody
 * tries again: a power return is when the app registers it anew.
 *
 * Pure bookkeeping: reports come in on the D-Bus dispatch thread in the order BlueZ sent them and
 * the reconciliation loop reads, hence the lock. Times are milliseconds from a clock that only goes
 * forward.
 */
class AdapterWatch(
    private val resumeAfterMs: Long = RESUME_AFTER_MS,
    private val resumeEveryMs: Long = RESUME_EVERY_MS
) {
    private val lock = SynchronizedObject()
    private var powered: Boolean? = null
    private var discovering: Boolean? = null
    private var stoppedAt = 0L
    private var cameBackSinceStopped = false
    private var powerReturnOwed = false
    private var lastAskedAt: Long? = null

    /** A `PropertiesChanged` of the adapter at [now]; a property the signal does not carry is null. */
    fun onChanged(powered: Boolean?, discovering: Boolean?, now: Long): Unit = synchronized(lock) {
        if (powered == false) {
            this.powered = false
            noteDiscovering(false, now)
        } else if (discovering != null) {
            noteDiscovering(discovering, now)
        }
        if (powered == true) {
            if (this.powered == false) {
                powerReturnOwed = true
                if (this.discovering == false) cameBackSinceStopped = true
                lastAskedAt = null
            }
            this.powered = true
        }
    }

    private fun noteDiscovering(value: Boolean, now: Long) {
        if (value) {
            discovering = true
            return
        }
        if (discovering != false) {
            stoppedAt = now
            cameBackSinceStopped = false
        }
        discovering = false
    }

    /** True once for each time the adapter came back after it was off, and only while it is on. */
    fun takePowerReturn(): Boolean = synchronized(lock) {
        if (!powerReturnOwed || powered != true) return@synchronized false
        powerReturnOwed = false
        true
    }

    /**
     * True when discovery should be asked for at [now]: it stopped and is not reported again, the
     * adapter is not off, and either the adapter came back since it stopped or [resumeAfterMs] have
     * passed. Not twice within [resumeEveryMs] while the adapter stays on.
     */
    fun discoveryDue(now: Long): Boolean = synchronized(lock) {
        if (discovering != false || powered == false) return@synchronized false
        if (!cameBackSinceStopped && now - stoppedAt < resumeAfterMs) return@synchronized false
        lastAskedAt?.let { if (now - it < resumeEveryMs) return@synchronized false }
        lastAskedAt = now
        true
    }

    /** ` adapter=on|off|? scan=yes|no|?` for the link status line. */
    fun statusText(): String = synchronized(lock) {
        val adapter = when (powered) { true -> "on"; false -> "off"; null -> "?" }
        val scan = when (discovering) { true -> "yes"; false -> "no"; null -> "?" }
        " adapter=$adapter scan=$scan"
    }

    companion object {
        const val RESUME_AFTER_MS = 30_000L
        const val RESUME_EVERY_MS = 30_000L
    }
}
