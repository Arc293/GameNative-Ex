package app.gamenative

import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.gamenative.utils.FakeDataStore
import app.gamenative.utils.installFakePrefManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SteamAccountsTest {
    private val user = stringPreferencesKey("user_name")
    private val token = byteArrayPreferencesKey("refresh_token_enc")
    private val access = byteArrayPreferencesKey("access_token_enc")
    private val client = longPreferencesKey("client_id")
    private val id = longPreferencesKey("steam_user_steam_id_64")

    @Test fun switchesEncryptedCredentialsAndForgetsInactiveSessions() = runBlocking {
        val store = FakeDataStore()
        installFakePrefManager(store).use {
            store.edit {
                it[user] = "Alice"
                it[token] = byteArrayOf(1)
                it[access] = byteArrayOf(2)
                it[client] = 42L
                it[id] = 100L
            }
            PrefManager.switchSteamAccount(null)
            assertEquals(listOf("alice"), PrefManager.savedSteamAccounts())
            assertNull(store.data.first()[token])
            assertNull(store.data.first()[id])
            store.edit {
                it[user] = "bob"
                it[token] = byteArrayOf(3)
            }
            PrefManager.switchSteamAccount("alice")
            assertEquals(listOf("bob"), PrefManager.savedSteamAccounts())
            assertEquals("alice", store.data.first()[user])
            assertArrayEquals(byteArrayOf(1), store.data.first()[token])
            assertArrayEquals(byteArrayOf(2), store.data.first()[access])
            assertEquals(42L, store.data.first()[client])
            PrefManager.switchSteamAccount("bob")
            assertArrayEquals(byteArrayOf(3), store.data.first()[token])
            assertNull(store.data.first()[client])
            assertNull(store.data.first()[access])
            PrefManager.forgetSteamAccount("alice")
            assertEquals(emptyList<String>(), PrefManager.savedSteamAccounts())
            assertArrayEquals(byteArrayOf(3), store.data.first()[token])
        }
    }
}
