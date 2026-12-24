package com.template.core.persistence.remote

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.template.core.persistence.FakePreferencesDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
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
    fun saveWithNullRefresh_onFreshUnloadedInstance_keepsStoredRefreshToken() = runBlocking {
        val fake = FakePreferencesDataStore()
        assertTrue(SessionTokenDataSource(fake).saveTokens("access-1", "refresh-1"))

        // New process: cache not loaded yet. Saving only a new access token
        // must keep the persisted refresh token visible to later reads in
        // this same process too (not just to the next reopen).
        val reopened = SessionTokenDataSource(fake)
        assertTrue(reopened.saveTokens("access-2", null))
        assertEquals("access-2", reopened.readAccessToken())
        assertEquals("refresh-1", reopened.readRefreshToken())
        assertEquals("access-2", SessionTokenDataSource(fake).readAccessToken())
        assertEquals("refresh-1", SessionTokenDataSource(fake).readRefreshToken())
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
    fun saveTimeout_lateCommitCannotBeHiddenByAnEarlierRead() = runTest {
        val fake = FakePreferencesDataStore()
        val store = SessionTokenDataSource(fake)
        assertTrue(store.saveTokens("access-1", "refresh-1"))
        fake.writeDelayMillis = 11_000

        assertFalse(store.saveTokens("access-2", "refresh-2"))

        // At the 10s timeout the delayed edit is still pending. This read
        // sees the old value, but must not make that snapshot authoritative.
        assertEquals("access-1", store.readAccessToken())
        assertEquals(1, fake.dataCollections)

        advanceTimeBy(1_000)
        runCurrent() // Land the actor's delayed commit at 11s.

        assertEquals("access-2", store.readAccessToken())
        assertEquals("refresh-2", store.readRefreshToken())
        assertEquals(3, fake.dataCollections)

        // A later successful edit is serialized behind the uncertain one and
        // restores normal read caching, including null-refresh semantics.
        fake.writeDelayMillis = 0
        assertTrue(store.saveTokens("access-3", null))
        val collectionsAfterSave = fake.dataCollections
        assertEquals("access-3", store.readAccessToken())
        assertEquals("refresh-2", store.readRefreshToken())
        assertEquals(collectionsAfterSave, fake.dataCollections)
    }

    @Test
    fun clearTimeout_lateCommitCannotBeHiddenByAnEarlierRead() = runTest {
        val fake = FakePreferencesDataStore()
        val store = SessionTokenDataSource(fake)
        assertTrue(store.saveTokens("access-1", "refresh-1"))
        fake.writeDelayMillis = 11_000

        store.clearTokens()

        // The clear has timed out but has not landed yet. Reading the old
        // snapshot must not prevent the next read from seeing the late clear.
        assertEquals("access-1", store.readAccessToken())
        assertEquals(1, fake.dataCollections)

        advanceTimeBy(1_000)
        runCurrent() // Land the actor's delayed commit at 11s.

        assertNull(store.readAccessToken())
        assertNull(store.readRefreshToken())
        assertEquals(3, fake.dataCollections)

        // A successful clear is also a fresh authoritative snapshot and
        // restores the normal no-disk-IO read path.
        fake.writeDelayMillis = 0
        store.clearTokens()
        val collectionsAfterClear = fake.dataCollections
        assertNull(store.readAccessToken())
        assertNull(store.readRefreshToken())
        assertEquals(collectionsAfterClear, fake.dataCollections)
    }

    @Test
    fun saveCommitThenCancellation_rethrowsAndInvalidatesPreviousCache() = runTest {
        val fake = FakePreferencesDataStore()
        val dataStore = CommitThenHangDataStore(fake)
        val store = SessionTokenDataSource(dataStore)
        assertTrue(store.saveTokens("access-1", "refresh-1"))
        dataStore.hangAfterCommit = true
        var cancellationPropagated = false

        val job = launch {
            try {
                store.saveTokens("access-2", "refresh-2")
            } catch (t: CancellationException) {
                cancellationPropagated = true
                throw t
            }
        }
        runCurrent()
        assertEquals("access-2", fake.current[ACCESS_TOKEN_KEY])
        assertTrue("the save should be suspended after committing", job.isActive)

        job.cancelAndJoin()

        assertTrue("cancellation must propagate", cancellationPropagated)
        assertEquals("access-2", store.readAccessToken())
        assertEquals("refresh-2", store.readRefreshToken())
        val collectionsAfterReads = fake.dataCollections
        assertEquals("access-2", store.readAccessToken())
        assertEquals(collectionsAfterReads + 1, fake.dataCollections)
    }

    @Test
    fun clearCommitThenCancellation_rethrowsAndInvalidatesPreviousCache() = runTest {
        val fake = FakePreferencesDataStore()
        val dataStore = CommitThenHangDataStore(fake)
        val store = SessionTokenDataSource(dataStore)
        assertTrue(store.saveTokens("access-1", "refresh-1"))
        dataStore.hangAfterCommit = true
        var cancellationPropagated = false

        val job = launch {
            try {
                store.clearTokens()
            } catch (t: CancellationException) {
                cancellationPropagated = true
                throw t
            }
        }
        runCurrent()
        assertNull(fake.current[ACCESS_TOKEN_KEY])
        assertTrue("the clear should be suspended after committing", job.isActive)

        job.cancelAndJoin()

        assertTrue("cancellation must propagate", cancellationPropagated)
        assertNull(store.readAccessToken())
        assertNull(store.readRefreshToken())
        val collectionsAfterReads = fake.dataCollections
        assertNull(store.readAccessToken())
        assertEquals(collectionsAfterReads + 1, fake.dataCollections)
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

    @Test
    fun casEditRetry_whenSecondAttemptMismatches_returnsFalse() = runBlocking {
        val fake = FakePreferencesDataStore()
        assertTrue(SessionTokenDataSource(fake).saveTokens("access-1", "refresh-1"))
        val retryingStore = object : DataStore<Preferences> by fake {
            override suspend fun updateData(
                transform: suspend (Preferences) -> Preferences,
            ): Preferences {
                // Attempt 1 matches "refresh-1" and sets applied=true.
                transform(fake.current)
                // Simulate concurrent rotation before retry attempt 2.
                fake.updateData { prefs ->
                    prefs.toMutablePreferences().apply {
                        this[REFRESH_TOKEN_KEY] = "refresh-other"
                    }
                }
                // Attempt 2 sees mismatch and must reset applied=false.
                return fake.updateData(transform)
            }
        }
        val store = SessionTokenDataSource(retryingStore)

        val saved = store.saveTokensIfRefreshToken("refresh-1", "access-2", "refresh-2")

        assertFalse("mismatched retry attempt must return false", saved)
        assertEquals("access-1", store.readAccessToken())
        assertEquals("refresh-other", store.readRefreshToken())
    }

    /** Commits through the real fake, then holds the caller before it can return. */
    private class CommitThenHangDataStore(
        private val delegate: DataStore<Preferences>,
    ) : DataStore<Preferences> by delegate {
        var hangAfterCommit = false

        override suspend fun updateData(
            transform: suspend (Preferences) -> Preferences,
        ): Preferences {
            val committed = delegate.updateData(transform)
            if (hangAfterCommit) awaitCancellation()
            return committed
        }
    }

    private companion object {
        val ACCESS_TOKEN_KEY = stringPreferencesKey("access_token")
        val REFRESH_TOKEN_KEY = stringPreferencesKey("refresh_token")
    }
}
