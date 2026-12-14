package me.pipi.easyshare.ui.main

import me.pipi.easyshare.R
import me.pipi.easyshare.utils.ReceiverStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class ReceiveAvailabilityTextTest {
    @Test
    fun automaticRetryShowsTheCauseAndDoesNotOfferConcurrentRestarts() {
        val state = MainUiState(wifiEnabled = true, bluetoothEnabled = true,
            receivePermissionsGranted = true, receiverStatus = ReceiverStatus.RETRYING)
        assertEquals(R.string.home_receive_retrying, receiveAvailabilityText(state))
        assertEquals(HomeReceiveRecovery.NONE, homeReceiveRecovery(state))
        val exhausted = state.copy(receiverStatus = ReceiverStatus.ADVERTISERS_FULL)
        assertEquals(R.string.home_receive_advertisers_full, receiveAvailabilityText(exhausted))
        assertEquals(HomeReceiveRecovery.RETRY, homeReceiveRecovery(exhausted))
        assertEquals(HomeReceiveRecovery.BLUETOOTH, homeReceiveRecovery(exhausted.copy(bluetoothEnabled = false)))
    }

    @Test
    fun timeoutAndBluetoothStartupFailuresHaveDifferentReasons() {
        val state = MainUiState(wifiEnabled = true, bluetoothEnabled = true, receivePermissionsGranted = true)
        assertEquals(R.string.home_receive_timeout, receiveAvailabilityText(state.copy(receiverStatus = ReceiverStatus.TIMED_OUT)))
        assertEquals(R.string.home_receive_bluetooth_unavailable,
            receiveAvailabilityText(state.copy(receiverStatus = ReceiverStatus.BLUETOOTH_UNAVAILABLE)))
    }

    @Test
    fun runningReceiverNeedsBothRadios() {
        val running = MainUiState(receiverStatus = ReceiverStatus.READY, receivePermissionsGranted = true)
        assertEquals(R.string.brand_receive_ready, receiveAvailabilityText(running.copy(wifiEnabled = true, bluetoothEnabled = true)))
        assertEquals(R.string.brand_receive_bluetooth_off, receiveAvailabilityText(running.copy(wifiEnabled = true)))
        assertEquals(R.string.brand_receive_wifi_off, receiveAvailabilityText(running.copy(bluetoothEnabled = true)))
        assertEquals(R.string.brand_receive_radios_off, receiveAvailabilityText(running))
    }

    @Test
    fun enabledRadiosDoNotMeanTheReceiverIsRunning() {
        val state = MainUiState(wifiEnabled = true, bluetoothEnabled = true, receivePermissionsGranted = true)
        assertEquals(R.string.home_receive_not_ready, receiveAvailabilityText(state))
        assertEquals(HomeReceiveRecovery.RETRY, homeReceiveRecovery(state))
    }

    @Test
    fun missingPermissionBlocksReadinessEvenWithStaleRunningState() {
        val state = MainUiState(wifiEnabled = true, bluetoothEnabled = true, receiverStatus = ReceiverStatus.READY)
        assertEquals(R.string.home_receive_permissions_required, receiveAvailabilityText(state))
        assertEquals(HomeReceiveRecovery.PERMISSIONS, homeReceiveRecovery(state))
    }

    @Test
    fun foregroundReadinessDoesNotRequireTheBackgroundSwitch() {
        val state = MainUiState(wifiEnabled = true, bluetoothEnabled = true, receiverStatus = ReceiverStatus.READY,
            receivePermissionsGranted = true, receiverEnabled = false)
        assertEquals(R.string.brand_receive_ready, receiveAvailabilityText(state))
        assertEquals(HomeReceiveRecovery.NONE, homeReceiveRecovery(state))
    }

    @Test
    fun recoveryFixesOneRadioAtATimeBeforeRetryingTheReceiver() {
        val state = MainUiState(receivePermissionsGranted = true)
        assertEquals(HomeReceiveRecovery.WIFI, homeReceiveRecovery(state))
        assertEquals(HomeReceiveRecovery.BLUETOOTH, homeReceiveRecovery(state.copy(wifiEnabled = true)))
        assertEquals(HomeReceiveRecovery.RETRY, homeReceiveRecovery(state.copy(wifiEnabled = true, bluetoothEnabled = true)))
    }
}
