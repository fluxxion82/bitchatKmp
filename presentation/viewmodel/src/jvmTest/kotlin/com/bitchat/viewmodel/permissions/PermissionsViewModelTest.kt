package com.bitchat.viewmodel.permissions

import com.bitchat.domain.location.GetPermissionState
import com.bitchat.domain.location.RequestLocationPermission
import com.bitchat.domain.location.model.PermissionState
import com.bitchat.domain.user.SaveUserStateAction
import com.bitchat.domain.user.model.UserStateAction
import com.bitchat.viewmodel.BaseViewModelTest
import com.bitchat.viewmodel.navigation.PermissionError
import com.bitchat.viewvo.permissions.PermissionStatus.DENIED
import com.bitchat.viewvo.permissions.PermissionStatus.GRANTED
import com.bitchat.viewvo.permissions.PermissionType.NEARBY_DEVICES
import com.bitchat.viewvo.permissions.PermissionType.NOTIFICATIONS
import com.bitchat.viewvo.permissions.PermissionType.PRECISE_LOCATION
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PermissionsViewModelTest : BaseViewModelTest() {
    private val saveUserStateAction = mockk<SaveUserStateAction>(relaxed = true)
    private val getPermissionState = mockk<GetPermissionState>()
    private val requestLocationPermission = mockk<RequestLocationPermission>(relaxed = true)

    private fun viewModel() = PermissionsViewModel(saveUserStateAction, getPermissionState, requestLocationPermission)

    @Test
    fun `nothing is decided while notifications have no answer`() = runTest {
        val viewModel = viewModel()

        viewModel.updatePermissionStatus(NEARBY_DEVICES, GRANTED)
        viewModel.updatePermissionStatus(PRECISE_LOCATION, GRANTED)
        runCurrent()

        coVerify(exactly = 0) { saveUserStateAction(any()) }
        assertTrue(viewModel.navigation.tryReceive().isFailure)
    }

    @Test
    fun `nothing is decided while a required permission has no answer`() = runTest {
        val viewModel = viewModel()

        viewModel.updatePermissionStatus(NOTIFICATIONS, GRANTED)
        viewModel.updatePermissionStatus(NEARBY_DEVICES, GRANTED)
        runCurrent()

        coVerify(exactly = 0) { saveUserStateAction(any()) }
        assertTrue(viewModel.navigation.tryReceive().isFailure)
    }

    @Test
    fun `every required permission granted lets the app go on`() = runTest {
        val viewModel = viewModel()

        viewModel.updatePermissionStatus(NEARBY_DEVICES, GRANTED)
        viewModel.updatePermissionStatus(PRECISE_LOCATION, GRANTED)
        viewModel.updatePermissionStatus(NOTIFICATIONS, GRANTED)
        runCurrent()

        coVerify(exactly = 1) { saveUserStateAction(UserStateAction.GrantPermissions) }
        assertTrue(viewModel.navigation.tryReceive().isFailure)
    }

    @Test
    fun `denied notifications do not hold the app back`() = runTest {
        val viewModel = viewModel()

        viewModel.updatePermissionStatus(NEARBY_DEVICES, GRANTED)
        viewModel.updatePermissionStatus(PRECISE_LOCATION, GRANTED)
        viewModel.updatePermissionStatus(NOTIFICATIONS, DENIED)
        runCurrent()

        coVerify(exactly = 1) { saveUserStateAction(UserStateAction.GrantPermissions) }
    }

    @Test
    fun `a required permission denied shows what was denied and does not go on`() = runTest {
        val viewModel = viewModel()

        viewModel.updatePermissionStatus(NEARBY_DEVICES, DENIED)
        viewModel.updatePermissionStatus(PRECISE_LOCATION, DENIED)
        viewModel.updatePermissionStatus(NOTIFICATIONS, GRANTED)
        runCurrent()

        assertEquals(PermissionError(listOf(NEARBY_DEVICES, PRECISE_LOCATION)), viewModel.navigation.tryReceive().getOrNull())
        runCurrent()
        coVerify(exactly = 0) { saveUserStateAction(any()) }
    }

    @Test
    fun `after a denial only the granted answers are kept so the denied one is asked again`() = runTest {
        val viewModel = viewModel()

        viewModel.updatePermissionStatus(NEARBY_DEVICES, GRANTED)
        viewModel.updatePermissionStatus(PRECISE_LOCATION, DENIED)
        viewModel.updatePermissionStatus(NOTIFICATIONS, GRANTED)
        runCurrent()

        assertEquals(mapOf(NEARBY_DEVICES to GRANTED, NOTIFICATIONS to GRANTED), viewModel.permissionStates.value)
    }

    @Test
    fun `the answer given after a denial lets the app go on`() = runTest {
        val viewModel = viewModel()
        viewModel.updatePermissionStatus(NEARBY_DEVICES, GRANTED)
        viewModel.updatePermissionStatus(PRECISE_LOCATION, DENIED)
        viewModel.updatePermissionStatus(NOTIFICATIONS, GRANTED)
        runCurrent()

        viewModel.updatePermissionStatus(PRECISE_LOCATION, GRANTED)
        runCurrent()

        coVerify(exactly = 1) { saveUserStateAction(UserStateAction.GrantPermissions) }
    }

    @Test
    fun `a location request asks first and records an authorized answer as granted`() = runTest {
        coEvery { getPermissionState(Unit) } returns PermissionState.AUTHORIZED
        val viewModel = viewModel()

        viewModel.requestLocationPermission()
        runCurrent()

        coVerifyOrder {
            requestLocationPermission(Unit)
            getPermissionState(Unit)
        }
        assertEquals(mapOf(PRECISE_LOCATION to GRANTED), viewModel.permissionStates.value)
    }

    @Test
    fun `a location request records any other answer as denied`() = runTest {
        listOf(PermissionState.DENIED, PermissionState.RESTRICTED, PermissionState.NOT_DETERMINED).forEach { answer ->
            coEvery { getPermissionState(Unit) } returns answer
            val viewModel = viewModel()

            viewModel.requestLocationPermission()
            runCurrent()

            assertEquals(mapOf(PRECISE_LOCATION to DENIED), viewModel.permissionStates.value, "answer $answer")
        }
    }
}
