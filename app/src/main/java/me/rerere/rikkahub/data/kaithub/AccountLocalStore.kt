package me.rerere.rikkahub.data.kaithub

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.createAccountSettingsStore
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.ChatDraftStore
import me.rerere.rikkahub.data.files.WorkspaceStorageFactory
import me.rerere.rikkahub.data.db.fts.MessageFtsManager
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.FilesRepository
import me.rerere.rikkahub.data.repository.FavoriteRepository
import me.rerere.rikkahub.data.repository.FolderRepository
import me.rerere.rikkahub.data.repository.GenMediaRepository
import me.rerere.rikkahub.data.repository.TranslationHistoryRepository
import me.rerere.workspace.WorkspaceManager
import java.io.Closeable
import java.io.File

/** Owns one account's Room connection, settings and private file root. */
internal class AccountLocalStore private constructor(
    private val context: Context,
    val userId: String,
    val database: AppDatabase,
    settingsStoreName: String,
    val filesRoot: File,
    private val lifetime: AccountLifetime,
) : Closeable {
    private val graphMutex = Mutex()
    private var graph: AccountChatGraph? = null
    private var retiring = false

    suspend fun chatGraph(
        sessions: KaitHubSessionRepository,
        api: KaitHubAccountApi,
        session: KaitHubSession?,
    ): AccountChatGraph =
        graphMutex.withLock {
            check(!retiring) { "Account storage is no longer active" }
            graph ?: AccountChatGraph(context, this, sessions, api, session).also { graph = it }
        }

    val settingsStore: SettingsStore by lazy {
        createAccountSettingsStore(context, settingsStoreName, lifetime.storageScope)
    }
    val filesManager: FilesManager by lazy {
        FilesManager(context, FilesRepository(database.managedFileDao()), lifetime.workScope, filesRoot)
    }
    val chatDraftStore: ChatDraftStore by lazy { ChatDraftStore(context, filesManager, filesRoot) }
    val workspaceManager: WorkspaceManager by lazy { WorkspaceStorageFactory.create(context, filesRoot) }

    private val conversationRepository by lazy {
        ConversationRepository(
            conversationDAO = database.conversationDao(),
            messageNodeDAO = database.messageNodeDao(),
            favoriteDAO = database.favoriteDao(),
            database = database,
            filesManager = filesManager,
            messageFtsManager = MessageFtsManager(database),
        )
    }
    private val memoryRepository by lazy { MemoryRepository(database.memoryDao()) }
    private val favoriteRepository by lazy { FavoriteRepository(database.favoriteDao()) }
    private val folderRepository by lazy {
        FolderRepository(database.folderDao(), database.conversationDao())
    }
    private val translationHistoryRepository by lazy {
        TranslationHistoryRepository(database.translationHistoryDao())
    }
    private val genMediaRepository by lazy { GenMediaRepository(database.genMediaDao()) }

    internal class ChatData(
        val conversations: ConversationRepository,
        val memory: MemoryRepository,
        val favorites: FavoriteRepository,
        val folders: FolderRepository,
        val translations: TranslationHistoryRepository,
        val generatedMedia: GenMediaRepository,
        val drafts: ChatDraftStore,
    )

    /** Do not retain repositories or return cold flows; collect them inside this block. */
    suspend fun <T> withChatData(
        block: suspend (ChatData) -> T,
    ): T = lifetime.run {
        block(
            ChatData(
                conversationRepository,
                memoryRepository,
                favoriteRepository,
                folderRepository,
                translationHistoryRepository,
                genMediaRepository,
                chatDraftStore,
            )
        )
    }

    /** Finish account-owned writes before closing their Room connection. */
    suspend fun shutdown() {
        graphMutex.withLock {
            retiring = true
            graph?.shutdown()
            graph = null
            lifetime.shutdown { database.close() }
        }
    }

    override fun close() = runBlocking(Dispatchers.IO) { shutdown() }

    companion object {
        fun open(context: Context, serverOrigin: String, verifiedUserId: String): AccountLocalStore {
            val namespace = AccountStorageNamespace.account(serverOrigin, verifiedUserId)
            val root = File(context.filesDir, checkNotNull(namespace.filesDirectoryName))
            // File paths and Room connections must only be handed to an account-scoped graph.
            if (!root.mkdirs() && !root.isDirectory) {
                throw IllegalStateException("Cannot create account file root")
            }
            val database = AppDatabaseFactory.create(context, namespace.databaseName)
            try {
                database.openHelper.writableDatabase
                return AccountLocalStore(
                    context = context.applicationContext,
                    userId = verifiedUserId,
                    database = database,
                    settingsStoreName = namespace.settingsStoreName,
                    filesRoot = root,
                    lifetime = AccountLifetime(),
                )
            } catch (failure: Throwable) {
                try {
                    database.close()
                } catch (cleanup: Throwable) {
                    failure.addSuppressed(cleanup)
                }
                throw failure
            }
        }
    }
}
