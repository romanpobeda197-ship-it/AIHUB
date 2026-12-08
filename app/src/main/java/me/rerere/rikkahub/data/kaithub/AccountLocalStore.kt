package me.rerere.rikkahub.data.kaithub

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.createAccountSettingsStore
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.ChatDraftStore
import me.rerere.rikkahub.data.files.WorkspaceStorageFactory
import me.rerere.rikkahub.data.repository.FilesRepository
import me.rerere.workspace.WorkspaceManager
import java.io.Closeable
import java.io.File

/** Owns one account's Room connection and private file root for a future scoped graph. */
internal class AccountLocalStore private constructor(
    private val context: Context,
    val userId: String,
    val database: AppDatabase,
    val settingsStore: SettingsStore,
    val filesRoot: File,
    private val lifetime: AccountLifetime,
) : Closeable {
    val filesManager: FilesManager by lazy {
        FilesManager(context, FilesRepository(database.managedFileDao()), lifetime.workScope, filesRoot)
    }
    val chatDraftStore: ChatDraftStore by lazy { ChatDraftStore(context, filesManager, filesRoot) }
    val workspaceManager: WorkspaceManager by lazy { WorkspaceStorageFactory.create(context, filesRoot) }

    /** Finish account-owned writes before closing their Room connection. */
    suspend fun shutdown() {
        lifetime.shutdown { database.close() }
    }

    override fun close() = runBlocking(Dispatchers.IO) { shutdown() }

    companion object {
        fun open(context: Context, verifiedUserId: String): AccountLocalStore {
            val namespace = AccountStorageNamespace.account(verifiedUserId)
            val root = File(context.filesDir, checkNotNull(namespace.filesDirectoryName))
            // File paths and Room connections must only be handed to an account-scoped graph.
            if (!root.isDirectory && !root.mkdirs()) {
                throw IllegalStateException("Cannot create account file root")
            }
            val database = AppDatabaseFactory.create(context, namespace.databaseName)
            val lifetime = AccountLifetime()
            return AccountLocalStore(
                context = context.applicationContext,
                userId = verifiedUserId,
                database = database,
                settingsStore = createAccountSettingsStore(context, namespace.settingsStoreName, lifetime.storageScope),
                filesRoot = root,
                lifetime = lifetime,
            )
        }
    }
}
