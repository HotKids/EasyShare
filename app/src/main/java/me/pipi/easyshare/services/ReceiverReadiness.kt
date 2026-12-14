package me.pipi.easyshare.services

import android.bluetooth.le.AdvertisingSetCallback.ADVERTISE_FAILED_TOO_MANY_ADVERTISERS

internal class ReceiverReadiness {
    private var retryCount = 0
    private var advertisingStarted = false
    private var serviceAdded = false
    var isStopped = false
        private set
    var isReady = false
        private set

    fun advertisingRetryDelay(status: Int): Long? {
        if (isStopped || advertisingStarted || status != ADVERTISE_FAILED_TOO_MANY_ADVERTISERS) return null
        val delay = when (retryCount) {
            0 -> 2_000L
            1 -> 4_000L
            else -> return null
        }
        retryCount++
        return delay
    }

    fun advertisingStarted(): Boolean {
        advertisingStarted = true
        return readyOnce()
    }

    fun serviceAdded(): Boolean {
        serviceAdded = true
        return readyOnce()
    }

    fun stop() {
        isStopped = true
        isReady = false
    }

    private fun readyOnce(): Boolean {
        if (isStopped || isReady || !advertisingStarted || !serviceAdded) return false
        isReady = true
        return true
    }
}
