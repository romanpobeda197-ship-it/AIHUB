package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import java.io.IOException

interface KaitHubSessionStore {
    suspend fun read(): KaitHubSession?
    suspend fun write(session: KaitHubSession)
    suspend fun clear()
}

internal interface KaitHubAccountStorage {
    suspend fun activate(server: HttpUrl, verifiedUserId: String, beforePublish: suspend () -> Unit)
    suspend fun deactivate()
}

internal class KaitHubLocalSessionException(cause: Exception) :
    IOException("Could not activate local KaitHUB session", cause)

/** Publishes a profile only after its verified session and private store are ready. */
internal class KaitHubSessionRepository(
    private val api: KaitHubProfileApi,
    private val store: KaitHubSessionStore,
    private val accountStorage: KaitHubAccountStorage,
    private val epochSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val mutex = Mutex()
    private val mutableProfile = MutableStateFlow<KaitHubProfile?>(null)
    val profile = mutableProfile.asStateFlow()
    private val mutableSession = MutableStateFlow<KaitHubSession?>(null)
    internal val activeSession = mutableSession.asStateFlow()

    internal suspend fun sessionFor(userId: String): KaitHubSession? = mutex.withLock {
        mutableSession.value?.takeIf {
            profile.value?.account?.userId == userId && it.expiresAt > epochSeconds()
        }
    }

    internal suspend fun expireIfCurrent(expected: KaitHubSession): Unit = mutex.withLock {
        if (mutableSession.value === expected && expected.expiresAt <= epochSeconds()) {
            clearStoredSession()
        }
    }

    /** Serialize transitions so an old profile request cannot restore a signed-out account. */
    suspend fun restore(): KaitHubProfile? = mutex.withLock {
        mutableProfile.value = null
        deactivateOnFailure {
            val session = store.read()
            val result = session?.takeIf { it.expiresAt > epochSeconds() }?.let { loadProfile(it) }
            if (session == null || result == null) {
                clearStoredSession()
                null
            } else {
                activateSession(session, result, persist = false)
            }
        }
    }

    internal suspend fun acceptVerifiedSession(
        session: KaitHubSession,
        expectedUserId: String? = null,
    ): KaitHubProfile = mutex.withLock {
        localSessionStep { clearStoredSession() }
        if (session.expiresAt <= epochSeconds()) throw KaitHubHttpException(410)
        val result = api.profile(session)
        if (session.expiresAt <= epochSeconds()) throw KaitHubHttpException(410)
        if (expectedUserId != null && result.account.userId != expectedUserId) {
            throw IOException("KaitHUB account mismatch")
        }
        localSessionStep {
            deactivateOnFailure { activateSession(session, result, persist = true) }
        }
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
            mutableProfile.value = null
            mutableSession.value = null
            try {
                store.clear()
            } finally {
                accountStorage.deactivate()
            }
        }
    }

    private suspend fun activateSession(
        session: KaitHubSession,
        profile: KaitHubProfile,
        persist: Boolean,
    ): KaitHubProfile {
        currentCoroutineContext().ensureActive()
        return withContext(NonCancellable) {
            accountStorage.activate(session.server, profile.account.userId) {
                if (session.expiresAt <= epochSeconds()) throw IOException("Expired KaitHUB session")
                if (persist) store.write(session)
            }
            mutableSession.value = session
            mutableProfile.value = profile
            profile
        }
    }

    private suspend fun <T> deactivateOnFailure(block: suspend () -> T): T = try {
        block()
    } catch (failure: Exception) {
        // A cancelled or failed restore must not leave the previous account storage accessible.
        // A cancelled call might also arrive after a non-cancellable commit finished.
        if (mutableProfile.value == null) {
            mutableSession.value = null
            try {
                withContext(NonCancellable) { accountStorage.deactivate() }
            } catch (cleanup: Exception) {
                if (cleanup !== failure) failure.addSuppressed(cleanup)
            }
        }
        throw failure
    }

    private suspend fun <T> localSessionStep(block: suspend () -> T): T = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        throw KaitHubLocalSessionException(error)
    }

    private suspend fun loadProfile(session: KaitHubSession): KaitHubProfile? {
        val result = try {
            api.profile(session)
        } catch (error: KaitHubHttpException) {
            if (error.status == 401 || error.status == 403) {
                return null
            }
            throw error
        }
        return result.takeIf { session.expiresAt > epochSeconds() }
    }
}
