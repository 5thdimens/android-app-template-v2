package com.template.core.persistence.remote

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.template.core.foundation.error.typeDisplayName
import com.template.core.foundation.log.Logger
import com.template.domain.remote.port.SessionTokenStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

// Self-healing like the other prefs stores: a corrupted file is replaced
// with empty preferences (signed-out) and the store keeps working.
private val Context.sessionTokensDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "session_tokens",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * [SessionTokenStore] backed by Preferences DataStore in private internal
 * storage (`filesDir/datastore/session_tokens.preferences_pb`), excluded
 * from backup like every other app domain. Reads are served from an
 * in-memory cache after a bounded load while no write outcome is uncertain,
 * so the per-request `accessToken()` path normally performs no disk IO;
 * writes update the cache only after the DataStore edit succeeds, so a token
 * the caller was handed is always one a later process will also read.
 *
 * Failure posture: ordinary storage failures degrade (reads -> null,
 * saves -> false) with the throwable *class name* logged — token values
 * never reach a log line. Cancellation propagates.
 *
 * Security note (template seam): DataStore preferences are plain
 * protobuf in the app sandbox, not encrypted at rest. A production fork
 * handling real credentials should back this port with an Android
 * Keystore-wrapped cipher (or a Keystore-backed vault) behind the same
 * [SessionTokenStore] contract — callers must not change.
 *
 * The primary constructor takes the store directly so JVM unit tests can
 * inject a fake; the [Context] secondary constructor is the app entry point.
 */
class SessionTokenDataSource(
    private val dataStore: DataStore<Preferences>,
    private val logger: Logger? = null,
) : SessionTokenStore {

    constructor(context: Context, logger: Logger? = null) : this(
        context.applicationContext.sessionTokensDataStore,
        logger,
    )

    private val loadMutex = Mutex()

    @Volatile private var loaded = false

    // An edit whose outcome is unknown may still commit on DataStore's actor
    // after this call has failed, timed out, or been cancelled. Reads can
    // refresh the visible snapshot, but cannot clear this flag: no particular
    // read proves that an arbitrarily late commit will not follow it. Only a
    // later successful edit, serialized behind the uncertain one, can make
    // the cache authoritative again.
    @Volatile private var hasUncertainWrite = false

    @Volatile private var cachedAccessToken: String? = null
    @Volatile private var cachedRefreshToken: String? = null

    override suspend fun readAccessToken(): String? {
        ensureLoaded()
        return cachedAccessToken?.takeIf { it.isNotBlank() }
    }

    override suspend fun readRefreshToken(): String? {
        ensureLoaded()
        return cachedRefreshToken?.takeIf { it.isNotBlank() }
    }

    override suspend fun saveTokens(accessToken: String, refreshToken: String?): Boolean {
        if (accessToken.isBlank()) return false
        // A blank refresh token must never overwrite a stored valid one
        // (reads already treat blank as absent, so persisting "" would
        // silently destroy the session's only refresh credential).
        // Blank == "no rotation supplied": keep the stored refresh token.
        val rotatedRefreshToken = refreshToken?.takeIf { it.isNotBlank() }
        // Serialized with loads/clears under loadMutex: a load in flight
        // with a pre-write snapshot must never overwrite a fresher save.
        return loadMutex.withLock {
            val writtenPrefs = try {
                withTimeoutOrNull(WRITE_TIMEOUT_MS) {
                    dataStore.edit { prefs ->
                        prefs[ACCESS_TOKEN_KEY] = accessToken
                        if (rotatedRefreshToken != null) {
                            prefs[REFRESH_TOKEN_KEY] = rotatedRefreshToken
                        }
                    }
                }
            } catch (t: CancellationException) {
                // Cancellation does not prove that the actor did not commit.
                invalidateCacheAfterUncertainWrite()
                throw t
            } catch (t: Exception) {
                logger?.warn(TAG, "Saving session tokens failed (${t.typeDisplayName()})")
                null
            }
            if (writtenPrefs == null) {
                // The bounded wait expired or the edit failed: the edit may
                // still commit late on the DataStore actor, so cache and
                // disk can diverge. Keep reloading until a later successful
                // serialized write supplies an authoritative snapshot.
                invalidateCacheAfterUncertainWrite()
                return@withLock false
            }
            // Seed the cache from the state the edit actually persisted:
            // a null refresh means "keep the stored refresh", which on a
            // fresh instance (cache not yet loaded) lives only on disk.
            cachedAccessToken = writtenPrefs[ACCESS_TOKEN_KEY] ?: accessToken
            cachedRefreshToken = writtenPrefs[REFRESH_TOKEN_KEY]
            hasUncertainWrite = false
            loaded = true
            true
        }
    }

    override suspend fun clearTokens() {
        loadMutex.withLock {
            val cleared = try {
                withTimeoutOrNull(WRITE_TIMEOUT_MS) {
                    dataStore.edit { prefs ->
                        prefs.remove(ACCESS_TOKEN_KEY)
                        prefs.remove(REFRESH_TOKEN_KEY)
                    }
                } != null
            } catch (t: CancellationException) {
                // The clear may already have committed before cancellation.
                invalidateCacheAfterUncertainWrite()
                throw t
            } catch (t: Exception) {
                logger?.warn(TAG, "Clearing session tokens failed (${t.typeDisplayName()})")
                false
            }
            if (cleared) {
                cachedAccessToken = null
                cachedRefreshToken = null
                hasUncertainWrite = false
                loaded = true
            } else {
                // Disk may still hold the tokens (the edit failed or is
                // committing late): do NOT present a signed-out cache the
                // next process would contradict. Keep reloading until a
                // later successful serialized write is authoritative.
                invalidateCacheAfterUncertainWrite()
            }
        }
    }

    private suspend fun ensureLoaded() {
        if (loaded && !hasUncertainWrite) return
        loadMutex.withLock {
            if (loaded && !hasUncertainWrite) return@withLock
            val prefs = try {
                withTimeoutOrNull(READ_TIMEOUT_MS) { dataStore.data.first() }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Exception) {
                logger?.warn(TAG, "Loading session tokens failed (${t.typeDisplayName()})")
                null
            }
            if (prefs != null) {
                cachedAccessToken = prefs.get(ACCESS_TOKEN_KEY)
                cachedRefreshToken = prefs.get(REFRESH_TOKEN_KEY)
                // This snapshot is usable for the current read, but while an
                // earlier write is uncertain it is not a stable cache: that
                // write may commit immediately after this read. Stay unloaded
                // so every later read reloads until a successful write.
                loaded = !hasUncertainWrite
            } else {
                // Timed-out/failed load: present signed-out for THIS read
                // but leave loaded=false so the next read retries against
                // disk (a late-committing save/clear must not be latched
                // out by one transient failure). The interceptor's own
                // 5s bound keeps a wedged store from pinning callers.
                cachedAccessToken = null
                cachedRefreshToken = null
                loaded = false
            }
        }
    }

    private fun invalidateCacheAfterUncertainWrite() {
        cachedAccessToken = null
        cachedRefreshToken = null
        hasUncertainWrite = true
        loaded = false
    }

    private companion object {
        const val TAG = "SessionTokens"

        val ACCESS_TOKEN_KEY = stringPreferencesKey("access_token")
        val REFRESH_TOKEN_KEY = stringPreferencesKey("refresh_token")

        const val READ_TIMEOUT_MS = 10_000L
        const val WRITE_TIMEOUT_MS = 10_000L
    }
}
