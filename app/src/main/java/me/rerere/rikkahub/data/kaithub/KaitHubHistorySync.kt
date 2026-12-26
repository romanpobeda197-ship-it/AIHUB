package me.rerere.rikkahub.data.kaithub

import android.util.AtomicFile
import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.service.ChatService
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.uuid.Uuid

private const val TAG = "KaitHubHistory"
private const val REFRESH_MS = 30_000L

@Serializable
private data class HistorySyncState(
    val cursor: Long = 0,
    val checkpoints: Map<String, KaitHubHistoryCheckpoint> = emptyMap(),
)

/** One sync worker for a verified account, sharing its lifetime and its Room database. */
internal class KaitHubHistorySync(
    private val store: AccountLocalStore,
    private val api: KaitHubAccountApi,
    private val session: KaitHubSession,
    private val chatService: ChatService,
) {
    private val stateFile = AtomicFile(File(store.filesRoot, "history-sync-v1.json"))
    private var state = HistorySyncState()

    @OptIn(FlowPreview::class)
    suspend fun run() {
        state = try {
            historyJson.decodeFromString(HistorySyncState.serializer(), stateFile.readFully().decodeToString())
        } catch (_: FileNotFoundException) {
            HistorySyncState()
        } catch (_: IllegalArgumentException) {
            Log.w(TAG, "Reading history checkpoints failed; restarting from the server index")
            HistorySyncState()
        }
        val localChanges = store.database.invalidationTracker
            .createFlow("ConversationEntity", emitInitialState = false)
            .debounce(750)
            .map { Unit }
        val refresh = flow {
            while (true) {
                emit(Unit)
                delay(REFRESH_MS)
            }
        }
        merge(localChanges, refresh).conflate().collect {
            api.reportHistory(store.userId, KaitHubHistoryPhase.SYNCING)
            try {
                val phase = if (sync()) KaitHubHistoryPhase.CURRENT else KaitHubHistoryPhase.PENDING
                api.reportHistory(store.userId, phase)
            } catch (error: KaitHubHttpException) {
                // Older Core deployments can still serve the account normally.
                api.reportHistory(store.userId, KaitHubHistoryPhase.OFFLINE)
                if (error.status != 404) Log.w(TAG, "History sync paused (HTTP ${error.status})")
            } catch (_: IOException) {
                api.reportHistory(store.userId, KaitHubHistoryPhase.OFFLINE)
                Log.w(TAG, "History sync paused; changes remain on this device")
            }
        }
    }

    private suspend fun sync() = store.withChatData { data ->
        // Pull first. A locally changed chat cannot overwrite a newer revision on another device.
        val deferred = mutableSetOf<Uuid>()
        var after = state.cursor
        do {
            val page = api.historyPage(session, after)
            for (entry in page.chats) {
                val base = checkpoint(entry.id)
                if (base != null && base.revision >= entry.revision) continue
                val record = api.historyRecord(session, entry.id)
                if (record.revision < entry.revision) throw IOException("History record is older than its index")
                val conversation = record.conversation
                val incoming = conversation?.fingerprint()
                val local = store.database.withTransaction {
                    data.conversations.getConversationById(entry.id)?.toHistoryConversation()?.fingerprint()
                }
                val accepted = when (reconcileHistory(base?.fingerprint, local, incoming)) {
                    HistoryIncoming.ACKNOWLEDGE -> true
                    HistoryIncoming.CONFLICT -> false
                    HistoryIncoming.APPLY -> chatService.applyHistoryWhenUnloaded(entry.id) {
                        if (conversation == null) {
                            val current = data.conversations.getConversationById(entry.id)
                            if (current?.toHistoryConversation()?.fingerprint() != local) {
                                false
                            } else {
                                current?.let { data.conversations.deleteConversation(it) }
                                true
                            }
                        } else {
                            store.database.withTransaction {
                                val current = data.conversations.getConversationById(entry.id)
                                if (current?.toHistoryConversation()?.fingerprint() != local) {
                                    false
                                } else {
                                    val assistant = store.settingsStore.awaitLoaded().getCurrentAssistant()
                                    val restored = conversation.restore(current, assistant.id)
                                    if (current == null) data.conversations.insertConversation(restored)
                                    else data.conversations.updateConversation(restored)
                                    true
                                }
                            }
                        }
                    }
                }
                if (!accepted) {
                    deferred += entry.id
                    continue
                }
                saveCheckpoint(entry.id, KaitHubHistoryCheckpoint(record.revision, incoming))
            }
            after = page.cursor
        } while (page.hasMore)
        if (deferred.isEmpty() && after != state.cursor) {
            saveState(state.copy(cursor = after))
        }

        var complete = deferred.isEmpty()
        val localIds = store.database.conversationDao().getAllIds().mapTo(mutableSetOf()) { Uuid.parse(it) }
        val previouslySynced = state.checkpoints.filterValues { it.fingerprint != null }.keys.map { Uuid.parse(it) }
        for (id in (localIds + previouslySynced) - deferred) {
            val base = checkpoint(id)
            val conversation = store.database.withTransaction {
                data.conversations.getConversationById(id)?.toHistoryConversation()
            }
            val fingerprint = conversation?.fingerprint()
            if (base?.fingerprint == fingerprint) continue
            try {
                val receipt = api.writeHistory(session, id, KaitHubHistoryWrite(base?.revision ?: 0, conversation))
                saveCheckpoint(id, KaitHubHistoryCheckpoint(receipt.revision, fingerprint))
            } catch (error: KaitHubHttpException) {
                complete = false
                when (error.status) {
                    409 -> Unit // Another client wrote first. Pull and reconcile on the next pass.
                    413 -> Log.w(TAG, "A chat exceeds the server history size limit")
                    else -> throw error
                }
            }
        }
        complete
    }

    private fun checkpoint(id: Uuid): KaitHubHistoryCheckpoint? = state.checkpoints[id.toString()]

    private fun saveCheckpoint(id: Uuid, checkpoint: KaitHubHistoryCheckpoint) {
        saveState(state.copy(checkpoints = state.checkpoints + (id.toString() to checkpoint)))
    }

    private fun saveState(updated: HistorySyncState) {
        val output = stateFile.startWrite()
        try {
            output.write(historyJson.encodeToString(HistorySyncState.serializer(), updated).encodeToByteArray())
            output.fd.sync()
        } catch (error: Exception) {
            stateFile.failWrite(output)
            throw error
        }
        stateFile.finishWrite(output)
        state = updated
    }
}
