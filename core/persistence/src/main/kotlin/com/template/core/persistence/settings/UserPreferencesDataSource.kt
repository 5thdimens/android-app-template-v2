package com.template.core.persistence.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.template.core.foundation.error.AppError
import com.template.core.foundation.error.typeDisplayName
import com.template.core.foundation.log.Logger
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.runCatchingAppErrorAsync
import com.template.domain.settings.model.ThemeId
import com.template.domain.settings.model.ThemeMode
import com.template.domain.settings.model.UserPreferences
import com.template.domain.settings.port.UserPreferencesPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withTimeoutOrNull

// Self-healing like the camera prefs store: a corrupted file is replaced
// with empty preferences and the store keeps emitting/accepting writes.
// The read loop below remains the safety net for other (non-corruption)
// read failures.
private val Context.userPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "user_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * [UserPreferencesPort] backed by Preferences DataStore (private internal
 * storage). Read failures degrade to [UserPreferences] defaults instead of
 * throwing into collectors; unknown persisted enum names fall back to
 * [ThemeMode.SYSTEM].
 *
 * The primary constructor takes the store directly so JVM unit tests can
 * inject a fake; the [Context] secondary constructor is the app entry point.
 */
class UserPreferencesDataSource(
    private val dataStore: DataStore<Preferences>,
    private val logger: Logger? = null,
) : UserPreferencesPort {

    constructor(context: Context, logger: Logger? = null) : this(
        context.applicationContext.userPreferencesDataStore,
        logger,
    )

    // Same resilience shape as CameraPreferencesDataSource: read failures
    // never complete this flow — transient errors retry with capped
    // backoff, and after MAX_CONSECUTIVE_FAILURES consecutive failures the
    // collector is shown defaults (terminal degradation) while the loop
    // keeps re-subscribing, so a recovering store flows real values again
    // on the SAME collection (the settings screen, the shell theme). The
    // previous retryWhen+catch shape emitted defaults once and COMPLETED
    // after its retry budget, freezing collectors until recreated.
    // Corruption itself is handled upstream by ReplaceFileCorruptionHandler.
    //
    // Transparency: only UPSTREAM store failures drive the retry loop. The
    // catch operator is applied to dataStore.data itself and converts them
    // to the private [StoreReadFailure] marker; by the catch operator's
    // exception-transparency contract, exceptions thrown by downstream
    // operators or collectors pass through it unchanged, so the loop catches
    // ONLY the marker — downstream exceptions, caller CancellationException
    // and Error all propagate instead of being misread as store failures.
    override val preferences: Flow<UserPreferences> = flow {
        var consecutiveFailures = 0
        var degraded = false
        while (true) {
            try {
                emitAll(
                    flow { emitAll(dataStore.data) }
                        .onEach {
                            consecutiveFailures = 0
                            degraded = false
                        }
                        .catch { t ->
                            if (t is CancellationException || t is Error) throw t
                            throw StoreReadFailure(t)
                        },
                )
                // A hot store flow completing without error is unexpected:
                // re-subscribe rather than completing the collection (after
                // a small delay, so a misbehaving store cannot busy-spin).
                delay(READ_RETRY_BASE_DELAY_MS)
            } catch (t: StoreReadFailure) {
                // Only upstream store failures land here; everything else
                // propagates uncaught (see the transparency note above).
                val cause = t.cause ?: t
                // Capped so the backoff shift below stays bounded; the
                // degraded flag (not the counter) guards re-emission.
                consecutiveFailures = (consecutiveFailures + 1).coerceAtMost(MAX_BACKOFF_SHIFT + 2)
                logger?.warn(
                    TAG,
                    "User prefs read failed (consecutive=$consecutiveFailures): " +
                        cause.typeDisplayName(),
                )
                if (consecutiveFailures > MAX_CONSECUTIVE_FAILURES && !degraded) {
                    // Terminal degradation: emit defaults ONCE so collectors
                    // see a defined state; the retries below continue.
                    degraded = true
                    logger?.error(TAG, "User prefs read kept failing; degrading to defaults", cause)
                    emit(emptyPreferences())
                }
                delay(readBackoffMs(consecutiveFailures))
            }
        }
    }.map { prefs ->
        // Type-safe lookup via asMap + safe cast: Preferences.Key equality is
        // by NAME only and get(key) does an unchecked cast, so a wrong-typed
        // value under a known key name (parseable proto, so the corruption
        // handler never fires) would throw ClassCastException OUTSIDE the
        // guarded read flow above and crash collectors (incl. MainActivity's
        // cold-start read). Safe casts degrade just that key to its default.
        val values = prefs.asMap()
        UserPreferences(
            themeMode = (values[THEME_MODE_KEY] as? String).toThemeMode(),
            onboardingCompleted = (values[ONBOARDING_KEY] as? Boolean) ?: false,
            themeId = (values[THEME_ID_KEY] as? String).toThemeId(),
        )
    }

    override suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit> =
        runCatchingAppErrorAsync(
            errorFactory = { t ->
                AppError.System(
                    code = "ERR_PREFS_THEME_UPDATE_FAILED",
                    message = "Saving theme preference failed",
                    subsystem = AppError.Subsystem.PERSISTENCE,
                    cause = t,
                )
            },
        ) {
            editBounded(setOf(THEME_MODE_KEY)) { prefs -> prefs[THEME_MODE_KEY] = mode.name }
        }

    override suspend fun setThemeId(themeId: ThemeId): AppResult<Unit> =
        runCatchingAppErrorAsync(
            errorFactory = { t ->
                AppError.System(
                    code = "ERR_PREFS_THEME_ID_UPDATE_FAILED",
                    message = "Saving design theme preference failed",
                    subsystem = AppError.Subsystem.PERSISTENCE,
                    cause = t,
                )
            },
        ) {
            editBounded(setOf(THEME_ID_KEY)) { prefs -> prefs[THEME_ID_KEY] = themeId.name }
        }

    override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> =
        runCatchingAppErrorAsync(
            errorFactory = { t ->
                AppError.System(
                    code = "ERR_PREFS_ONBOARDING_UPDATE_FAILED",
                    message = "Saving onboarding preference failed",
                    subsystem = AppError.Subsystem.PERSISTENCE,
                    cause = t,
                )
            },
        ) {
            editBounded(setOf(ONBOARDING_KEY)) { prefs -> prefs[ONBOARDING_KEY] = completed }
        }

    /**
     * Bounded [DataStore.edit]: a wedged write (locked file, deadlocked
     * actor) must not suspend the caller forever. A timeout first runs a
     * short late-commit verification (the actor may still apply the edit);
     * only an unconfirmed write throws [PrefsWriteTimeoutException] — an
     * ORDINARY exception, so it maps to the typed failure instead of
     * escaping as caller cancellation (a raw TimeoutCancellationException
     * would be rethrown by runCatchingAppErrorAsync). Caller cancellation
     * still propagates: withTimeoutOrNull only converts its OWN timeout.
     */
    private suspend fun editBounded(
        targetKeys: Set<Preferences.Key<*>>,
        transform: suspend (MutablePreferences) -> Unit,
    ) {
        val before = withTimeoutOrNull(WRITE_TIMEOUT_MS) { dataStore.data.first() }
            ?: throw PrefsWriteTimeoutException(WRITE_TIMEOUT_MS)
        val expected = before.toMutablePreferences().apply { transform(this) }.toPreferences()
        // A commit-then-throw (lost ack) must go through the same late-commit
        // verification as a timeout — the camera-prefs/token stores already
        // do this; without it this setter returned Failure while the flow
        // emitted the new value (error shown, theme flips anyway).
        var editFailure: Throwable? = null
        val written = try {
            withTimeoutOrNull(WRITE_TIMEOUT_MS) { dataStore.edit(transform) }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            editFailure = t
            null
        }
        if (written != null) return
        // Late-commit reconciliation: the DataStore actor may still apply
        // the edit after our bounded wait expires (the session-token store
        // notes the same race). Reporting Failure while the value lands
        // makes the UI contradict itself (error shown, value applied).
        // Verify key-wise — only the keys this transform touched — briefly.
        val expectedMap = expected.asMap()
        var verifyFailure: Throwable? = null
        val landed = try {
            withTimeoutOrNull(VERIFY_TIMEOUT_MS) {
                dataStore.data.first { prefs ->
                    val current = prefs.asMap()
                    targetKeys.all { current[it] == expectedMap[it] }
                }
            }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            verifyFailure = t
            null
        }
        if (landed == null) {
            // Unconfirmed: surface the original edit failure when there is
            // one (typed mapping upstream), else the verification failure or timeout.
            editFailure?.let { throw it }
            verifyFailure?.let { throw it }
            throw PrefsWriteTimeoutException(WRITE_TIMEOUT_MS)
        }
    }

    /** Exponential backoff with a cap, so a dead store is retried at a bounded rate forever. */
    private fun readBackoffMs(consecutiveFailures: Int): Long {
        val shift = (consecutiveFailures - 1).coerceIn(0, MAX_BACKOFF_SHIFT)
        return minOf(READ_RETRY_BASE_DELAY_MS * (1L shl shift), MAX_READ_RETRY_DELAY_MS)
    }

    private fun String?.toThemeMode(): ThemeMode =
        ThemeMode.entries.firstOrNull { it.name == this } ?: ThemeMode.SYSTEM

    private fun String?.toThemeId(): ThemeId =
        ThemeId.entries.firstOrNull { it.name == this } ?: ThemeId.BREEZE

    private companion object {
        const val TAG = "UserPreferences"

        val THEME_MODE_KEY = stringPreferencesKey("theme_mode")
        val THEME_ID_KEY = stringPreferencesKey("theme_id")
        val ONBOARDING_KEY = booleanPreferencesKey("onboarding_completed")

        /** Consecutive read failures before collectors are shown defaults (retries continue). */
        const val MAX_CONSECUTIVE_FAILURES = 3
        const val READ_RETRY_BASE_DELAY_MS = 100L
        const val MAX_READ_RETRY_DELAY_MS = 5_000L
        const val MAX_BACKOFF_SHIFT = 6

        /** Bound for a single DataStore write. */
        const val WRITE_TIMEOUT_MS = 10_000L

        /** Window to confirm a late-committing edit after the write timeout. */
        const val VERIFY_TIMEOUT_MS = 2_000L
    }
}

/** Ordinary (non-cancellation) signal that a bounded DataStore write timed out. */
private class PrefsWriteTimeoutException(timeoutMs: Long) :
    IllegalStateException("DataStore write timed out after ${timeoutMs}ms")

/**
 * Private marker wrapping an UPSTREAM [DataStore.data] read failure, so the
 * keep-alive loop catches exactly those and never a downstream collector or
 * operator exception (which cannot be wrapped — see the catch operator's
 * exception transparency). Private: downstream code cannot forge one.
 */
private class StoreReadFailure(cause: Throwable) : Exception(cause)
