package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

interface KaitHubSessionStore {
    suspend fun read(): KaitHubSession?
    suspend fun write(session: KaitHubSession)
    suspend fun clear()
}

/** Account profile and session storage, independent of chat and MCP. */
class KaitHubSessionRepository(
    private val api: KaitHubProfileApi,
    private val store: KaitHubSessionStore,
    private val epochSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
    private val requireSafeAccountSwitch: suspend () -> Unit = {
        throw IllegalStateException("Account switching requires an isolated local data store")
    },
) {
    private val mutex = Mutex()
    private val mutableProfile = MutableStateFlow<KaitHubProfile?>(null)
    val profile = mutableProfile.asStateFlow()

    /** Serialize transitions so an old profile request cannot restore a signed-out account. */
    suspend fun restore(): KaitHubProfile? = mutex.withLock {
        mutableProfile.value = null
        val session = store.read() ?: return@withLock null
        if (session.expiresAt <= epochSeconds()) {
            store.clear()
            return@withLock null
        }
        requireSafeAccountSwitch()
        loadProfile(session)
    }

    internal suspend fun acceptVerifiedSession(
        session: KaitHubSession,
        expectedUserId: String? = null,
    ): KaitHubProfile = mutex.withLock {
        requireSafeAccountSwitch()
        mutableProfile.value = null
        store.clear()
        if (session.expiresAt <= epochSeconds()) throw IOException("Expired KaitHUB session")
        val result = loadProfile(session, publish = false) ?: throw IOException("KaitHUB session rejected")
        if (expectedUserId != null && result.account.userId != expectedUserId) {
            throw IOException("KaitHUB account mismatch")
        }
        withContext(NonCancellable) {
            store.write(session)
            mutableProfile.value = result
        }
        result
    }

    internal suspend fun signOut(revoke: suspend (KaitHubSession) -> Unit) = mutex.withLock {
        store.read()?.let { revoke(it) }
        clearStoredSession()
    }

    suspend fun clearLocalSession() = mutex.withLock {
        clearStoredSession()
    }

    private suspend fun clearStoredSession() {
        withContext(NonCancellable) {
            store.clear()
            mutableProfile.value = null
        }
    }

    private suspend fun loadProfile(session: KaitHubSession, publish: Boolean = true): KaitHubProfile? {
        val result = try {
            api.profile(session)
        } catch (error: KaitHubHttpException) {
            if (error.status == 401 || error.status == 403) {
                store.clear()
                return null
            }
            throw error
        }
        if (session.expiresAt <= epochSeconds()) {
            store.clear()
            return null
        }
        if (publish) mutableProfile.value = result
        return result
    }
}
