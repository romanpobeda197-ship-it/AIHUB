package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Stop producers before storage, so cancellation cleanup can finish pending writes. */
internal class AccountLifetime(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val workJob = SupervisorJob()
    private val storageJob = SupervisorJob()
    val workScope = CoroutineScope(workJob + dispatcher)
    val storageScope = CoroutineScope(storageJob + dispatcher)
    private val shutdownMutex = Mutex()
    private var closed = false

    /** Operations belong to the account, while caller cancellation still cancels its operation. */
    suspend fun <T> run(block: suspend () -> T): T {
        val operation = workScope.async { block() }
        return try {
            operation.await()
        } finally {
            operation.cancel()
        }
    }

    /** Must be called by the graph owner, outside this account's scopes. */
    suspend fun shutdown(closeDatabase: () -> Unit) = withContext(NonCancellable + dispatcher) {
        shutdownMutex.withLock {
            if (closed) return@withLock
            workJob.cancelAndJoin()
            storageJob.cancelAndJoin()
            closeDatabase()
            closed = true
        }
    }
}
