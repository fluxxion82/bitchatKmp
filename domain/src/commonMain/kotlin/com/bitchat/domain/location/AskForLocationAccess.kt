package com.bitchat.domain.location

import com.bitchat.domain.base.Usecase
import com.bitchat.domain.connectivity.repository.ConnectivityRepository

class AskForLocationAccess(
    private val connectivityRepository: ConnectivityRepository,
) : Usecase<Unit, Boolean> {
    override suspend fun invoke(param: Unit): Boolean = connectivityRepository.askForLocationAccess()
}
