package com.template.core.persistence.camera

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.template.core.foundation.error.AppError
import com.template.core.foundation.error.typeDisplayName
import com.template.core.foundation.log.Logger
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.runCatchingAppErrorAsync
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.FlashMode
import com.template.domain.camera.model.LensFacing
import com.template.domain.camera.port.CameraPreferencesPort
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

// ReplaceFileCorruptionHandler makes the store itself self-healing: a
// corrupted prefs file is replaced with empty preferences and the DataStore
// keeps emitting (and accepts writes again), instead of the flow completing
// after one degraded emission with every later edit failing until the app
// data is cleared. The read loop below remains as a safety net for other
// (non-corruption) read failures.
private val Context.cameraPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "camera_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * [CameraPreferencesPort] backed by Preferences DataStore (private internal
 * storage). Unknown persisted values fall back to [CameraConfig] defaults.
 *
 * The primary constructor takes the store directly so JVM unit tests can
 * inject a fake; the [Context] secondary constructor is the app entry point.
 */
class CameraPreferencesDataSource(
    private val dataStore: DataStore<Preferences>,
    private val logger: Logger? = null,
) : CameraPreferencesPort {

    constructor(context: Context, logger: Logger? = null) : this(
        context.applicationContext.cameraPreferencesDataStore,
        logger,
    )

    // A corrupted/unreadable prefs file must degrade to defaults, not throw
    // into collectors (camera ViewModel, capture use case) as a crash. Any
    // read failure (corruption surfaces as IOException, but the store can
    // also fail with runtime exceptions) falls back the same way.
    //
    // Read failures never complete this flow: transient errors retry with
    // capped backoff, and after MAX_CONSECUTIVE_FAILURES consecutive
    // failures the collector is shown defaults (terminal degradation) while
    // the loop keeps re-subscribing — a recovering store flows real values
    // again on the SAME collection. The previous retryWhen+catch shape
    // emitted defaults once and COMPLETED after its retry budget, freezing
    // collectors until the screen was recreated. The failure state lives
    // INSIDE flow{} (per collection): a budget on the instance would be
    // shared by every concurrent collector of this singleton — one
    // collector's failures could exhaust another's budget.
    //
    // Transparency: only UPSTREAM store failures drive the retry loop. The
    // catch operator is applied to dataStore.data itself and converts them
    // to the private [StoreReadFailure] marker; by the catch operator's
    // exception-transparency contract, exceptions thrown by downstream
    // operators or collectors pass through it unchanged, so the loop catches
    // ONLY the marker — downstream exceptions, caller CancellationException
    // and Error all propagate instead of being misread as store failures.
    override val config: Flow<CameraConfig> = flow {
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
                    "Camera prefs read failed (consecutive=$consecutiveFailures): " +
                        cause.typeDisplayName(),
                )
                if (consecutiveFailures > MAX_CONSECUTIVE_FAILURES && !degraded) {
                    // Terminal degradation: emit defaults ONCE so collectors
                    // see a defined state; the retries below continue.
                    degraded = true
                    logger?.error(TAG, "Camera prefs read kept failing; degrading to defaults", cause)
                    emit(emptyPreferences())
                }
                delay(readBackoffMs(consecutiveFailures))
            }
        }
    }.map { prefs ->
        // Safe-cast decode via asMap: a wrong-typed value under the key's name
        // is valid to Preferences (key equality ignores value type) and would
        // throw ClassCastException outside the guarded upstream read flow.
        val values = prefs.asMap()
        CameraConfig(
            lensFacing = (values[LENS_KEY] as? String).toLensFacing(),
            flashMode = (values[FLASH_KEY] as? String).toFlashMode(),
        )
    }

    override suspend fun updateConfig(config: CameraConfig): AppResult<Unit> =
        runCatchingAppErrorAsync(
            errorFactory = { t ->
                AppError.System(
                    code = "ERR_PREFS_CAMERA_UPDATE_FAILED",
                    // Fixed string: AppError.message is documented PII-free
                    // (throwable messages can embed private paths).
                    message = "Saving camera prefs failed",
                    subsystem = AppError.Subsystem.PERSISTENCE,
                    cause = t,
                    metadata = if (t is PrefsWriteFailureException && t.writeUncertain) {
                        mapOf(CameraPreferencesPort.METADATA_WRITE_UNCERTAIN to true)
                    } else {
                        emptyMap()
                    },
                )
            },
        ) {
            editBounded(setOf(LENS_KEY, FLASH_KEY)) { prefs ->
                prefs[LENS_KEY] = config.lensFacing.name
                prefs[FLASH_KEY] = config.flashMode.name
            }
        }

    /**
     * Bounded [DataStore.edit]: a wedged write (locked file, deadlocked
     * actor) must not suspend the caller forever. A timeout first runs a
     * short late-commit verification (the actor may still apply the edit);
     * only an unconfirmed write throws [PrefsWriteFailureException] — an
     * ORDINARY exception, so it maps to the typed failure instead of
     * escaping as caller cancellation (a raw TimeoutCancellationException
     * would be rethrown by runCatchingAppErrorAsync). Caller cancellation
     * still propagates: withTimeoutOrNull only converts its OWN timeout.
     * Any non-cancellation exception from the submitted edit is likewise
     * marked uncertain because the write may have committed before its
     * acknowledgement was lost.
     */
    private suspend fun editBounded(
        targetKeys: Set<Preferences.Key<*>>,
        transform: suspend (MutablePreferences) -> Unit,
    ) {
        val before = withTimeoutOrNull(WRITE_TIMEOUT_MS) { dataStore.data.first() }
            ?: throw PrefsWriteFailureException(WRITE_TIMEOUT_MS, writeUncertain = false)
        val expected = before.toMutablePreferences().apply { transform(this) }.toPreferences()
        val written = try {
            withTimeoutOrNull(WRITE_TIMEOUT_MS) { dataStore.edit(transform) }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            // The edit was already submitted; a failed acknowledgement (for
            // example an IO error after the atomic write) cannot prove the
            // transform did not commit. Report it as uncertain so callers
            // compensate the previous value.
            throw PrefsWriteFailureException(WRITE_TIMEOUT_MS, writeUncertain = true, cause = t)
        }
        if (written != null) return
        // Late-commit reconciliation: the DataStore actor may still apply
        // the edit after our bounded wait expires (the session-token store
        // notes the same race). Reporting Failure while the value lands
        // makes the UI contradict itself (error shown, value applied).
        // Verify key-wise — only the keys this transform touched — briefly.
        val expectedMap = expected.asMap()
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
            // The edit was already submitted and timed out. A failed or
            // failed-to-complete verification read cannot prove it will not
            // still land late, so report the write as uncertain.
            throw PrefsWriteFailureException(WRITE_TIMEOUT_MS, writeUncertain = true, cause = t)
        }
        if (landed == null) throw PrefsWriteFailureException(WRITE_TIMEOUT_MS, writeUncertain = true)
    }

    /** Exponential backoff with a cap, so a dead store is retried at a bounded rate forever. */
    private fun readBackoffMs(consecutiveFailures: Int): Long {
        val shift = (consecutiveFailures - 1).coerceIn(0, MAX_BACKOFF_SHIFT)
        return minOf(READ_RETRY_BASE_DELAY_MS * (1L shl shift), MAX_READ_RETRY_DELAY_MS)
    }

    private fun String?.toLensFacing(): LensFacing =
        LensFacing.entries.firstOrNull { it.name == this } ?: LensFacing.BACK

    private fun String?.toFlashMode(): FlashMode =
        FlashMode.entries.firstOrNull { it.name == this } ?: FlashMode.OFF

    private companion object {
        const val TAG = "CameraPreferences"

        val LENS_KEY = stringPreferencesKey("lens_facing")
        val FLASH_KEY = stringPreferencesKey("flash_mode")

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

/**
 * Ordinary (non-cancellation) signal that a bounded DataStore write failed,
 * timed out, or lost its acknowledgement. [writeUncertain] is true only when
 * an edit was actually submitted and may have committed; a pre-read timeout
 * cannot have persisted anything.
 */
private class PrefsWriteFailureException(
    timeoutMs: Long,
    val writeUncertain: Boolean,
    cause: Throwable? = null,
) : IllegalStateException(
    if (writeUncertain) {
        "DataStore write failed or timed out after ${timeoutMs}ms"
    } else {
        "DataStore write timed out after ${timeoutMs}ms"
    },
    cause,
)

/**
 * Private marker wrapping an UPSTREAM [DataStore.data] read failure, so the
 * keep-alive loop catches exactly those and never a downstream collector or
 * operator exception (which cannot be wrapped — see the catch operator's
 * exception transparency). Private: downstream code cannot forge one.
 */
private class StoreReadFailure(cause: Throwable) : Exception(cause)
