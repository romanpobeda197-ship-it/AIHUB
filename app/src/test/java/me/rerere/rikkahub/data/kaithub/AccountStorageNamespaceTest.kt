package me.rerere.rikkahub.data.kaithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountStorageNamespaceTest {
    private val origin = "https://aihub.nrtstudio.pro:9443/"
    @Test
    fun `guest keeps legacy database and has no separate file root`() {
        val guest = AccountStorageNamespace.guest()
        assertEquals("rikka_hub", guest.databaseName)
        assertNull(guest.filesDirectoryName)
        assertEquals("settings", guest.settingsStoreName)
    }

    @Test
    fun `account names are stable distinct and do not expose server IDs`() {
        val a = AccountStorageNamespace.account(origin, "user-A")
        val b = AccountStorageNamespace.account(origin, "user-B")
        assertEquals(a.databaseName, AccountStorageNamespace.account(origin, "user-A").databaseName)
        assertNotEquals(a.databaseName, b.databaseName)
        assertNotEquals(a.filesDirectoryName, b.filesDirectoryName)
        assertNotEquals(a.settingsStoreName, b.settingsStoreName)
        assertEquals(a.settingsStoreName, AccountStorageNamespace.account(origin, "user-A").settingsStoreName)
        assertFalse(a.settingsStoreName.contains("user-A"))
        assertFalse(a.databaseName.contains("user-A"))
        assertFalse(a.filesDirectoryName!!.contains("user-A"))
        assertFalse(a.databaseName.contains('/'))
    }

    @Test
    fun `path-like account ID cannot escape its namespace`() {
        val namespace = AccountStorageNamespace.account(origin, "../../other/profile")
        assertEquals(75, namespace.databaseName.length)
        assertEquals(72, namespace.filesDirectoryName!!.length)
        assertFalse(namespace.filesDirectoryName!!.contains(".."))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `blank IDs are rejected`() {
        AccountStorageNamespace.account(origin, "   ")
    }

    @Test
    fun `same user ID on different servers has separate database files and settings`() {
        val production = AccountStorageNamespace.account(origin, "same-id")
        val staging = AccountStorageNamespace.account("https://staging.nrtstudio.pro/", "same-id")
        assertNotEquals(production.databaseName, staging.databaseName)
        assertNotEquals(production.filesDirectoryName, staging.filesDirectoryName)
        assertNotEquals(production.settingsStoreName, staging.settingsStoreName)
        assertEquals(production.databaseName, AccountStorageNamespace.account("https://AIHUB.NRTSTUDIO.PRO:9443/", "same-id").databaseName)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `insecure server origin is rejected`() {
        AccountStorageNamespace.account("http://aihub.nrtstudio.pro/", "user-A")
    }
}
