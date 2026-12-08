package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

interface KaitHubSessionStore {
    suspend fun read(): KaitHubSession?
    suspend fun write(session: KaitHubSession)
    suspend fun clear()
}

/** Not connected to chat/MCP until account-owned local data and token revocation are implemented. */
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

    /** Internal seam for the OTP integration; does not issue tokens or authenticate phone numbers. */
    internal suspend fun acceptVerifiedSession(session: KaitHubSession): KaitHubProfile = mutex.withLock {
        requireSafeAccountSwitch()
        mutableProfile.value = null
        store.clear()
        if (session.expiresAt <= epochSeconds()) throw IOException("Expired KaitHUB session")
        val result = loadProfile(session, publish = false) ?: throw IOException("KaitHUB session rejected")
        try {
            store.write(session)
        } catch (error: Exception) {
            mutableProfile.value = null
            throw error
        }
        mutableProfile.value = result
        result
    }

    /** Local removal only. Server logout/revocation is not yet available in the verified backend. */
    suspend fun clearLocalSession() = mutex.withLock {
        mutableProfile.value = null
        store.clear()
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
