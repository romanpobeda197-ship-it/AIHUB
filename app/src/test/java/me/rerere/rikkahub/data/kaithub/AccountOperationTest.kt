package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AccountOperationTest {
    @Test
    fun `shutdown cancels active operation before closing and rejects new work`() = runTest {
        val lifetime = AccountLifetime(StandardTestDispatcher(testScheduler))
        val started = CompletableDeferred<Unit>()
        var finished = false
        val caller = launch {
            lifetime.run {
                started.complete(Unit)
                try { awaitCancellation() } finally { finished = true }
            }
        }
        started.await()
        lifetime.shutdown { assertTrue(finished) }
        caller.join()
        assertTrue(caller.isCancelled)
        try {
            lifetime.run { fail("Closed account executed work") }
            fail("Expected cancellation")
        } catch (_: CancellationException) {}
    }

    @Test
    fun `cancelling caller stops its operation`() = runTest {
        val lifetime = AccountLifetime(StandardTestDispatcher(testScheduler))
        val started = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()
        val caller = launch {
            lifetime.run {
                started.complete(Unit)
                try { awaitCancellation() } finally { finished.complete(Unit) }
            }
        }
        started.await()
        caller.cancel()
        caller.join()
        finished.await()
        lifetime.shutdown {}
    }
}
