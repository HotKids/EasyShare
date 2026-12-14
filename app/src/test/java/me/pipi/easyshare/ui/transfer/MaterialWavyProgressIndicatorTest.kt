package me.pipi.easyshare.ui.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MaterialWavyProgressIndicatorTest {
    @Test
    fun percentageAndIndicatorUseTheSameBoundedValueWithoutClaimingCompletion() {
        assertNull(transferProgressValue(null))
        assertNull(transferProgressValue(-1))
        assertEquals(0, transferProgressValue(0))
        assertEquals(42, transferProgressValue(42))
        assertEquals(99, transferProgressValue(99))
        assertEquals(99, transferProgressValue(100))
        assertEquals(99, transferProgressValue(Int.MAX_VALUE))
    }
}
