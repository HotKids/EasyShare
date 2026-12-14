package me.pipi.easyshare.utils

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

class ProgressCounterTest {
    @Test
    fun byteProgressReservesCompletionForThePeerAndHidesUnknownTotals() {
        assertEquals(-1, transferredPercent(0L, 700L))
        assertEquals(0, transferredPercent(100L, 0L))
        assertEquals(57, transferredPercent(200L, 114L))
        assertEquals(99, transferredPercent(Long.MAX_VALUE, Long.MAX_VALUE))
    }

    @Test
    fun noPercentageForTextOrUnknownSizeEvenBeforeTheFirstByteCallback() {
        assertEquals(null, transferPercent(0L, 0, false))
        assertEquals(null, transferPercent(-1L, 80, false))
        assertEquals(null, transferPercent(52L, 90, true))
        assertEquals(0, transferPercent(1L, 0, false))
        assertEquals(99, transferPercent(1L, 100, false))
    }

    @Test
    fun reportsImmediatelyThenThrottlesForOneSecond() = runBlocking {
        var now = 10L
        val updates = mutableListOf<Long>()
        val counter = ProgressCounter(100L, nowNanos = { now }) { _, processed ->
            updates += processed
        }

        counter.update(10)
        now += 999_999_999L
        counter.update(20)
        now += 1L
        counter.update(30)

        assertEquals(listOf(10L, 30L), updates)
    }

    @Test
    fun completionForcesTheLastDistinctValue() = runBlocking {
        var now = 10L
        val updates = mutableListOf<Long>()
        val counter = ProgressCounter(100L, nowNanos = { now }) { _, processed ->
            updates += processed
        }

        counter.update(10)
        now += 1L
        counter.complete(100)
        counter.complete(100)

        assertEquals(listOf(10L, 100L), updates)
    }

    @Test
    fun callbackFailurePropagatesToTheTransfer() = runBlocking {
        val expected = IllegalStateException("Notification update failed")
        val counter = ProgressCounter(100L) { _, _ -> throw expected }

        try {
            counter.update(10L)
            fail("A failed notification update must reach the transfer's recovery boundary")
        } catch (actual: IllegalStateException) {
            assertSame(expected, actual)
        }
    }
}
