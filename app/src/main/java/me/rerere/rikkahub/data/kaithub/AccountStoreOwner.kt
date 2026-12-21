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
    class Access internal constructor(val userId: String)

    private val mutex = Mutex()
    private var active: S? = null
    private var pendingClose: S? = null
    private val access = MutableStateFlow<Access?>(null)
    val activeAccess = access.asStateFlow()

    suspend fun activate(verifiedUserId: String, beforePublish: suspend () -> Unit = {}) {
        require(verifiedUserId.isNotBlank() && verifiedUserId.length <= 256) { "Invalid account ID" }
        val caller = currentCoroutineContext()
        mutex.withLock {
            caller.ensureActive()
            if (access.value?.userId == verifiedUserId) {
                beforePublish()
                return@withLock
            }
            withContext(NonCancellable) {
                retire()
                caller.ensureActive()
                val next = open(verifiedUserId)
                // Cancellation while opening must not leave an unowned database.
                pendingClose = next
                try {
                    caller.ensureActive()
                    beforePublish()
                    caller.ensureActive()
                } catch (error: Throwable) {
                    try {
                        retire()
                    } catch (cleanup: Throwable) {
                        if (cleanup !== error) error.addSuppressed(cleanup)
                    }
                    throw error
                }
                active = next
                pendingClose = null
                access.value = Access(verifiedUserId)
            }
        }
    }

    suspend fun clear() = mutex.withLock {
        withContext(NonCancellable) { retire() }
    }

    private suspend fun retire() {
        access.value = null
        active?.let { pendingClose = it }
        active = null
        pendingClose?.let { close(it) }
        pendingClose = null
    }

    /**
     * The block must execute through the store's cancellable lifetime.
     * The access object belongs to one opening, including when the same user signs in again.
     */
    suspend fun <T> withStore(expectedAccess: Access, block: suspend (S) -> T): T {
        val store = mutex.withLock {
            check(access.value === expectedAccess) { "Account storage is no longer active" }
            checkNotNull(active) { "Account storage is unavailable" }
        }
        return block(store)
    }
}
