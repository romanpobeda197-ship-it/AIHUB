package me.rerere.rikkahub.data.kaithub

import me.rerere.rikkahub.data.db.dao.ConversationDAO
import me.rerere.rikkahub.data.db.dao.MemoryDAO

/** The current Room database is shared by every RikkaHub assistant and account. */
class LocalDataGate(
    private val conversations: ConversationDAO,
    private val memories: MemoryDAO,
) {
    suspend fun requireEmptyBeforeAccountSwitch() {
        if (conversations.countAll() > 0 || memories.countAll() > 0) {
            throw LocalAccountDataPresent()
        }
    }
}

class LocalAccountDataPresent : IllegalStateException(
    "Local conversations or memory exist; account switching requires isolated storage"
)
