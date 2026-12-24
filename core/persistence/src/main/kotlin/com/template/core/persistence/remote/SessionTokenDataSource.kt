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
import java.util.concurrent.atomic.AtomicBoolean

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

    override suspend fun saveTokens(accessToken: String, refreshToken: String?): Boolean =
        writeTokens(accessToken, refreshToken, expectedRefreshToken = null, clear = false)

    override suspend fun clearTokens() {
        writeTokens(accessToken = null, refreshToken = null, expectedRefreshToken = null, clear = true)
    }

    override suspend fun clearTokensIfRefreshToken(expected: String): Boolean {
        if (expected.isBlank()) return false
        return writeTokens(null, null, expectedRefreshToken = expected, clear = true)
    }

    override suspend fun saveTokensIfRefreshToken(
        expected: String,
        accessToken: String,
        refreshToken: String?,
    ): Boolean {
        if (expected.isBlank()) return false
        return writeTokens(accessToken, refreshToken, expectedRefreshToken = expected, clear = false)
    }

    /**
     * Serialized write under [loadMutex]. When [expectedRefreshToken] is
     * non-null, the edit is applied ONLY if the refresh token persisted at
     * edit time still equals it (compare-and-set inside DataStore's atomic
     * transform, so a concurrent sign-in/logout can never be overwritten by
     * a late refresh response). Cache fields are seeded from the snapshot
     * the edit actually returned, using type-safe lookups, and only after a
     * successful non-null edit result.
     */
    private suspend fun writeTokens(
        accessToken: String?,
        refreshToken: String?,
        expectedRefreshToken: String?,
        clear: Boolean,
    ): Boolean {
        if (!clear && accessToken.isNullOrBlank()) return false
        // A blank refresh token must never overwrite a stored valid one
        // (reads already treat blank as absent, so persisting "" would
        // silently destroy the session's only refresh credential).
        // Blank == "no rotation supplied": keep the stored refresh token.
        val rotatedRefreshToken = refreshToken?.takeIf { it.isNotBlank() }
        val applied = AtomicBoolean(false)
        return loadMutex.withLock {
            val writtenPrefs = try {
                withTimeoutOrNull(WRITE_TIMEOUT_MS) {
                    dataStore.edit { prefs ->
                        val currentRefresh = prefs.asMap()[REFRESH_TOKEN_KEY] as? String
                        val matches = expectedRefreshToken == null || currentRefresh == expectedRefreshToken
                        // DataStore may re-run the transform on retry/conflict.
                        applied.set(matches)
                        if (matches) {
                            if (clear) {
                                prefs.remove(ACCESS_TOKEN_KEY)
                                prefs.remove(REFRESH_TOKEN_KEY)
                            } else {
                                prefs[ACCESS_TOKEN_KEY] = checkNotNull(accessToken)
                                if (rotatedRefreshToken != null) {
                                    prefs[REFRESH_TOKEN_KEY] = rotatedRefreshToken
                                }
                            }
                        }
                    }
                }
            } catch (t: CancellationException) {
                // Cancellation does not prove that the actor did not commit.
                invalidateCacheAfterUncertainWrite()
                throw t
            } catch (t: Error) {
                // DataStore rethrows actor Errors to the edit caller; the write
                // may or may not have committed, so never keep a warm cache.
                invalidateCacheAfterUncertainWrite()
                throw t
            } catch (t: Exception) {
                logger?.warn(TAG, "Writing session tokens failed (${t.typeDisplayName()})")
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
            // Safe casts via asMap never throw on a wrong-typed entry.
            val values = writtenPrefs.asMap()
            val newAccess = values[ACCESS_TOKEN_KEY] as? String
            val newRefresh = values[REFRESH_TOKEN_KEY] as? String
            cachedAccessToken = newAccess
            cachedRefreshToken = newRefresh
            hasUncertainWrite = false
            loaded = true
            applied.get()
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
                // Type-safe lookup via asMap: a wrong-typed entry under a
                // known key name must degrade to null, never throw CCE
                // (SessionTokenStore contract: reads never throw on storage
                // failures / bad shapes, cancellation still propagates).
                val values = prefs.asMap()
                val readAccess = values[ACCESS_TOKEN_KEY] as? String
                val readRefresh = values[REFRESH_TOKEN_KEY] as? String
                cachedAccessToken = readAccess
                cachedRefreshToken = readRefresh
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
        hasUncertainWrite = true
        loaded = false
        cachedAccessToken = null
        cachedRefreshToken = null
    }

    private companion object {
        const val TAG = "SessionTokens"

        val ACCESS_TOKEN_KEY = stringPreferencesKey("access_token")
        val REFRESH_TOKEN_KEY = stringPreferencesKey("refresh_token")

        const val READ_TIMEOUT_MS = 10_000L
        const val WRITE_TIMEOUT_MS = 10_000L
    }
}
