package me.rerere.rikkahub.data.kaithub

import android.content.Context
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.MemoryRepository

/** Future application binding; not enabled until all guest services can be retired together. */
internal class AccountLocalStores(context: Context) {
    private val appContext = context.applicationContext
    private val owner = AccountStoreOwner(
        open = { userId -> AccountLocalStore.open(appContext, userId) },
        close = { store: AccountLocalStore -> store.shutdown() },
    )
    val activeUserId = owner.activeUserId

    suspend fun activate(verifiedUserId: String) = owner.activate(verifiedUserId)
    suspend fun clear() = owner.clear()

    suspend fun <T> withChatData(
        expectedUserId: String,
        block: suspend (ConversationRepository, MemoryRepository) -> T,
    ): T = owner.withStore(expectedUserId) { it.withChatData(block) }
}
