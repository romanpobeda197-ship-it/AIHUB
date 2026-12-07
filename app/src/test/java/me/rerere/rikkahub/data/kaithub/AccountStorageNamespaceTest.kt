package me.rerere.rikkahub.data.kaithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountStorageNamespaceTest {
    @Test
    fun `guest keeps legacy database and has no separate file root`() {
        val guest = AccountStorageNamespace.guest()
        assertEquals("rikka_hub", guest.databaseName)
        assertNull(guest.filesDirectoryName)
        assertEquals("settings", guest.settingsStoreName)
    }

    @Test
    fun `account names are stable distinct and do not expose server IDs`() {
        val a = AccountStorageNamespace.account("user-A")
        val b = AccountStorageNamespace.account("user-B")
        assertEquals(a.databaseName, AccountStorageNamespace.account("user-A").databaseName)
        assertNotEquals(a.databaseName, b.databaseName)
        assertNotEquals(a.filesDirectoryName, b.filesDirectoryName)
        assertNotEquals(a.settingsStoreName, b.settingsStoreName)
        assertEquals(a.settingsStoreName, AccountStorageNamespace.account("user-A").settingsStoreName)
        assertFalse(a.settingsStoreName.contains("user-A"))
        assertFalse(a.databaseName.contains("user-A"))
        assertFalse(a.filesDirectoryName!!.contains("user-A"))
        assertFalse(a.databaseName.contains('/'))
    }

    @Test
    fun `path-like account ID cannot escape its namespace`() {
        val namespace = AccountStorageNamespace.account("../../other/profile")
        assertEquals(75, namespace.databaseName.length)
        assertEquals(72, namespace.filesDirectoryName!!.length)
        assertFalse(namespace.filesDirectoryName!!.contains(".."))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `blank IDs are rejected`() {
        AccountStorageNamespace.account("   ")
    }
}
