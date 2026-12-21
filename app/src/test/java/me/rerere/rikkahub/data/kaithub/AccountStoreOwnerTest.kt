package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class AccountStoreOwnerTest {
    @Test
    fun `guest to A to B to A rejects stale screens even for the same account`() = runTest {
        val events = mutableListOf<String>()
        val owner = AccountStoreOwner(
            open = { id: String -> events.add("open $id"); id },
            close = { id: String -> events.add("close $id"); Unit },
        )
        assertNull(owner.activeAccess.value)
        owner.activate("a")
        val firstA = checkNotNull(owner.activeAccess.value)
        owner.activate("a")
        assertSame(firstA, owner.activeAccess.value)
        owner.activate("b")
        val accountB = checkNotNull(owner.activeAccess.value)
        assertEquals("b", owner.withStore(accountB) { it })
        owner.activate("a")
        val secondA = checkNotNull(owner.activeAccess.value)
        assertNotSame(firstA, secondA)
        try {
            owner.withStore(firstA) { fail("Stale screen reached new store") }
            fail("Expected stale account rejection")
        } catch (_: IllegalStateException) {}
        assertEquals("a", owner.withStore(secondA) { it })
        owner.clear()
        assertNull(owner.activeAccess.value)
        assertEquals(listOf("open a", "close a", "open b", "close b", "open a", "close a"), events)
    }

    @Test
    fun `failed commit closes the unpublished account store`() = runTest {
        val closed = mutableListOf<String>()
        val owner = AccountStoreOwner(open = { id: String -> id }, close = { id -> closed.add(id) })
        try {
            owner.activate("a") {
                assertNull(owner.activeAccess.value)
                throw IOException("session save failed")
            }
            fail("Expected commit failure")
        } catch (_: IOException) {}
        assertNull(owner.activeAccess.value)
        assertEquals(listOf("a"), closed)
    }

    @Test
    fun `close failure blocks replacement and can be retried`() = runTest {
        var failClose = true
        val opened = mutableListOf<String>()
        val owner = AccountStoreOwner(
            open = { id: String -> opened.add(id); id },
            close = { _: String -> if (failClose) throw IOException("close failed") },
        )
        owner.activate("a")
        try { owner.activate("b"); fail("Expected close failure") } catch (_: IOException) {}
        assertNull(owner.activeAccess.value)
        assertEquals(listOf("a"), opened)
        failClose = false
        owner.activate("b")
        assertEquals(listOf("a", "b"), opened)
        owner.clear()
    }

    @Test
    fun `cancellation while opening closes unpublished store`() = runTest {
        val opening = CompletableDeferred<Unit>()
        val finishOpen = CompletableDeferred<Unit>()
        val closed = mutableListOf<String>()
        val owner = AccountStoreOwner(
            open = { id: String -> opening.complete(Unit); finishOpen.await(); id },
            close = { id: String -> closed.add(id); Unit },
        )
        val activation = launch { owner.activate("a") }
        opening.await()
        activation.cancel()
        finishOpen.complete(Unit)
        activation.join()
        assertNull(owner.activeAccess.value)
        assertEquals(listOf("a"), closed)
    }

    @Test
    fun `open failure leaves no active account`() = runTest {
        val owner = AccountStoreOwner<String>(
            open = { throw IOException("open failed") },
            close = {},
        )
        try { owner.activate("a"); fail("Expected open failure") } catch (_: IOException) {}
        assertNull(owner.activeAccess.value)
        owner.clear()
    }
}
