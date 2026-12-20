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
    fun `rejects symlink escaping account root`() {
        val root = temporaryFolder.newFolder("account")
        val outside = temporaryFolder.newFolder("outside")
        Files.createSymbolicLink(File(root, "upload").toPath(), outside.toPath())
        assertThrows(IllegalArgumentException::class.java) {
            ManagedFileRoot(root).relative("upload/private.txt")
        }
    }
}
