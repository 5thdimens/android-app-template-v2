package com.template.core.persistence.remote

import com.template.core.persistence.FakePreferencesDataStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTokenDataSourceTest {

    @Test
    fun saveThenRead_roundTripsBothTokens() = runBlocking {
        val store = SessionTokenDataSource(FakePreferencesDataStore())

        assertNull(store.readAccessToken())
        assertTrue(store.saveTokens("access-1", "refresh-1"))
        assertEquals("access-1", store.readAccessToken())
        assertEquals("refresh-1", store.readRefreshToken())
    }

    @Test
    fun saveWithNullRefresh_keepsStoredRefreshToken() = runBlocking {
        val store = SessionTokenDataSource(FakePreferencesDataStore())
        assertTrue(store.saveTokens("access-1", "refresh-1"))

        assertTrue(store.saveTokens("access-2", null))
        assertEquals("access-2", store.readAccessToken())
        assertEquals("refresh-1", store.readRefreshToken())
    }

    @Test
    fun freshInstance_readsPersistedTokens() = runBlocking {
        val fake = FakePreferencesDataStore()
        assertTrue(SessionTokenDataSource(fake).saveTokens("access-1", "refresh-1"))

        // A new instance (next process) sees the persisted pair.
        val reopened = SessionTokenDataSource(fake)
        assertEquals("access-1", reopened.readAccessToken())
        assertEquals("refresh-1", reopened.readRefreshToken())
    }

    @Test
    fun clearTokens_dropsBothTokens() = runBlocking {
        val store = SessionTokenDataSource(FakePreferencesDataStore())
        assertTrue(store.saveTokens("access-1", "refresh-1"))

        store.clearTokens()
        assertNull(store.readAccessToken())
        assertNull(store.readRefreshToken())
    }

    @Test
    fun saveWithBlankRefresh_keepsStoredRefreshToken() = runBlocking {
        val fake = FakePreferencesDataStore()
        val store = SessionTokenDataSource(fake)
        assertTrue(store.saveTokens("access-1", "refresh-1"))

        // A blank refresh (caller computed an empty rotation) must not
        // destroy the stored credential — reads treat blank as absent.
        assertTrue(store.saveTokens("access-2", ""))
        assertEquals("access-2", store.readAccessToken())
        assertEquals("refresh-1", store.readRefreshToken())
        assertEquals("refresh-1", SessionTokenDataSource(fake).readRefreshToken())
    }

    @Test
    fun blankAccessToken_isRejected() = runBlocking {
        val store = SessionTokenDataSource(FakePreferencesDataStore())
        assertTrue(!store.saveTokens("  ", "refresh-1"))
        assertNull(store.readAccessToken())
        assertNull(store.readRefreshToken())
    }
}
