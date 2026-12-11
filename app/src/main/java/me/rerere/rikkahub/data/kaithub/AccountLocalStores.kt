package me.rerere.rikkahub.data.kaithub

import android.content.Context

/** Future application binding; not enabled until all guest services can be retired together. */
internal class AccountLocalStores(context: Context, serverOrigin: String) {
    private val appContext = context.applicationContext
    private val owner = AccountStoreOwner(
        open = { userId -> AccountLocalStore.open(appContext, serverOrigin, userId) },
        close = { store: AccountLocalStore -> store.shutdown() },
    )
    val activeUserId = owner.activeUserId

    suspend fun activate(verifiedUserId: String) = owner.activate(verifiedUserId)
    suspend fun clear() = owner.clear()

    suspend fun <T> withChatData(
        expectedUserId: String,
        block: suspend (AccountLocalStore.ChatData) -> T,
    ): T = owner.withStore(expectedUserId) { it.withChatData(block) }
}
