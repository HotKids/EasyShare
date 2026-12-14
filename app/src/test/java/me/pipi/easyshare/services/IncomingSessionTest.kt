package me.pipi.easyshare.services

import io.ktor.websocket.Frame
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.runBlocking
import me.pipi.easyshare.exceptions.CancelledByUserException
import me.pipi.easyshare.models.IncomingTransferUiState
import me.pipi.easyshare.models.IncomingTransferUiStatus
import me.pipi.easyshare.utils.IncomingTransferUiCoordinator
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.EOFException

class IncomingSessionTest {
    private val taskId = 104
    private val frames = Channel<Frame>(Channel.UNLIMITED)
    private val download = CompletableDeferred<Unit>()
    private val status = CompletableDeferred<Pair<Int, String>>()

    @Before
    fun start() {
        IncomingTransferUiCoordinator.publish(
            IncomingTransferUiState(
                taskId, "Peer", null, "test.txt", 1, 32L, IncomingTransferUiStatus.RECEIVING,
            ),
        )
    }

    @After
    fun cleanup() {
        IncomingTransferUiCoordinator.clear(taskId)
        frames.cancel()
        download.cancel()
        status.cancel()
    }

    private suspend fun awaitSession() =
        awaitIncomingSession(taskId, frames, download, status) { error("Unexpected data") }

    @Test(timeout = 2_000)
    fun closeAfterLocalCompletionDoesNotInterruptFinalization() = runBlocking {
        val loop = async(start = CoroutineStart.UNDISPATCHED) { awaitSession() }
        IncomingTransferUiCoordinator.complete(taskId, emptyList(), partial = false)
        frames.close(EOFException())
        loop.await()
        assertFalse(download.isCancelled)
        assertEquals(IncomingTransferUiStatus.SUCCESS, IncomingTransferUiCoordinator.get(taskId)?.status)
    }

    @Test(timeout = 2_000)
    fun cleanCloseAfterPartialSaveEndsNormally() = runBlocking {
        IncomingTransferUiCoordinator.complete(taskId, emptyList(), partial = true)
        frames.close()
        awaitSession()
        assertEquals(IncomingTransferUiStatus.PARTIAL, IncomingTransferUiCoordinator.get(taskId)?.status)
    }

    @Test(timeout = 2_000)
    fun lateRejectionCannotRevokeSavedFiles() = runBlocking {
        IncomingTransferUiCoordinator.complete(taskId, emptyList(), partial = false)
        status.complete(3 to "user refuse")
        awaitSession()
        assertEquals(IncomingTransferUiStatus.SUCCESS, IncomingTransferUiCoordinator.get(taskId)?.status)
    }

    @Test(timeout = 2_000)
    fun interruptedTransferPropagatesTheOriginalFailure() {
        val cause = EOFException("Peer closed during download")
        frames.close(cause)
        val failure = assertThrows(EOFException::class.java) { runBlocking { awaitSession() } }
        assertTrue(generateSequence<Throwable>(failure) { it.cause }.any { it === cause })
    }

    @Test(timeout = 2_000)
    fun cleanCloseBeforeLocalCompletionIsStillAnInterruption() {
        frames.close()
        assertThrows(ClosedReceiveChannelException::class.java) { runBlocking { awaitSession() } }
    }

    @Test(timeout = 2_000)
    fun failureIsNotACompletedReceipt() {
        IncomingTransferUiCoordinator.fail(taskId, "Interrupted")
        frames.close(EOFException())
        assertThrows(EOFException::class.java) { runBlocking { awaitSession() } }
        assertEquals(IncomingTransferUiStatus.FAILED, IncomingTransferUiCoordinator.get(taskId)?.status)
    }

    @Test(timeout = 2_000)
    fun refusalBeforeCompletionIsStillRemoteCancellation() {
        status.complete(3 to "User Refuse")
        val failure = assertThrows(CancelledByUserException::class.java) { runBlocking { awaitSession() } }
        assertTrue(failure.isRemote)
    }

    @Test(timeout = 2_000)
    fun otherPeerFailuresDoNotExposeTheRemoteReason() {
        status.complete(3 to "arbitrary peer data")
        val failure = assertThrows(IllegalStateException::class.java) { runBlocking { awaitSession() } }
        assertFalse(failure.message.orEmpty().contains("arbitrary peer data"))
    }

    @Test(timeout = 2_000)
    fun earlySuccessCannotSkipLocalDownload() = runBlocking {
        status.complete(1 to "ok")
        val loop = async(start = CoroutineStart.UNDISPATCHED) { awaitSession() }
        assertFalse(loop.isCompleted)
        download.complete(Unit)
        loop.await()
    }

    @Test(timeout = 2_000)
    fun bufferedFramesAreHandledBeforePeerClose() = runBlocking {
        frames.send(Frame.Text("ack"))
        frames.close()
        awaitIncomingSession(taskId, frames, download, status) {
            IncomingTransferUiCoordinator.complete(taskId, emptyList(), partial = false)
        }
        assertEquals(IncomingTransferUiStatus.SUCCESS, IncomingTransferUiCoordinator.get(taskId)?.status)
    }
}
