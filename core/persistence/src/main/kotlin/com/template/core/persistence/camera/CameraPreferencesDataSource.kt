package com.template.core.persistence.camera

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.template.core.foundation.error.AppError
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
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import java.util.concurrent.atomic.AtomicLong

// ReplaceFileCorruptionHandler makes the store itself self-healing: a
// corrupted prefs file is replaced with empty preferences and the DataStore
// keeps emitting (and accepts writes again), instead of the flow completing
// after one degraded emission with every later edit failing until the app
// data is cleared. The .catch below remains as a safety net for other
// (non-corruption) read failures.
private val Context.cameraPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "camera_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * [CameraPreferencesPort] backed by Preferences DataStore (private internal
 * storage). Unknown persisted values fall back to [CameraConfig] defaults.
 */
class CameraPreferencesDataSource(
    context: Context,
    private val logger: Logger? = null,
) : CameraPreferencesPort {

    private val dataStore: DataStore<Preferences> = context.applicationContext.cameraPreferencesDataStore

    // A corrupted/unreadable prefs file must degrade to defaults, not throw
    // into collectors (camera ViewModel, capture use case) as a crash. Any
    // read failure (corruption surfaces as IOException, but the store can
    // also fail with runtime exceptions) falls back the same way.
    //
    // The retry budget lives INSIDE flow{} (per collection), reset on every
    // successful emission: retryWhen's own attempt counter is monotonic for
    // the collection's lifetime, so a long-lived collector would die
    // (degrading to defaults forever) after its 3rd lifetime transient
    // error, however far apart. A budget kept on the instance (the previous
    // shape) was shared by every concurrent collector of this singleton —
    // one collector's failures could exhaust another's budget, and one
    // collector's success could silently refill it.
    override val config: Flow<CameraConfig> = flow {
        val retryAttempts = AtomicLong(0)
        emitAll(
            dataStore.data
                // Transient read failures (e.g. a momentarily locked prefs
                // file) retry with backoff before degrading: a bare catch
                // would emit defaults once and COMPLETE, freezing every
                // collector until the screen is recreated. Corruption itself
                // is handled upstream by ReplaceFileCorruptionHandler (which
                // keeps the flow alive); the catch below remains the
                // last-resort safety net.
                .onEach { retryAttempts.set(0) }
                .retryWhen { cause, _ ->
                    if (cause is CancellationException || cause is Error) throw cause
                    val attempt = retryAttempts.get()
                    if (attempt >= MAX_CONFIG_RETRIES) {
                        false
                    } else {
                        retryAttempts.incrementAndGet()
                        logger?.warn(
                            TAG,
                            "Retrying camera prefs read (attempt ${attempt + 1}) " +
                                "after ${cause.javaClass.simpleName}",
                        )
                        delay(CONFIG_RETRY_BASE_DELAY_MS * (1L shl attempt.toInt()) + attempt * 13)
                        true
                    }
                }
                .catch { t ->
                    if (t is CancellationException || t is Error) throw t
                    // Degraded-to-defaults must be visible, not silent:
                    // without this log a permanently unreadable prefs file
                    // is indistinguishable from "user has default config".
                    logger?.error(TAG, "Camera prefs read failed; degrading to defaults", t)
                    emit(emptyPreferences())
                },
        )
    }.map { prefs ->
        CameraConfig(
            lensFacing = prefs[LENS_KEY].toLensFacing(),
            flashMode = prefs[FLASH_KEY].toFlashMode(),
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
                )
            },
        ) {
            dataStore.edit { prefs ->
                prefs[LENS_KEY] = config.lensFacing.name
                prefs[FLASH_KEY] = config.flashMode.name
            }
        }

    private fun String?.toLensFacing(): LensFacing =
        LensFacing.entries.firstOrNull { it.name == this } ?: LensFacing.BACK

    private fun String?.toFlashMode(): FlashMode =
        FlashMode.entries.firstOrNull { it.name == this } ?: FlashMode.OFF

    private companion object {
        const val TAG = "CameraPreferences"

        val LENS_KEY = stringPreferencesKey("lens_facing")
        val FLASH_KEY = stringPreferencesKey("flash_mode")
        const val MAX_CONFIG_RETRIES = 3L
        const val CONFIG_RETRY_BASE_DELAY_MS = 100L
    }
}
