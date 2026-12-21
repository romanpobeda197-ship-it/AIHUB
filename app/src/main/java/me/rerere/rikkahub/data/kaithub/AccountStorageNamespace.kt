package me.rerere.rikkahub.data.kaithub

import java.security.MessageDigest
import okhttp3.HttpUrl.Companion.toHttpUrl

internal const val ACCOUNT_FILES_DIRECTORY = "kaithub"

/** Stable, opaque names for a per-account database and file root. */
internal class AccountStorageNamespace private constructor(private val digest: String?) {
    val databaseName: String get() = digest?.let { "kaithub_$it.db" } ?: "rikka_hub"
    val filesDirectoryName: String? get() = digest?.let { "$ACCOUNT_FILES_DIRECTORY/$it" }
    val settingsStoreName: String get() = digest?.let { "kaithub_${it}_settings" } ?: "settings"

    companion object {
        fun guest(): AccountStorageNamespace = AccountStorageNamespace(null)

        fun account(serverOrigin: String, userId: String): AccountStorageNamespace {
            require(userId.isNotBlank() && userId.length <= 256) { "Invalid account ID" }
            val origin = serverOrigin.toHttpUrl()
            require(origin.isHttps && origin.username.isEmpty() && origin.password.isEmpty()) { "HTTPS origin required" }
            require(origin.encodedPath == "/" && origin.query == null && origin.fragment == null) { "Server origin required" }
            // Domain separation keeps account storage separate from similarly named guest paths.
            val bytes = MessageDigest.getInstance("SHA-256")
                .digest(("KaitHUB account storage v2\u0000" + origin + "\u0000" + userId).toByteArray(Charsets.UTF_8))
            val name = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
            return AccountStorageNamespace(name)
        }
    }
}
