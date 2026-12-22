package me.rerere.rikkahub.data.kaithub

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Owns authenticated local storage independently of the guest application graph. */
internal class AccountLocalStores(context: Context, serverOrigin: String) : KaitHubAccountStorage {
    private val appContext = context.applicationContext
    private val origin = serverOrigin.toHttpUrl()
    private val owner = AccountStoreOwner(
        open = { userId ->
            withContext(Dispatchers.IO) { AccountLocalStore.open(appContext, origin.toString(), userId) }
        },
        close = { store: AccountLocalStore -> store.shutdown() },
    )
    val activeAccess = owner.activeAccess

    override suspend fun activate(server: HttpUrl, verifiedUserId: String, beforePublish: suspend () -> Unit) {
        require(server == origin) { "Unexpected account server" }
        owner.activate(verifiedUserId, beforePublish)
    }

    override suspend fun deactivate() = owner.clear()

    suspend fun chatGraph(
        access: AccountStoreOwner.Access,
        sessions: KaitHubSessionRepository,
        api: KaitHubAccountApi,
    ): AccountChatGraph {
        val session = sessions.sessionFor(access.userId)
        return owner.withStore(access) { it.chatGraph(sessions, api, session) }
    }

    suspend fun <T> withChatData(
        access: AccountStoreOwner.Access,
        block: suspend (AccountLocalStore.ChatData) -> T,
    ): T = owner.withStore(access) { it.withChatData(block) }
}
