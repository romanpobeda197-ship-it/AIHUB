package me.rerere.rikkahub.data.kaithub

import java.security.MessageDigest

/** Stable, opaque names for a future per-account database and file root. */
internal class AccountStorageNamespace private constructor(private val digest: String?) {
    val databaseName: String get() = digest?.let { "kaithub_$it.db" } ?: "rikka_hub"
    val filesDirectoryName: String? get() = digest?.let { "kaithub/$it" }
    val settingsStoreName: String get() = digest?.let { "kaithub_${it}_settings" } ?: "settings"

    companion object {
        fun guest(): AccountStorageNamespace = AccountStorageNamespace(null)

        fun account(userId: String): AccountStorageNamespace {
            require(userId.isNotBlank() && userId.length <= 256) { "Invalid account ID" }
            // Domain separation keeps account storage separate from similarly named guest paths.
            val bytes = MessageDigest.getInstance("SHA-256")
                .digest(("KaitHUB account storage v1\u0000" + userId).toByteArray(Charsets.UTF_8))
            val name = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
            return AccountStorageNamespace(name)
        }
    }
}
