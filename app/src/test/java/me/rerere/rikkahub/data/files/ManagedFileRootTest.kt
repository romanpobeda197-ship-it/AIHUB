package me.rerere.rikkahub.data.files

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ManagedFileRootTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test
    fun `resolves a managed file inside root`() {
        val root = temporaryFolder.newFolder("account")
        val file = ManagedFileRoot(root).relative("upload/photo.jpg")
        assertEquals(File(root, "upload/photo.jpg").canonicalFile, file)
    }

    @Test
    fun `rejects traversal absolute paths and invalid folders`() {
        val root = ManagedFileRoot(temporaryFolder.newFolder("account"))
        listOf("../other", "upload/../../other", "/tmp/other").forEach {
            assertThrows(IllegalArgumentException::class.java) { root.relative(it) }
        }
        listOf("..", "upload/other", "").forEach {
            assertThrows(IllegalArgumentException::class.java) { root.folder(it) }
        }
    }

    @Test
    fun `guest root rejects account files while account root resolves its own files`() {
        val root = temporaryFolder.newFolder("files")
        val account = File(root, "kaithub/account")
        val guest = ManagedFileRoot(root, excludedDirectory = "kaithub")

        assertThrows(IllegalArgumentException::class.java) {
            guest.relative("kaithub/account/upload/photo.jpg")
        }
        assertEquals(
            File(root, "kaithub-legacy/photo.jpg").canonicalFile,
            guest.relative("kaithub-legacy/photo.jpg"),
        )
        assertEquals(
            File(account, "upload/photo.jpg").canonicalFile,
            ManagedFileRoot(account).relative("upload/photo.jpg"),
        )
    }

    @Test
    fun `guest root rejects a symlink into account files`() {
        val root = temporaryFolder.newFolder("files")
        val account = File(root, "kaithub/account").apply { mkdirs() }
        File(account, "photo.jpg").writeText("account attachment")
        Files.createSymbolicLink(File(root, "alias").toPath(), account.toPath())

        val guest = ManagedFileRoot(root, excludedDirectory = "kaithub")
        assertThrows(IllegalArgumentException::class.java) {
            guest.relative("alias/photo.jpg")
        }
    }

    @Test
    fun `rejects symlink escaping account root`() {
        val root = temporaryFolder.newFolder("account")
        val outside = temporaryFolder.newFolder("outside")
        Files.createSymbolicLink(File(root, "upload").toPath(), outside.toPath())
        assertThrows(IllegalArgumentException::class.java) {
            ManagedFileRoot(root).relative("upload/private.txt")
        }
    }
}
