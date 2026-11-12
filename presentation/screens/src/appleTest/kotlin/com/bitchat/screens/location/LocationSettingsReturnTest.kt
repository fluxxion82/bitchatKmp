package com.bitchat.screens.location

import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusDenied
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.CoreLocation.kCLAuthorizationStatusRestricted
import platform.Foundation.NSNotificationCenter
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import kotlin.test.Test
import kotlin.test.assertEquals

class LocationSettingsReturnTest {
    private val center = NSNotificationCenter()
    private var returns = 0
    private val trip = ReturnToApp(center) { returns++ }

    private fun becomeActive() = center.postNotificationName(UIApplicationDidBecomeActiveNotification, null)

    private fun leave(left: Boolean = true, onLeave: () -> Unit = {}) =
        trip.leaveThenReturn { didLeave ->
            onLeave()
            didLeave(left)
        }

    // --- what the launcher does for each authorization status ---

    @Test
    fun `an undecided permission is asked for and not sent to Settings`() {
        assertEquals(LocationSettingsStep.AskPermission, locationSettingsStep(kCLAuthorizationStatusNotDetermined))
    }

    @Test
    fun `a decided permission is changed in Settings`() {
        listOf(
            kCLAuthorizationStatusDenied,
            kCLAuthorizationStatusRestricted,
            kCLAuthorizationStatusAuthorizedWhenInUse,
            kCLAuthorizationStatusAuthorizedAlways,
        ).forEach { status ->
            assertEquals(LocationSettingsStep.OpenSettings, locationSettingsStep(status), "status $status")
        }
    }

    // --- when the app is back ---

    @Test
    fun `coming back after leaving reports once`() {
        trip.start()

        leave()
        becomeActive()

        assertEquals(1, returns)
    }

    @Test
    fun `coming back again does not report again`() {
        trip.start()

        leave()
        becomeActive()
        becomeActive()

        assertEquals(1, returns)
    }

    @Test
    fun `an app that never left reports nothing`() {
        trip.start()

        becomeActive()

        assertEquals(0, returns)
    }

    @Test
    fun `a second leave reports a second return`() {
        trip.start()

        leave()
        becomeActive()
        leave()
        becomeActive()

        assertEquals(2, returns)
    }

    @Test
    fun `a leave that did not happen reports at once and only once`() {
        trip.start()

        leave(left = false)
        assertEquals(1, returns)

        becomeActive()
        assertEquals(1, returns)
    }

    @Test
    fun `a return during the leave is still reported`() {
        trip.start()

        leave(onLeave = ::becomeActive)

        assertEquals(1, returns)
    }

    @Test
    fun `a stopped trip reports nothing`() {
        trip.start()
        leave()

        trip.stop()
        becomeActive()

        assertEquals(0, returns)
    }

    @Test
    fun `a stopped trip that is started again reports again`() {
        trip.start()
        trip.stop()
        trip.start()

        leave()
        becomeActive()

        assertEquals(1, returns)
    }
}
