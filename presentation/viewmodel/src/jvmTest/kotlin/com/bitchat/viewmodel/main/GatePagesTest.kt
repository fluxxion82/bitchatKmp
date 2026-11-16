package com.bitchat.viewmodel.main

import com.bitchat.domain.app.model.ActiveState
import com.bitchat.domain.app.model.BatteryOptimizationStatus
import com.bitchat.domain.app.model.UserState
import com.bitchat.domain.app.repository.AppRepository
import com.bitchat.domain.connectivity.repository.ConnectivityRepository
import com.bitchat.domain.location.AskForLocationAccess
import com.bitchat.domain.location.model.Channel
import com.bitchat.domain.user.GetUserState
import com.bitchat.domain.user.ObserveUserState
import com.bitchat.domain.user.SaveUserStateAction
import com.bitchat.domain.user.eventbus.UserEventBus
import com.bitchat.domain.user.model.UserEvent
import com.bitchat.domain.user.repository.UserRepository
import com.bitchat.viewmodel.BaseViewModelTest
import com.bitchat.viewmodel.bluetooth.BluetoothDisabledViewModel
import com.bitchat.viewmodel.location.LocationDisabledViewModel
import com.bitchat.viewmodel.navigation.BluetoothDisabled
import com.bitchat.viewmodel.navigation.Chat
import com.bitchat.viewmodel.navigation.LocationServicesDisabled
import com.bitchat.viewmodel.navigation.MainNavigation
import com.bitchat.viewmodel.navigation.OptimizationsSuggested
import com.bitchat.viewmodel.navigation.PermissionsRequest
import com.bitchat.viewmodel.permissions.PermissionsErrorViewModel
import com.bitchat.viewvo.permissions.PermissionType
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The pages that hold the app back until a permission or a service is there, and what Retry on
 * them leads to. The use cases are the real ones; only the device underneath is faked.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GatePagesTest : BaseViewModelTest() {
    private var permissionsGranted = true
    private var bluetoothOn = true
    private var locationOn = true
    private var locationUndecided = false
    private val locationAnswer = CompletableDeferred<Boolean>()
    private var locationAsks = 0
    private var busLingers = false
    private var batteryOptimization = BatteryOptimizationStatus.DISABLED
    private var saved: UserState? = null

    private val userRepository = mockk<UserRepository>(relaxed = true) {
        coEvery { getUserState() } answers { saved }
        coEvery { setUserState(any()) } answers { saved = firstArg() }
    }
    private val appRepository = mockk<AppRepository>(relaxed = true) {
        coEvery { hasRequiredPermissions() } answers { permissionsGranted }
        coEvery { isBatteryOptimizationSkipped() } returns false
        coEvery { getBatteryOptimizationStatus() } answers { batteryOptimization }
    }
    private val connectivityRepository = mockk<ConnectivityRepository> {
        coEvery { isBluetoothEnabled() } answers { bluetoothOn }
        coEvery { isLocationServicesEnabled() } answers { locationOn }
        coEvery { askForLocationAccess() } coAnswers { askForLocation() }
    }

    // As on iOS: undecided reads as location off, an ask returns once the user has answered, and
    // a second ask meanwhile waits for that answer and then has nothing left to ask.
    private suspend fun askForLocation(): Boolean {
        if (!locationUndecided) return false
        val asked = locationAsks++ == 0
        locationOn = locationAnswer.await()
        locationUndecided = false
        return asked
    }

    private fun undecidedLocation() {
        locationOn = false
        locationUndecided = true
    }
    private val userEventBus = object : UserEventBus {
        private val events = MutableSharedFlow<UserEvent>(replay = 1)
        override fun events(): Flow<UserEvent> = events
        override suspend fun update(event: UserEvent) {
            events.emit(event)
            if (busLingers) delay(1)
        }
    }
    private val getUserState = GetUserState(userRepository, appRepository, connectivityRepository)
    private val saveUserStateAction = SaveUserStateAction(
        repository = userRepository,
        appRepository = appRepository,
        connectivityRepository = connectivityRepository,
        chatRepository = mockk(relaxed = true),
        userEventBus = userEventBus,
        locationRepository = mockk(relaxed = true),
        locationEventBus = mockk(relaxed = true),
        chatEventBus = mockk(relaxed = true),
    )

    private val shown = mutableListOf<MainNavigation>()

    private val mesh = Chat("mesh")

    // --- the location page ---

    @Test
    fun `retry with location still off stays on the location page`() = runTest {
        locationOn = false
        start()

        locationPage().onRetryClick()
        runCurrent()

        assertEquals(listOf<MainNavigation>(LocationServicesDisabled, LocationServicesDisabled), shown)
    }

    @Test
    fun `retry once location is on shows the mesh chat`() = runTest {
        locationOn = false
        start()

        locationOn = true
        locationPage().onRetryClick()
        runCurrent()

        assertEquals(listOf(LocationServicesDisabled, mesh), shown)
    }

    // The mesh and LoRa start only on a saved active state.
    @Test
    fun `retry once location is on saves the mesh chat as the state`() = runTest {
        locationOn = false
        start()

        locationOn = true
        locationPage().onRetryClick()
        runCurrent()

        assertEquals(UserState.Active(ActiveState.Chat(Channel.Mesh)), saved)
    }

    @Test
    fun `retry with another gate closed shows that gate`() = runTest {
        locationOn = false
        start()

        locationOn = true
        bluetoothOn = false
        locationPage().onRetryClick()
        runCurrent()

        assertEquals(listOf<MainNavigation>(LocationServicesDisabled, BluetoothDisabled), shown)
    }

    @Test
    fun `retry once location is on shows the battery page while optimization is on`() = runTest {
        batteryOptimization = BatteryOptimizationStatus.ENABLED
        locationOn = false
        start()

        locationOn = true
        locationPage().onRetryClick()
        runCurrent()

        assertEquals(listOf(LocationServicesDisabled, OptimizationsSuggested(BatteryOptimizationStatus.ENABLED)), shown)
    }

    // --- the permissions error page ---

    @Test
    fun `retry with the permissions still missing asks for them again`() = runTest {
        permissionsGranted = false
        start()

        permissionsErrorPage().onRetryClick()
        runCurrent()

        assertEquals(listOf<MainNavigation>(PermissionsRequest, PermissionsRequest), shown)
    }

    @Test
    fun `retry once the permissions are granted shows the mesh chat and saves it as the state`() = runTest {
        permissionsGranted = false
        start()

        permissionsGranted = true
        permissionsErrorPage().onRetryClick()
        runCurrent()

        assertEquals(listOf(PermissionsRequest, mesh), shown)
        assertEquals(UserState.Active(ActiveState.Chat(Channel.Mesh)), saved)
    }

    // --- the Bluetooth page ---

    @Test
    fun `Bluetooth switched on shows the mesh chat and saves it as the state`() = runTest {
        bluetoothOn = false
        start()

        bluetoothOn = true
        bluetoothPage().onBluetoothEnabled()
        runCurrent()

        assertEquals(listOf(BluetoothDisabled, mesh), shown)
        assertEquals(UserState.Active(ActiveState.Chat(Channel.Mesh)), saved)
    }

    @Test
    fun `Bluetooth switched on with location off shows the location page`() = runTest {
        bluetoothOn = false
        locationOn = false
        start()

        bluetoothOn = true
        bluetoothPage().onBluetoothEnabled()
        runCurrent()

        assertEquals(listOf<MainNavigation>(BluetoothDisabled, LocationServicesDisabled), shown)
    }

    @Test
    fun `Bluetooth reported on while the device still says off stays on the Bluetooth page`() = runTest {
        bluetoothOn = false
        start()

        bluetoothPage().onBluetoothEnabled()
        runCurrent()

        assertEquals(listOf<MainNavigation>(BluetoothDisabled, BluetoothDisabled), shown)
    }

    // --- asking for location before the system has asked the user ---

    @Test
    fun `an undecided location is asked for without showing the location page`() = runTest {
        undecidedLocation()
        start()

        assertEquals(1, locationAsks)
        assertEquals(emptyList(), shown)
    }

    // viewModelScope runs at once on the main thread: a state can be shown before the constructor is done.
    @Test
    fun `a state shown while the view model is still being built is asked for`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        undecidedLocation()
        start()

        assertEquals(1, locationAsks)
    }

    @Test
    fun `allowing location shows the mesh chat`() = runTest {
        undecidedLocation()
        start()

        locationAnswer.complete(true)
        runCurrent()

        assertEquals(listOf<MainNavigation>(mesh), shown)
    }

    // The mesh and LoRa start only on a saved active state.
    @Test
    fun `allowing location saves the mesh chat as the state`() = runTest {
        undecidedLocation()
        start()

        locationAnswer.complete(true)
        runCurrent()

        assertEquals(UserState.Active(ActiveState.Chat(Channel.Mesh)), saved)
    }

    @Test
    fun `refusing location shows the location page`() = runTest {
        undecidedLocation()
        start()

        locationAnswer.complete(false)
        runCurrent()

        assertEquals(listOf<MainNavigation>(LocationServicesDisabled), shown)
    }

    // The state a save publishes can be handled before the save returns: the ask is over by then.
    @Test
    fun `refusing location shows the page when the state is handled before the save returns`() = runTest {
        busLingers = true
        undecidedLocation()
        start()

        locationAnswer.complete(false)
        advanceUntilIdle()

        assertEquals(listOf<MainNavigation>(LocationServicesDisabled), shown)
    }

    @Test
    fun `a state that arrives while the user is asked shows nothing more`() = runTest {
        undecidedLocation()
        start()

        userEventBus.update(UserEvent.StateChanged)
        runCurrent()
        assertEquals(emptyList(), shown)

        locationAnswer.complete(true)
        runCurrent()

        assertEquals(listOf<MainNavigation>(mesh), shown)
    }

    @Test
    fun `allowing location with another gate closed shows that gate`() = runTest {
        undecidedLocation()
        start()

        bluetoothOn = false
        locationAnswer.complete(true)
        runCurrent()

        assertEquals(listOf<MainNavigation>(BluetoothDisabled), shown)
    }

    @Test
    fun `location is asked for once Bluetooth is on`() = runTest {
        bluetoothOn = false
        undecidedLocation()
        start()

        bluetoothOn = true
        bluetoothPage().onBluetoothEnabled()
        runCurrent()
        assertEquals(listOf<MainNavigation>(BluetoothDisabled), shown)

        locationAnswer.complete(true)
        runCurrent()

        assertEquals(listOf(BluetoothDisabled, mesh), shown)
    }

    private fun bluetoothPage() = BluetoothDisabledViewModel(saveUserStateAction)

    private fun locationPage() = LocationDisabledViewModel(saveUserStateAction)

    private fun permissionsErrorPage() =
        PermissionsErrorViewModel(listOf(PermissionType.PRECISE_LOCATION), saveUserStateAction)

    private fun TestScope.start() {
        val viewModel = MainViewModel(
            getUserState = getUserState,
            observeUserState = ObserveUserState(getUserState, userEventBus),
            observeAppTheme = mockk(relaxed = true),
            observePowSettings = mockk(relaxed = true),
            observeTorStatus = mockk(relaxed = true),
            observeJoinedChannels = mockk(relaxed = true),
            observeUserNickname = mockk(relaxed = true),
            observePrivateChats = mockk(relaxed = true),
            observeUnreadPrivatePeers = mockk(relaxed = true),
            observeLatestUnreadPrivatePeer = mockk(relaxed = true),
            observePeerSessionStates = mockk(relaxed = true),
            observeLocationServicesEnabled = mockk(relaxed = true),
            observePermissionState = mockk(relaxed = true),
            observeCurrentChannelBookmarkState = mockk(relaxed = true),
            observeHasNotes = mockk(relaxed = true),
            observeChannelParticipants = mockk(relaxed = true),
            observeFavorites = mockk(relaxed = true),
            toggleFavoriteUseCase = mockk(relaxed = true),
            leaveChannel = mockk(relaxed = true),
            setUserNickname = mockk(relaxed = true),
            toggleBookmarkUseCase = mockk(relaxed = true),
            saveUserStateAction = saveUserStateAction,
            markPrivateChatRead = mockk(relaxed = true),
            clearAllData = mockk(relaxed = true),
            observeMeshChannelPeople = mockk(relaxed = true),
            clearSelectedPrivatePeer = mockk(relaxed = true),
            resolveChatFallback = mockk(relaxed = true),
            askForLocationAccess = AskForLocationAccess(connectivityRepository),
        )
        backgroundScope.launch { for (page in viewModel.navigation) shown += page }
        runCurrent()
    }
}
