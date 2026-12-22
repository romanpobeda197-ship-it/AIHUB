package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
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

    private class Storage : KaitHubAccountStorage {
        var active: String? = null
        var failOpen = false

        override suspend fun activate(server: HttpUrl, verifiedUserId: String, beforePublish: suspend () -> Unit) {
            if (failOpen) throw IOException("Cannot open storage")
            beforePublish()
            active = verifiedUserId
        }

        override suspend fun deactivate() {
            active = null
        }
    }

    private val storage = Storage()

    @Test
    fun `expired stored session never reaches server`() = runTest {
        val store = Store(session)
        val repo = KaitHubSessionRepository({ error("Must not call server") }, store, storage) { 200 }
        assertNull(repo.restore())
        assertNull(store.value)
    }

    @Test
    fun `unauthorized and forbidden sessions are removed`() = runTest {
        for (status in listOf(401, 403)) {
            val store = Store(session)
            val repo = KaitHubSessionRepository({ throw KaitHubHttpException(status) }, store, storage) { 100 }
            assertNull(repo.restore())
            assertNull(repo.profile.value)
            assertNull(store.value)
        }
    }

    @Test
    fun `network failure keeps credentials but clears stale profile`() = runTest {
        var offline = false
        val store = Store(session)
        val repo = KaitHubSessionRepository({ if (offline) throw IOException("offline") else profile }, store, storage) { 100 }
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
        val repo = KaitHubSessionRepository({ if (reject) throw KaitHubHttpException(401) else profile }, store, storage) { 100 }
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
        val repo = KaitHubSessionRepository({ started.complete(Unit); release.await(); profile }, store, storage) { 100 }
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
        val repo = KaitHubSessionRepository({ now = 200; profile }, store, storage) { now }
        assertNull(repo.restore())
        assertNull(store.value)
    }

    @Test
    fun `valid session is verified and persisted`() = runTest {
        val store = Store()
        val repo = KaitHubSessionRepository({ profile }, store, storage) { 100 }
        assertEquals(profile, repo.acceptVerifiedSession(session))
        assertSame(session, store.value)
        assertEquals(profile, repo.profile.value)
        assertEquals(profile.account.userId, storage.active)
        assertFalse(session.toString().contains("test-token"))
    }

    @Test
    fun `expired account access closes storage and cannot issue a Core credential`() = runTest {
        var now = 100L
        val store = Store()
        val repo = KaitHubSessionRepository({ profile }, store, storage) { now }
        repo.acceptVerifiedSession(session)
        assertSame(session, repo.sessionFor(profile.account.userId))
        assertNull(repo.sessionFor("other-user"))
        now = session.expiresAt
        assertNull(repo.sessionFor(profile.account.userId))
        repo.expireIfCurrent(session)
        assertNull(repo.profile.value)
        assertNull(repo.activeSession.value)
        assertNull(store.value)
        assertNull(storage.active)
    }

    @Test
    fun `a different account in the profile cannot be persisted`() = runTest {
        val store = Store()
        val repo = KaitHubSessionRepository({ profile }, store, storage) { 100 }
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
        val repo = KaitHubSessionRepository({ profile }, store, storage) { 100 }
        repo.restore()
        try {
            repo.signOut { throw IOException("offline") }
            fail("Expected network failure")
        } catch (_: IOException) {
            assertSame(session, store.value)
            assertEquals(profile, repo.profile.value)
        }

        repo.signOut { assertSame(session, it) }
        assertNull(storage.active)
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
        val repo = KaitHubSessionRepository({ profile }, store, storage) { 100 }
        val login = launch { repo.acceptVerifiedSession(session) }
        writing.await()
        assertNull(repo.profile.value)
        assertNull(store.value)
        assertNull(storage.active)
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
        val repo = KaitHubSessionRepository({ profile }, store, storage) { 100 }
        try {
            repo.acceptVerifiedSession(session)
            fail("Expected IOException")
        } catch (_: IOException) {
            assertNull(repo.profile.value)
        }
    }

    @Test
    fun `failed account storage does not save a new session and permits retry of a stored one`() = runTest {
        val store = Store()
        val repo = KaitHubSessionRepository({ profile }, store, storage) { 100 }
        storage.failOpen = true
        try {
            repo.acceptVerifiedSession(session)
            fail("Expected account storage failure")
        } catch (_: IOException) {
            assertNull(store.value)
            assertNull(repo.profile.value)
        }

        store.value = session
        try {
            repo.restore()
            fail("Expected account storage failure")
        } catch (_: IOException) {
            assertSame(session, store.value)
            assertNull(repo.profile.value)
            assertNull(storage.active)
        }
        storage.failOpen = false
        assertEquals(profile, repo.restore())
        assertEquals(profile.account.userId, storage.active)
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
