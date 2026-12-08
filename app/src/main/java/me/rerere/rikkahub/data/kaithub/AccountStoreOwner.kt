package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Serializes account storage transitions. One instance must be owned by the application graph.
 * A failed close retains the old resource for retry and blocks opening any replacement.
 */
internal class AccountStoreOwner<S>(
    private val open: suspend (String) -> S,
    private val close: suspend (S) -> Unit,
) {
    private val mutex = Mutex()
    private var active: S? = null
    private var pendingClose: S? = null
    private val user = MutableStateFlow<String?>(null)
    val activeUserId = user.asStateFlow()

    suspend fun activate(verifiedUserId: String) {
        AccountStorageNamespace.account(verifiedUserId) // Validate before disturbing the active account.
        val caller = currentCoroutineContext()
        mutex.withLock {
            caller.ensureActive()
            if (user.value == verifiedUserId) return@withLock
            withContext(NonCancellable) {
                retire()
                caller.ensureActive()
                val next = open(verifiedUserId)
                // Cancellation while opening must not leave an unowned database.
                pendingClose = next
                try {
                    caller.ensureActive()
                } catch (error: Throwable) {
                    try { retire() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
                    throw error
                }
                active = next
                pendingClose = null
                user.value = verifiedUserId
            }
        }
    }

    suspend fun clear() = mutex.withLock {
        withContext(NonCancellable) { retire() }
    }

    private suspend fun retire() {
        user.value = null
        active?.let { pendingClose = it }
        active = null
        pendingClose?.let { close(it) }
        pendingClose = null
    }

    /**
     * The block must execute through the store's cancellable lifetime.
     * The expected ID prevents an old screen from accidentally operating on a new account.
     */
    suspend fun <T> withStore(expectedUserId: String, block: suspend (S) -> T): T {
        val store = mutex.withLock {
            check(user.value == expectedUserId) { "Account is no longer active" }
            checkNotNull(active) { "Account storage is unavailable" }
        }
        return block(store)
    }
}
