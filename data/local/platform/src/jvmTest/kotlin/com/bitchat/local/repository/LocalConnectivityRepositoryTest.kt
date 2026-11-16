package com.bitchat.local.repository

import com.bitchat.domain.connectivity.eventbus.ConnectionEventBus
import com.bitchat.domain.connectivity.model.BluetoothConnectionEvent
import com.bitchat.domain.connectivity.model.ConnectionEvent
import com.bitchat.domain.connectivity.model.LocationConnectionEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class LocalConnectivityRepositoryTest {
    @Test
    fun `the device's answer to asking for location is passed on`() = runTest {
        assertEquals(true, LocalConnectivityRepository(device(asks = true)).askForLocationAccess())
        assertEquals(false, LocalConnectivityRepository(device(asks = false)).askForLocationAccess())
    }

    private fun device(asks: Boolean) = object : ConnectionEventBus {
        override suspend fun getConnectionEvent(): Flow<ConnectionEvent> = emptyFlow()
        override suspend fun getBluetoothConnectionEvent(): Flow<BluetoothConnectionEvent> = emptyFlow()
        override suspend fun getLocationConnectionEvent(): Flow<LocationConnectionEvent> = emptyFlow()
        override suspend fun askForLocationAccess(): Boolean = asks
    }
}
