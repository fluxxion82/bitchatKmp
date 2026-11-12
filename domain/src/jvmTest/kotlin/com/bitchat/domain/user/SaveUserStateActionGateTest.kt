package com.bitchat.domain.user

import com.bitchat.domain.app.model.ActiveState
import com.bitchat.domain.app.model.BatteryOptimizationStatus
import com.bitchat.domain.app.model.UserState
import com.bitchat.domain.app.repository.AppRepository
import com.bitchat.domain.chat.repository.ChatRepository
import com.bitchat.domain.connectivity.repository.ConnectivityRepository
import com.bitchat.domain.location.model.Channel
import com.bitchat.domain.user.eventbus.UserEventBus
import com.bitchat.domain.user.model.UserEvent
import com.bitchat.domain.user.model.UserStateAction
import com.bitchat.domain.user.repository.UserRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SaveUserStateActionGateTest {
    private var permissionsGranted = true
    private var bluetoothOn = true
    private var locationOn = true
    private var batteryOptimization = BatteryOptimizationStatus.DISABLED
    private var batteryOptimizationSkipped = false
    private var saved: UserState? = null

    private val chatRepository = mockk<ChatRepository>(relaxed = true)
    private val userEventBus = mockk<UserEventBus>(relaxed = true)
    private val action = SaveUserStateAction(
        repository = mockk<UserRepository>(relaxed = true) {
            coEvery { getUserState() } answers { saved }
            coEvery { setUserState(any()) } answers { saved = firstArg() }
        },
        appRepository = mockk<AppRepository>(relaxed = true) {
            coEvery { hasRequiredPermissions() } answers { permissionsGranted }
            coEvery { getBatteryOptimizationStatus() } answers { batteryOptimization }
            coEvery { isBatteryOptimizationSkipped() } answers { batteryOptimizationSkipped }
        },
        connectivityRepository = mockk<ConnectivityRepository> {
            coEvery { isBluetoothEnabled() } answers { bluetoothOn }
            coEvery { isLocationServicesEnabled() } answers { locationOn }
        },
        chatRepository = chatRepository,
        userEventBus = userEventBus,
        locationRepository = mockk(relaxed = true),
        locationEventBus = mockk(relaxed = true),
        chatEventBus = mockk(relaxed = true),
    )

    private val mesh = UserState.Active(ActiveState.Chat(Channel.Mesh))
    private val joinChannel = UserStateAction.Chat(Channel.NamedChannel("#test"))

    @Test
    fun `an action with permissions missing saves that gate and not the action`() = runTest {
        permissionsGranted = false
        bluetoothOn = false
        locationOn = false

        action(joinChannel)

        assertGateSavedInsteadOfTheAction(UserState.PermissionsRequired)
    }

    @Test
    fun `an action with Bluetooth off saves that gate and not the action`() = runTest {
        bluetoothOn = false
        locationOn = false

        action(joinChannel)

        assertGateSavedInsteadOfTheAction(UserState.BluetoothDisabled)
    }

    @Test
    fun `an action with location off saves that gate and not the action`() = runTest {
        locationOn = false

        action(joinChannel)

        assertGateSavedInsteadOfTheAction(UserState.LocationServicesDisabled)
    }

    @Test
    fun `granted permissions lead to the battery page while optimization is on`() = runTest {
        batteryOptimization = BatteryOptimizationStatus.ENABLED

        action(UserStateAction.GrantPermissions)

        assertEquals(UserState.BatteryOptimization(BatteryOptimizationStatus.ENABLED), saved)
        coVerify(exactly = 1) { userEventBus.update(UserEvent.StateChanged) }
    }

    @Test
    fun `granted permissions lead to the mesh chat when optimization was skipped`() = runTest {
        batteryOptimization = BatteryOptimizationStatus.ENABLED
        batteryOptimizationSkipped = true

        action(UserStateAction.GrantPermissions)

        assertEquals(mesh, saved)
        coVerify(exactly = 1) { userEventBus.update(UserEvent.StateChanged) }
    }

    @Test
    fun `granted permissions lead to the mesh chat when optimization is off`() = runTest {
        action(UserStateAction.GrantPermissions)

        assertEquals(mesh, saved)
        coVerify(exactly = 1) { userEventBus.update(UserEvent.StateChanged) }
    }

    @Test
    fun `handled optimizations lead to the mesh chat`() = runTest {
        saved = UserState.BatteryOptimization(BatteryOptimizationStatus.ENABLED)
        batteryOptimization = BatteryOptimizationStatus.ENABLED

        action(UserStateAction.HandledOptimizations)

        assertEquals(mesh, saved)
        coVerify(exactly = 1) { userEventBus.update(UserEvent.StateChanged) }
    }

    private fun assertGateSavedInsteadOfTheAction(gate: UserState) {
        assertEquals(gate, saved)
        coVerify(exactly = 0) { chatRepository.setSelectedChannel(any()) }
        coVerify(exactly = 1) { userEventBus.update(UserEvent.StateChanged) }
    }
}
