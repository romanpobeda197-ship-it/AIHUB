package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class KaitHubSessionTest {
    private val session = KaitHubSession("https://core.example.com", "test-token", 200)
    private val profile = KaitHubProfile(
        KaitHubAccount("user-a", "roman", "user", "account"),
        KaitHubUsage(100, 2, 98, 86400),
    )

    private class Store(var value: KaitHubSession? = null) : KaitHubSessionStore {
        override suspend fun read() = value
        override suspend fun write(session: KaitHubSession) { value = session }
        override suspend fun clear() { value = null }
    }

    @Test
    fun `expired stored session never reaches server`() = runTest {
        val store = Store(session)
        val repo = KaitHubSessionRepository({ error("Must not call server") }, store, { 200 }, { })
        assertNull(repo.restore())
        assertNull(store.value)
    }

    @Test
    fun `unauthorized and forbidden sessions are removed`() = runTest {
        for (status in listOf(401, 403)) {
            val store = Store(session)
            val repo = KaitHubSessionRepository({ throw KaitHubHttpException(status) }, store, { 100 }, { })
            assertNull(repo.restore())
            assertNull(repo.profile.value)
            assertNull(store.value)
        }
    }

    @Test
    fun `network failure keeps credentials but clears stale profile`() = runTest {
        var offline = false
        val store = Store(session)
        val repo = KaitHubSessionRepository({ if (offline) throw IOException("offline") else profile }, store, { 100 }, { })
        assertEquals(profile, repo.restore())
        offline = true
        try {
            repo.restore()
            fail("Expected IOException")
        } catch (_: IOException) {
            assertSame(session, store.value)
            assertNull(repo.profile.value)
        }
    }

    @Test
    fun `invalid replacement cannot expose previous account`() = runTest {
        val store = Store(session)
        var reject = false
        val repo = KaitHubSessionRepository({ if (reject) throw KaitHubHttpException(401) else profile }, store, { 100 }, { })
        repo.restore()
        reject = true
        try {
            repo.acceptVerifiedSession(KaitHubSession("https://core.example.com", "other", 300))
            fail("Expected rejection")
        } catch (_: IOException) {
            assertNull(store.value)
            assertNull(repo.profile.value)
        }
    }

    @Test
    fun `late profile cannot restore account after local signout completes`() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val store = Store(session)
        val repo = KaitHubSessionRepository({ started.complete(Unit); release.await(); profile }, store, { 100 }, { })
        val restore = launch { repo.restore() }
        started.await()
        val logout = launch { repo.clearLocalSession() }
        release.complete(Unit)
        restore.join()
        logout.join()
        assertNull(store.value)
        assertNull(repo.profile.value)
    }

    @Test
    fun `session expiring during request is discarded`() = runTest {
        var now = 100L
        val store = Store(session)
        val repo = KaitHubSessionRepository({ now = 200; profile }, store, { now }, { })
        assertNull(repo.restore())
        assertNull(store.value)
    }

    @Test
    fun `valid session is verified and persisted`() = runTest {
        val store = Store()
        val repo = KaitHubSessionRepository({ profile }, store, { 100 }, { })
        assertEquals(profile, repo.acceptVerifiedSession(session))
        assertSame(session, store.value)
        assertEquals(profile, repo.profile.value)
        assertFalse(session.toString().contains("test-token"))
    }

    @Test
    fun `a different account in the profile cannot be persisted`() = runTest {
        val store = Store()
        val repo = KaitHubSessionRepository({ profile }, store, { 100 }, { })
        try {
            repo.acceptVerifiedSession(session, expectedUserId = "user-b")
            fail("Expected account mismatch")
        } catch (_: IOException) {
            assertNull(store.value)
            assertNull(repo.profile.value)
        }
    }

    @Test
    fun `server signout keeps the session until revocation succeeds`() = runTest {
        val store = Store(session)
        val repo = KaitHubSessionRepository({ profile }, store, { 100 }, { })
        repo.restore()
        try {
            repo.signOut { throw IOException("offline") }
            fail("Expected network failure")
        } catch (_: IOException) {
            assertSame(session, store.value)
            assertEquals(profile, repo.profile.value)
        }

        repo.signOut { assertSame(session, it) }
        assertNull(store.value)
        assertNull(repo.profile.value)
    }

    @Test
    fun `replacement stays hidden until its token is saved`() = runTest {
        val writing = CompletableDeferred<Unit>()
        val finishWrite = CompletableDeferred<Unit>()
        val store = object : KaitHubSessionStore {
            var value: KaitHubSession? = null
            override suspend fun read() = value
            override suspend fun clear() { value = null }
            override suspend fun write(session: KaitHubSession) {
                writing.complete(Unit)
                finishWrite.await()
                value = session
            }
        }
        val repo = KaitHubSessionRepository({ profile }, store, { 100 }, { })
        val login = launch { repo.acceptVerifiedSession(session) }
        writing.await()
        assertNull(repo.profile.value)
        assertNull(store.value)
        finishWrite.complete(Unit)
        login.join()
        assertSame(session, store.value)
        assertEquals(profile, repo.profile.value)
    }

    @Test
    fun `failed token persistence never publishes a profile`() = runTest {
        val store = object : KaitHubSessionStore {
            override suspend fun read(): KaitHubSession? = null
            override suspend fun clear() {}
            override suspend fun write(session: KaitHubSession) { throw IOException("disk full") }
        }
        val repo = KaitHubSessionRepository({ profile }, store, { 100 }, { })
        try {
            repo.acceptVerifiedSession(session)
            fail("Expected IOException")
        } catch (_: IOException) {
            assertNull(repo.profile.value)
        }
    }

    @Test
    fun `new account is blocked by default before old token is cleared`() = runTest {
        val store = Store(session)
        val repo = KaitHubSessionRepository({ profile }, store, epochSeconds = { 100 })
        try {
            repo.acceptVerifiedSession(KaitHubSession("https://core.example.com", "new-token", 300))
            fail("Expected account switch guard")
        } catch (_: IllegalStateException) {
            assertSame(session, store.value)
            assertNull(repo.profile.value)
        }
    }

    @Test
    fun `stored account is blocked before profile request without local data boundary`() = runTest {
        val store = Store(session)
        val repo = KaitHubSessionRepository({ error("Must not request profile") }, store, { 100 })
        try {
            repo.restore()
            fail("Expected account switch guard")
        } catch (_: IllegalStateException) {
            assertSame(session, store.value)
            assertNull(repo.profile.value)
        }
    }

    @Test
    fun `unsafe server origins are rejected`() {
        for (url in listOf("http://core.example.com", "https://user:pass@core.example.com", "https://core.example.com/mcp", "https://core.example.com?key=x", "https://core.example.com/#x")) {
            try {
                KaitHubSession(url, "token", 200)
                fail("Expected invalid origin")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
    }
}
