package me.rerere.rikkahub.data.kaithub

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Ciphertext lives outside backups and outside the app's settings/export paths. */
class AndroidKaitHubSessionStore(context: Context) : KaitHubSessionStore {
    private val file = AtomicFile(File(context.noBackupFilesDir, "kaithub-session"))
    private val lock = Any()

    override suspend fun read(): KaitHubSession? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (!file.baseFile.exists()) return@synchronized null
            try {
                val bytes = file.openRead().use { input ->
                    val buffer = ByteArray(4097)
                    var size = 0
                    while (size < buffer.size) {
                        val count = input.read(buffer, size, buffer.size - size)
                        if (count < 0) break
                        size += count
                    }
                    if (size > 4096) throw IOException("Invalid session file")
                    buffer.copyOf(size)
                }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                val data = DataInputStream(ByteArrayInputStream(bytes))
                if (data.readInt() != 1) throw IOException("Invalid session format")
                val iv = ByteArray(12).also { data.readFully(it) }
                cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
                val plain = cipher.doFinal(data.readBytes())
                DataInputStream(ByteArrayInputStream(plain)).use {
                    KaitHubSession(it.readUTF(), it.readUTF(), it.readLong())
                }
            } catch (_: GeneralSecurityException) {
                file.delete()
                null
            } catch (_: IOException) {
                file.delete()
                null
            } catch (_: IllegalArgumentException) {
                file.delete()
                null
            }
        }
    }

    override suspend fun write(session: KaitHubSession) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val plain = ByteArrayOutputStream().also { bytes ->
                DataOutputStream(bytes).use {
                    it.writeUTF(session.server.toString())
                    it.writeUTF(session.token)
                    it.writeLong(session.expiresAt)
                }
            }.toByteArray()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val encrypted = cipher.doFinal(plain)
            val output = file.startWrite()
            try {
                val data = DataOutputStream(output)
                data.writeInt(1)
                data.write(cipher.iv)
                data.write(encrypted)
                data.flush()
                file.finishWrite(output)
            } catch (error: Exception) {
                file.failWrite(output)
                throw error
            }
        }
    }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            file.delete()
            if (file.baseFile.exists()) throw IOException("Cannot clear KaitHUB session")
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
        }.generateKey()
    }

    private companion object {
        const val KEY_ALIAS = "kaithub.account.v1"
    }
}
