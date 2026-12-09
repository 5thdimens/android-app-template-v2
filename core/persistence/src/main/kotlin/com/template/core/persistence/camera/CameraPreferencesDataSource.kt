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
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.runCatchingAppErrorAsync
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.FlashMode
import com.template.domain.camera.model.LensFacing
import com.template.domain.camera.port.CameraPreferencesPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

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
class CameraPreferencesDataSource(context: Context) : CameraPreferencesPort {

    private val dataStore: DataStore<Preferences> = context.applicationContext.cameraPreferencesDataStore

    // A corrupted/unreadable prefs file must degrade to defaults, not throw
    // into collectors (camera ViewModel, capture use case) as a crash. Any
    // read failure (corruption surfaces as IOException, but the store can
    // also fail with runtime exceptions) falls back the same way.
    override val config: Flow<CameraConfig> = dataStore.data
        .catch { t ->
            if (t is CancellationException) throw t
            emit(emptyPreferences())
        }
        .map { prefs ->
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
                    message = t.message ?: "Saving camera prefs failed",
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
        val LENS_KEY = stringPreferencesKey("lens_facing")
        val FLASH_KEY = stringPreferencesKey("flash_mode")
    }
}
