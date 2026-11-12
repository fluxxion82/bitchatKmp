package com.bitchat.screens.location

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import platform.CoreLocation.CLLocationManager
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString

@Composable
actual fun rememberLocationSettingsLauncher(onReturn: () -> Unit): () -> Unit {
    val currentOnReturn by rememberUpdatedState(onReturn)
    val trip = remember { ReturnToApp(NSNotificationCenter.defaultCenter) { currentOnReturn() } }
    val manager = remember { CLLocationManager() }

    DisposableEffect(trip) {
        trip.start()
        onDispose { trip.stop() }
    }

    return remember(trip, manager) {
        {
            trip.leaveThenReturn { left ->
                when (locationSettingsStep(manager.authorizationStatus)) {
                    LocationSettingsStep.AskPermission -> {
                        manager.requestWhenInUseAuthorization()
                        left(true)
                    }

                    LocationSettingsStep.OpenSettings -> openAppSettings(left)
                }
            }
        }
    }
}

private fun openAppSettings(opened: (Boolean) -> Unit) {
    val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString)
    if (url == null) {
        opened(false)
        return
    }
    UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any?>(), opened)
}
