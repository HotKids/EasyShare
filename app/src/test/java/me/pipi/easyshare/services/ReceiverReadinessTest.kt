package me.pipi.easyshare.services

import android.bluetooth.le.AdvertisingSetCallback.ADVERTISE_FAILED_INTERNAL_ERROR
import android.bluetooth.le.AdvertisingSetCallback.ADVERTISE_FAILED_TOO_MANY_ADVERTISERS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiverReadinessTest {
    @Test
    fun capacityRetriesAreBoundedAndKeepTheRegisteredService() {
        val readiness = ReceiverReadiness()
        assertFalse(readiness.serviceAdded())
        assertEquals(2_000L, readiness.advertisingRetryDelay(ADVERTISE_FAILED_TOO_MANY_ADVERTISERS))
        assertEquals(4_000L, readiness.advertisingRetryDelay(ADVERTISE_FAILED_TOO_MANY_ADVERTISERS))
        assertNull(readiness.advertisingRetryDelay(ADVERTISE_FAILED_TOO_MANY_ADVERTISERS))
        assertTrue(readiness.advertisingStarted())
    }

    @Test
    fun noAutomaticRetryForOtherFailuresOrAfterSuccessOrStop() {
        val readiness = ReceiverReadiness()
        assertNull(readiness.advertisingRetryDelay(ADVERTISE_FAILED_INTERNAL_ERROR))
        readiness.advertisingStarted()
        assertNull(readiness.advertisingRetryDelay(ADVERTISE_FAILED_TOO_MANY_ADVERTISERS))
        val stopped = ReceiverReadiness()
        stopped.stop()
        assertNull(stopped.advertisingRetryDelay(ADVERTISE_FAILED_TOO_MANY_ADVERTISERS))
    }

    @Test
    fun advertisingSuccessWaitsForGattServiceAndPublishesOnlyOnce() {
        val readiness = ReceiverReadiness()
        assertFalse(readiness.isReady)
        assertFalse(readiness.advertisingStarted())
        assertFalse(readiness.advertisingStarted())
        assertFalse(readiness.isReady)
        assertTrue(readiness.serviceAdded())
        assertTrue(readiness.isReady)
        assertFalse(readiness.serviceAdded())
        assertFalse(readiness.advertisingStarted())
    }

    @Test
    fun gattServiceSuccessWaitsForAdvertising() {
        val readiness = ReceiverReadiness()
        assertFalse(readiness.serviceAdded())
        assertFalse(readiness.isReady)
        assertTrue(readiness.advertisingStarted())
        assertTrue(readiness.isReady)
    }

    @Test
    fun startupFailureRejectsLateSuccessInEitherOrder() {
        for (completed in 0..2) {
            val readiness = ReceiverReadiness()
            when (completed) {
                1 -> readiness.advertisingStarted()
                2 -> readiness.serviceAdded()
            }
            readiness.stop()
            assertTrue(readiness.isStopped)
            assertFalse(readiness.advertisingStarted())
            assertFalse(readiness.serviceAdded())
            assertFalse(readiness.isReady)
        }
    }

    @Test
    fun destructionClearsReadyAndCannotReviveTheInstance() {
        val readiness = ReceiverReadiness()
        readiness.serviceAdded()
        readiness.advertisingStarted()
        readiness.stop()
        assertFalse(readiness.isReady)
        assertFalse(readiness.serviceAdded())
        assertFalse(readiness.advertisingStarted())
        assertFalse(readiness.isReady)
    }
}
