package com.bitchat.domain.user

import com.bitchat.domain.app.model.ActiveState
import com.bitchat.domain.app.model.BatteryOptimizationStatus
import com.bitchat.domain.app.model.UserState
import com.bitchat.domain.app.repository.AppRepository
import com.bitchat.domain.base.invoke
import com.bitchat.domain.connectivity.repository.ConnectivityRepository
import com.bitchat.domain.location.model.Channel
import com.bitchat.domain.user.repository.UserRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class GetUserStateTest {
    private var permissionsGranted = true
    private var bluetoothOn = true
    private var locationOn = true
    private var batteryOptimization = BatteryOptimizationStatus.DISABLED
    private var batteryOptimizationSkipped = false
    private var saved: UserState? = null

    private val getUserState = GetUserState(
        userRepository = mockk<UserRepository> { coEvery { getUserState() } answers { saved } },
        appRepository = mockk<AppRepository> {
            coEvery { hasRequiredPermissions() } answers { permissionsGranted }
            coEvery { getBatteryOptimizationStatus() } answers { batteryOptimization }
            coEvery { isBatteryOptimizationSkipped() } answers { batteryOptimizationSkipped }
        },
        connectivityRepository = mockk<ConnectivityRepository> {
            coEvery { isBluetoothEnabled() } answers { bluetoothOn }
            coEvery { isLocationServicesEnabled() } answers { locationOn }
        },
    )

    private val savedChat = UserState.Active(ActiveState.Chat(Channel.NamedChannel("#test"), previousChannel = Channel.Mesh))

    @Test
    fun `missing permissions come before every other gate`() = runTest {
        permissionsGranted = false
        bluetoothOn = false
        locationOn = false
        batteryOptimization = BatteryOptimizationStatus.ENABLED

        assertEquals(UserState.PermissionsRequired, getUserState())
    }

    @Test
    fun `Bluetooth off comes before location off`() = runTest {
        bluetoothOn = false
        locationOn = false
        batteryOptimization = BatteryOptimizationStatus.ENABLED

        assertEquals(UserState.BluetoothDisabled, getUserState())
    }

    @Test
    fun `location off comes before battery optimization`() = runTest {
        locationOn = false
        batteryOptimization = BatteryOptimizationStatus.ENABLED

        assertEquals(UserState.LocationServicesDisabled, getUserState())
    }

    @Test
    fun `battery optimization that is on comes before the saved state`() = runTest {
        batteryOptimization = BatteryOptimizationStatus.ENABLED
        saved = savedChat

        assertEquals(UserState.BatteryOptimization(BatteryOptimizationStatus.ENABLED), getUserState())
    }

    @Test
    fun `battery optimization the user skipped is no gate`() = runTest {
        batteryOptimization = BatteryOptimizationStatus.ENABLED
        batteryOptimizationSkipped = true
        saved = savedChat

        assertEquals(savedChat, getUserState())
    }

    @Test
    fun `battery optimization that is off or unsupported is no gate`() = runTest {
        saved = savedChat

        listOf(BatteryOptimizationStatus.DISABLED, BatteryOptimizationStatus.NOT_SUPPORTED).forEach { status ->
            batteryOptimization = status

            assertEquals(savedChat, getUserState(), "status $status")
        }
    }

    @Test
    fun `a closed gate hides the saved state`() = runTest {
        saved = savedChat
        locationOn = false

        assertEquals(UserState.LocationServicesDisabled, getUserState())
    }

    @Test
    fun `with every gate open and nothing saved the mesh chat is shown`() = runTest {
        assertEquals(UserState.Active(ActiveState.Chat(Channel.Mesh)), getUserState())
    }
}
