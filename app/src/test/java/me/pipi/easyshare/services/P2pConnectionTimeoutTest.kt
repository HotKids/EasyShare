package me.pipi.easyshare.services

import android.net.wifi.p2p.WifiP2pConfig.*
import org.junit.Assert.assertEquals
import org.junit.Test

class P2pConnectionTimeoutTest {
    private val timeout = P2pConnectionTimeout("peer", 1000L, 2412)

    @Test
    fun onlyRecentRetriesToTheSameDeviceSwitchBands() {
        assertEquals(GROUP_OWNER_BAND_5GHZ, selectSenderBand("peer", 20, false, true, timeout, 1001))
        assertEquals(GROUP_OWNER_BAND_AUTO, selectSenderBand("other", 20, false, true, timeout, 1001))
        assertEquals(GROUP_OWNER_BAND_AUTO, selectSenderBand("peer", 20, false, true, timeout, 121000))
        assertEquals(GROUP_OWNER_BAND_2GHZ,
            selectSenderBand("peer", 20, true, true, timeout.copy(frequency = 5180), 1001))
    }

    @Test
    fun respectsLocalAndSamsungRestrictions() {
        assertEquals(GROUP_OWNER_BAND_2GHZ, selectSenderBand("peer", 70, true, true, timeout, 1001))
        assertEquals(GROUP_OWNER_BAND_2GHZ, selectSenderBand("peer", 20, true, false, timeout, 1001))
    }
}
