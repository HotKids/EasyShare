package me.pipi.easyshare.services

import android.net.wifi.p2p.WifiP2pConfig.*
import java.time.Duration
import me.pipi.easyshare.BleSecurity
import me.pipi.easyshare.models.DeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class P2pConnectionTimeoutTest {
    private val timeout = P2pConnectionTimeout("peer", 1000L, 2412, nativeVivo = false)
    private val legacy = DeviceInfo(state = 0, key = null, mac = "")

    @Test
    fun onlyRecentRetriesToTheSameDeviceSwitchBands() {
        val nativeTimeout = timeout.copy(nativeVivo = true)
        assertEquals(GROUP_OWNER_BAND_5GHZ, selectSenderBand("peer", 20, false, true, nativeTimeout, 1001))
        assertEquals(GROUP_OWNER_BAND_AUTO, selectSenderBand("other", 20, false, true, nativeTimeout, 1001))
        assertEquals(GROUP_OWNER_BAND_AUTO, selectSenderBand("peer", 20, false, true, nativeTimeout, 121000))
        assertEquals(GROUP_OWNER_BAND_2GHZ,
            selectSenderBand("peer", 20, true, true, timeout.copy(frequency = 5180), 1001))
    }

    @Test
    fun respectsLocalAndSamsungRestrictions() {
        assertEquals(GROUP_OWNER_BAND_2GHZ, selectSenderBand("peer", 70, true, true, timeout, 1001))
        assertEquals(GROUP_OWNER_BAND_2GHZ, selectSenderBand("peer", 20, true, false, timeout, 1001))
    }

    @Test
    fun retryRespectsMissingFiveGhzSupport() {
        assertEquals(GROUP_OWNER_BAND_2GHZ, selectSenderBand("peer", 10, false, true, null, 1000))
        assertEquals(GROUP_OWNER_BAND_2GHZ, selectSenderBand("peer", 10, false, true, timeout, 1001))
        assertEquals(GROUP_OWNER_BAND_2GHZ, selectSenderBand("peer", null, false, true, timeout, 1001))
    }

    @Test
    fun retryDoesNotInferNativeVivoFromTheBrandOrPreviousDeviceIdAlone() {
        assertEquals(GROUP_OWNER_BAND_2GHZ, selectSenderBand("peer", 20, false, true, timeout, 1001))
        val nativeTimeout = timeout.copy(nativeVivo = true)
        assertEquals(GROUP_OWNER_BAND_2GHZ, selectSenderBand("peer", 10, false, true, nativeTimeout, 1001))
    }

    @Test
    fun retryCanSwitchBandsWhenBothDevicesSupportFiveGhz() {
        assertEquals(GROUP_OWNER_BAND_AUTO, selectSenderBand("peer", 10, true, true, null, 1000))
        assertEquals(GROUP_OWNER_BAND_5GHZ, selectSenderBand("peer", 10, true, true, timeout, 1001))
    }

    @Test
    fun nativeVivoAllowsExtraTimeForConnection() {
        val peer = SenderPeer(20, legacy)
        assertTrue(peer.nativeVivo)
        assertEquals(Duration.ofSeconds(30), peer.connectionTimeout)
    }

    @Test
    fun otherLegacyReceiversKeepTheStandardTimeout() {
        for (brandId in listOf(10, 70, null)) {
            val peer = SenderPeer(brandId, legacy)
            assertFalse(peer.nativeVivo)
            assertEquals(Duration.ofSeconds(10), peer.connectionTimeout)
        }
    }

    @Test
    fun easyShareOnVivoKeepsTheStandardTimeoutEvenOnOlderVersions() {
        val peer = SenderPeer(20, legacy.copy(easyShare = 1))
        assertFalse(peer.nativeVivo)
        assertEquals(Duration.ofSeconds(10), peer.connectionTimeout)
    }

    @Test
    fun modernProtocolDoesNotRequireAnEasyShareMarkerToExcludeLegacyFallbacks() {
        val peer = SenderPeer(29, legacy.copy(cryptoVersion = BleSecurity.MODERN_CRYPTO_VERSION))
        assertTrue(peer.secure)
        assertFalse(peer.nativeVivo)
        assertEquals(Duration.ofSeconds(10), peer.connectionTimeout)
    }
}
