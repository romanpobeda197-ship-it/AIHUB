package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.rerere.rikkahub.data.ai.*
import me.rerere.rikkahub.data.model.Conversation
import org.junit.Assert.*
import org.junit.Test
import kotlin.uuid.Uuid

class MemoryShutdownTest {
    @Test
    fun `shutdown finishes active worker releases hold and blocks new runs`() = runTest {
        val started = CompletableDeferred<Unit>()
        var finished = false
        var holds = 0
        var calls = 0
        val chat = Conversation(assistantId = Uuid.random(), messageNodes = emptyList())
        val pending = PendingMemoryConversation(chat.id, "memory", 10)
        val worker = object : MemoryConsolidationWorker {
            override suspend fun pendingOf(conversation: Conversation) = pending
            override suspend fun memoryIdsWithUpdates() = listOf("memory")
            override suspend fun findPending(memoryId: String) = listOf(pending)
            override suspend fun markConsolidated(conversation: Conversation) {}
            override suspend fun consolidate(
                memoryId: String,
                conversationIds: Set<Uuid>,
                fullReview: Boolean,
            ): MemoryConsolidationRun? {
                calls++
                started.complete(Unit)
                try { awaitCancellation() } finally { finished = true }
            }
        }
        val scheduler = MemoryConsolidationScheduler(
            scope = backgroundScope,
            worker = worker,
            keepAlive = MemoryDreamKeepAlive {
                holds++
                AutoCloseable { holds-- }
            },
        )
        scheduler.onTurnFinished(chat)
        started.await()
        scheduler.shutdown()
        assertTrue(finished)
        assertEquals(0, holds)
        assertEquals(MemoryConsolidationStatus(), scheduler.statusOf("memory").first())
        scheduler.organize("memory")
        scheduler.onTurnFinished(chat)
        scheduler.onAppHidden()
        runCurrent()
        assertEquals(1, calls)
        assertEquals(0, holds)
        scheduler.shutdown()
    }
}
