package me.rerere.rikkahub.data.sync

import org.junit.Assert.assertThrows
import org.junit.Test

class BackupAccountBoundaryTest {
    @Test
    fun `legacy backup accepts guest database only`() {
        requireGuestBackupDatabase("rikka_hub")
        for (name in listOf(null, "kaithub_account.db", "/tmp/kaithub_account.db")) {
            assertThrows(IllegalStateException::class.java) {
                requireGuestBackupDatabase(name)
            }
        }
    }
}
