package com.bitchat.viewmodel.bluetooth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitchat.domain.location.model.Channel
import com.bitchat.domain.user.SaveUserStateAction
import com.bitchat.domain.user.model.UserStateAction
import kotlinx.coroutines.launch

class BluetoothDisabledViewModel(
    private val saveUserStateAction: SaveUserStateAction,
) : ViewModel() {
    fun onBluetoothEnabled() {
        viewModelScope.launch {
            saveUserStateAction(UserStateAction.Chat(Channel.Mesh))
        }
    }
}
