package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountLifetimeTest {
    @Test
    fun `storage survives worker cleanup and closes before database`() = runTest {
        val lifetime = AccountLifetime(StandardTestDispatcher(testScheduler))
        val started = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        lifetime.workScope.launch {
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) {
                    assertTrue(lifetime.storageScope.coroutineContext[Job]!!.isActive)
                    val saved = CompletableDeferred<Unit>()
                    lifetime.storageScope.launch { events.add("saved"); saved.complete(Unit) }
                    saved.await()
                }
            }
        }
        started.await()
        lifetime.shutdown {
            assertFalse(lifetime.workScope.coroutineContext[Job]!!.isActive)
            assertFalse(lifetime.storageScope.coroutineContext[Job]!!.isActive)
            events.add("closed")
        }
        lifetime.shutdown { error("Database closed twice") }
        assertEquals(listOf("saved", "closed"), events)
    }

    @Test
    fun `caller cancellation cannot interrupt shutdown`() = runTest {
        val lifetime = AccountLifetime(StandardTestDispatcher(testScheduler))
        val started = CompletableDeferred<Unit>()
        val cleaning = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var closes = 0
        lifetime.workScope.launch {
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) {
                    cleaning.complete(Unit)
                    finish.await()
                }
            }
        }
        started.await()
        val closing = launch { lifetime.shutdown { closes++ } }
        cleaning.await()
        closing.cancel()
        val secondClose = launch { lifetime.shutdown { closes++ } }
        finish.complete(Unit)
        closing.join()
        secondClose.join()
        assertEquals(1, closes)
        assertFalse(lifetime.storageScope.coroutineContext[Job]!!.isActive)
    }
}
