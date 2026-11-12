package com.bitchat.screens.bluetooth

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.bitchat.design.errors.BluetoothDisabledContent
import com.bitchat.viewmodel.bluetooth.BluetoothDisabledViewModel

@Composable
fun BluetoothDisabledScreen(viewModel: BluetoothDisabledViewModel) {
    var isLoading by remember { mutableStateOf(false) }
    val bleLauncher = rememberBluetoothEnabler(
        onGranted = {
            isLoading = false
            viewModel.onBluetoothEnabled()
        },
        onDenied = {
            isLoading = false
        },
    )

    BluetoothDisabledContent(
        onEnableBluetooth = {
            isLoading = true
            bleLauncher.invoke()
        },
        isLoading = isLoading,
    )
}
