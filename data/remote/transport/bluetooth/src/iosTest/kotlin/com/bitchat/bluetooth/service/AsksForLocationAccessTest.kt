package com.bitchat.bluetooth.service

import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusDenied
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.CoreLocation.kCLAuthorizationStatusRestricted
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AsksForLocationAccessTest {
    @Test
    fun `asking is called for while the permission is undecided`() {
        assertTrue(asksForLocationAccess(servicesEnabled = true, status = kCLAuthorizationStatusNotDetermined))
    }

    @Test
    fun `asking is not called for once the permission is decided`() {
        assertFalse(asksForLocationAccess(servicesEnabled = true, status = kCLAuthorizationStatusDenied))
        assertFalse(asksForLocationAccess(servicesEnabled = true, status = kCLAuthorizationStatusRestricted))
        assertFalse(asksForLocationAccess(servicesEnabled = true, status = kCLAuthorizationStatusAuthorizedWhenInUse))
    }

    @Test
    fun `asking is not called for while location is off for the whole device`() {
        assertFalse(asksForLocationAccess(servicesEnabled = false, status = kCLAuthorizationStatusNotDetermined))
    }
}
