package com.bitchat.domain.connectivity.repository

interface ConnectivityRepository {
    suspend fun isBluetoothEnabled(): Boolean
    suspend fun isLocationServicesEnabled(): Boolean

    /** Asks for location access where the user has not answered yet. True: this call waited for the answer. False: nothing to ask. */
    suspend fun askForLocationAccess(): Boolean = false
}
