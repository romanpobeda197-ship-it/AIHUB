package me.rerere.rikkahub.data.kaithub

import android.content.Context
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import java.io.Closeable
import java.io.File

/** Owns one account's Room connection and private file root for a future scoped graph. */
internal class AccountLocalStore private constructor(
    val userId: String,
    val database: AppDatabase,
    val filesRoot: File,
) : Closeable {
    override fun close() = database.close()

    companion object {
        fun open(context: Context, verifiedUserId: String): AccountLocalStore {
            val namespace = AccountStorageNamespace.account(verifiedUserId)
            val root = File(context.filesDir, checkNotNull(namespace.filesDirectoryName))
            // File paths and Room connections must only be handed to an account-scoped graph.
            if (!root.isDirectory && !root.mkdirs()) {
                throw IllegalStateException("Cannot create account file root")
            }
            val database = AppDatabaseFactory.create(context, namespace.databaseName)
            return AccountLocalStore(verifiedUserId, database, root)
        }
    }
}
