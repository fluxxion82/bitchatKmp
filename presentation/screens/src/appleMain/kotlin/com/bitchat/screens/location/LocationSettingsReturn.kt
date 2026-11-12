package com.bitchat.screens.location

import platform.CoreLocation.CLAuthorizationStatus
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.Foundation.NSNotificationCenter
import platform.UIKit.UIApplicationDidBecomeActiveNotification

internal enum class LocationSettingsStep { AskPermission, OpenSettings }

// Settings has no switch to flip until the system prompt has been answered once.
internal fun locationSettingsStep(status: CLAuthorizationStatus): LocationSettingsStep =
    if (status == kCLAuthorizationStatusNotDetermined) LocationSettingsStep.AskPermission
    else LocationSettingsStep.OpenSettings

/** Calls [onReturn] once when the app is active again after [leaveThenReturn]. UIKit posts on the main thread. */
internal class ReturnToApp(
    private val center: NSNotificationCenter,
    private val onReturn: () -> Unit,
) {
    private var waiting = false
    private var observer: Any? = null

    fun start() {
        if (observer != null) return
        observer = center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, null) { finish() }
    }

    fun stop() {
        observer?.let(center::removeObserver)
        observer = null
        waiting = false
    }

    /** [leave] reports whether the app is on its way out; if not, the return is reported at once. */
    fun leaveThenReturn(leave: ((Boolean) -> Unit) -> Unit) {
        waiting = true
        leave { left -> if (!left) finish() }
    }

    private fun finish() {
        if (!waiting) return
        waiting = false
        onReturn()
    }
}
