package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class AccountStoreOwnerTest {
    @Test
    fun `replacement closes old store and rejects stale screen requests`() = runTest {
        val events = mutableListOf<String>()
        val owner = AccountStoreOwner(
            open = { id: String -> events.add("open $id"); id },
            close = { id: String -> events.add("close $id"); Unit },
        )
        owner.activate("a")
        owner.activate("a")
        owner.activate("b")
        assertEquals(listOf("open a", "close a", "open b"), events)
        try {
            owner.withStore("a") { fail("Stale screen reached new store") }
            fail("Expected stale account rejection")
        } catch (_: IllegalStateException) {}
        assertEquals("b", owner.withStore("b") { it })
        owner.clear()
        assertNull(owner.activeUserId.value)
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
        assertNull(owner.activeUserId.value)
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
        assertNull(owner.activeUserId.value)
        assertEquals(listOf("a"), closed)
    }

    @Test
    fun `open failure leaves no active account`() = runTest {
        val owner = AccountStoreOwner<String>(
            open = { throw IOException("open failed") },
            close = {},
        )
        try { owner.activate("a"); fail("Expected open failure") } catch (_: IOException) {}
        assertNull(owner.activeUserId.value)
        owner.clear()
    }
}
