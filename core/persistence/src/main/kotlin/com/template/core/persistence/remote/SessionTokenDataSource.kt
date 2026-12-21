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
 * in-memory cache after a one-time bounded load, so the per-request
 * `accessToken()` path performs no disk IO; writes update the cache only
 * after the DataStore edit succeeds, so a token the caller was handed
 * is always one a later process will also read.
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
            val written = try {
                withTimeoutOrNull(WRITE_TIMEOUT_MS) {
                    dataStore.edit { prefs ->
                        prefs[ACCESS_TOKEN_KEY] = accessToken
                        if (rotatedRefreshToken != null) {
                            prefs[REFRESH_TOKEN_KEY] = rotatedRefreshToken
                        }
                    }
                } != null
            } catch (t: CancellationException) {
                throw t
            } catch (t: Exception) {
                logger?.warn(TAG, "Saving session tokens failed (${t.typeDisplayName()})")
                false
            }
            if (!written) {
                // The bounded wait expired or the edit failed: the edit may
                // still commit late on the DataStore actor, so cache and
                // disk can diverge. Invalidate the cache and force the next
                // read to reload from disk rather than trust either side.
                cachedAccessToken = null
                cachedRefreshToken = null
                loaded = false
                return@withLock false
            }
            cachedAccessToken = accessToken
            if (rotatedRefreshToken != null) cachedRefreshToken = rotatedRefreshToken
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
                throw t
            } catch (t: Exception) {
                logger?.warn(TAG, "Clearing session tokens failed (${t.typeDisplayName()})")
                false
            }
            if (cleared) {
                cachedAccessToken = null
                cachedRefreshToken = null
                loaded = true
            } else {
                // Disk may still hold the tokens (the edit failed or is
                // committing late): do NOT present a signed-out cache the
                // next process would contradict. Force a disk reload.
                cachedAccessToken = null
                cachedRefreshToken = null
                loaded = false
            }
        }
    }

    private suspend fun ensureLoaded() {
        if (loaded) return
        loadMutex.withLock {
            if (loaded) return@withLock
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
                loaded = true
            } else {
                // Timed-out/failed load: present signed-out for THIS read
                // but leave loaded=false so the next read retries against
                // disk (a late-committing save/clear must not be latched
                // out by one transient failure). The interceptor's own
                // 5s bound keeps a wedged store from pinning callers.
                cachedAccessToken = null
                cachedRefreshToken = null
            }
        }
    }

    private companion object {
        const val TAG = "SessionTokens"

        val ACCESS_TOKEN_KEY = stringPreferencesKey("access_token")
        val REFRESH_TOKEN_KEY = stringPreferencesKey("refresh_token")

        const val READ_TIMEOUT_MS = 10_000L
        const val WRITE_TIMEOUT_MS = 10_000L
    }
}
