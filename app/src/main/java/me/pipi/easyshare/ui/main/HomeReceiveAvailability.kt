package me.pipi.easyshare.ui.main

import me.pipi.easyshare.R
import me.pipi.easyshare.utils.ReceiverStatus

internal enum class HomeReceiveRecovery { PERMISSIONS, WIFI, BLUETOOTH, RETRY, NONE }

internal fun homeReceiveRecovery(state: MainUiState): HomeReceiveRecovery = when {
    !state.receivePermissionsGranted -> HomeReceiveRecovery.PERMISSIONS
    !state.wifiEnabled -> HomeReceiveRecovery.WIFI
    !state.bluetoothEnabled -> HomeReceiveRecovery.BLUETOOTH
    else -> when (state.receiverStatus) {
        ReceiverStatus.READY, ReceiverStatus.STARTING, ReceiverStatus.RETRYING -> HomeReceiveRecovery.NONE
        else -> HomeReceiveRecovery.RETRY
    }
}

internal fun receiveAvailabilityText(state: MainUiState): Int = when (homeReceiveRecovery(state)) {
    HomeReceiveRecovery.PERMISSIONS -> R.string.home_receive_permissions_required
    HomeReceiveRecovery.WIFI -> if (state.bluetoothEnabled) R.string.brand_receive_wifi_off else R.string.brand_receive_radios_off
    HomeReceiveRecovery.BLUETOOTH -> R.string.brand_receive_bluetooth_off
    HomeReceiveRecovery.RETRY, HomeReceiveRecovery.NONE -> when (state.receiverStatus) {
        ReceiverStatus.READY -> R.string.brand_receive_ready
        ReceiverStatus.STARTING -> R.string.home_receive_starting
        ReceiverStatus.RETRYING -> R.string.home_receive_retrying
        ReceiverStatus.ADVERTISERS_FULL -> R.string.home_receive_advertisers_full
        ReceiverStatus.BLUETOOTH_UNAVAILABLE -> R.string.home_receive_bluetooth_unavailable
        ReceiverStatus.TIMED_OUT -> R.string.home_receive_timeout
        ReceiverStatus.STOPPED -> R.string.home_receive_not_ready
    }
}
