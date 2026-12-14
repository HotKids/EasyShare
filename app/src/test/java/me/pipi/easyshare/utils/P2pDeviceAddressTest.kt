package me.pipi.easyshare.utils

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class P2pDeviceAddressTest {
    private val owner = "02:11:22:33:44:55"
    private val device = "02:aa:bb:cc:dd:ee"
    private val redacted = "02:00:00:00:00:00"

    @Test
    fun groupOwnerTakesPriorityWithoutASecondLookup() = runBlocking {
        val result = resolveP2pDeviceAddress(
            owner, true, { error("Unexpected request") }, { error("Unexpected Shizuku lookup") },
        )
        assertEquals(owner, result)
    }

    @Test
    fun privilegedLookupResolvesRedactedOwnerBeforeShizuku() = runBlocking {
        val result = resolveP2pDeviceAddress(
            redacted, true, { reply -> reply(device.uppercase()) }, { null },
        )
        assertEquals(device, result)
    }

    @Test
    fun normalInstallSkipsPrivilegedRequest() = runBlocking {
        val result = resolveP2pDeviceAddress(
            null, false, { error("Unexpected privileged request") }, { device },
        )
        assertEquals(device, result)
    }

    @Test
    fun unusableReplyFallsThroughToShizuku() = runBlocking {
        var queries = 0
        val result = resolveP2pDeviceAddress(
            null, true,
            requestDeviceAddress = { reply ->
                queries++
                reply(redacted)
            },
            shizukuAddress = { device },
        )
        assertEquals(device, result)
        assertEquals(1, queries)
        assertNull(resolveP2pDeviceAddress(null, true, { it(null) }, { redacted }))
    }

    @Test
    fun permissionLossDoesNotBlockTheExistingFallback() = runBlocking {
        assertEquals(device, resolveP2pDeviceAddress(null, true, { throw SecurityException() }, { device }))
    }

    @Test(timeout = 2_000)
    fun missingCallbackTimesOutAndLateReplyCannotReplaceTheFallback() = runBlocking {
        lateinit var reply: (String?) -> Unit
        val result = resolveP2pDeviceAddress(null, true, { reply = it }, { device }, timeoutMillis = 50)
        reply(owner)
        assertEquals(device, result)
    }

    @Test
    fun callerCancellationIsNotTreatedAsAnUnavailableAddress() {
        assertThrows(CancellationException::class.java) {
            runBlocking { resolveP2pDeviceAddress(null, true, { throw CancellationException() }, { device }) }
        }
    }
}
