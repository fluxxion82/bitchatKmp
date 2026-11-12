package com.bitchat.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material.navigation.ModalBottomSheetLayout
import androidx.compose.material.navigation.bottomSheet
import androidx.compose.material.navigation.rememberBottomSheetNavigator
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import com.bitchat.domain.app.model.BatteryOptimizationStatus
import com.bitchat.viewmodel.navigation.BluetoothDisabled
import com.bitchat.viewmodel.navigation.Chat
import com.bitchat.viewmodel.navigation.LocationNotes
import com.bitchat.viewmodel.navigation.LocationServicesDisabled
import com.bitchat.viewmodel.navigation.MainNavigation
import com.bitchat.viewmodel.navigation.OptimizationsSuggested
import com.bitchat.viewmodel.navigation.PermissionsRequest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What Back finds under the page in view once a gate (a missing permission, Bluetooth or location
 * off, battery optimization) has let the app through. The graph has the app's routes and nesting
 * with empty pages; the navigation is the app's own.
 */
@OptIn(ExperimentalTestApi::class)
class GatePagesBackStackTest {
    private lateinit var navController: NavHostController

    @Test
    fun `the chat after the location page leaves no gate page under it`() = runComposeUiTest {
        show(LocationServicesDisabled, Chat("mesh"))

        assertEquals(listOf("Chat", "Chat"), pagesFromTheTop())
    }

    @Test
    fun `the chat after the permissions and battery pages leaves neither under it`() = runComposeUiTest {
        show(PermissionsRequest, OptimizationsSuggested(BatteryOptimizationStatus.ENABLED), Chat("mesh"))

        assertEquals(listOf("Chat", "Chat"), pagesFromTheTop())
    }

    @Test
    fun `a gate that closed during a chat goes when the chat is back`() = runComposeUiTest {
        show(Chat("9q8yy"), BluetoothDisabled, Chat("9q8yy"))

        assertEquals(listOf("Chat", "Chat", "Chat"), pagesFromTheTop())
    }

    @Test
    fun `the notes sheet after the location page leaves no gate page under it`() = runComposeUiTest {
        show(LocationServicesDisabled, LocationNotes)

        assertEquals(listOf("LocationNotes", "Chat"), pagesFromTheTop())
    }

    @Test
    fun `one gate after another keeps the first until the app is let through`() = runComposeUiTest {
        show(LocationServicesDisabled, BluetoothDisabled)

        assertEquals(listOf("BluetoothDisabled", "LocationServicesDisabled", "Chat"), pagesFromTheTop())
    }

    private fun ComposeUiTest.show(vararg events: MainNavigation) {
        setContent {
            val sheets = rememberBottomSheetNavigator()
            navController = rememberNavController(sheets)
            ModalBottomSheetLayout(sheets) {
                NavHost(navController, startDestination = Routes.Home) {
                    navigation<Routes.Welcome>(startDestination = Routes.Permissions) {
                        composable<Routes.Permissions> {}
                        composable<Routes.PermissionsError> {}
                        composable<Routes.BluetoothDisabled> {}
                        composable<Routes.LocationServicesDisabled> {}
                        composable<Routes.BatteryOptimization> {}
                    }
                    navigation<Routes.Home>(startDestination = Routes.Chat("")) {
                        composable<Routes.Chat> {}
                        bottomSheet<Routes.Settings> { Box(Modifier.height(48.dp)) }
                        bottomSheet<Routes.Locations> { Box(Modifier.height(48.dp)) }
                        bottomSheet<Routes.LocationNotes> { Box(Modifier.height(48.dp)) }
                    }
                }
            }
        }
        events.forEach { event -> runOnIdle { navController.follow(event) } }
        waitForIdle()
    }

    private fun ComposeUiTest.pagesFromTheTop(): List<String> = runOnIdle {
        buildList {
            do {
                add(navController.currentDestination!!.route!!.substringAfterLast('.').substringBefore('/'))
            } while (navController.popBackStack())
        }
    }
}
