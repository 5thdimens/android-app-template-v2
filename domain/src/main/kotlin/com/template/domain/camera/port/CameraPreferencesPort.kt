package com.template.domain.camera.port

import com.template.core.foundation.result.AppResult
import com.template.domain.camera.model.CameraConfig
import kotlinx.coroutines.flow.Flow

/**
 * Persists the user's camera preferences (lens, flash) so the camera reopens
 * where they left it.
 */
interface CameraPreferencesPort {
    val config: Flow<CameraConfig>

    suspend fun updateConfig(config: CameraConfig): AppResult<Unit>

    companion object {
        /**
         * Failure metadata flag: the write acknowledgement was lost/timed out
         * after the update may already have been handed to the store, so the
         * caller must treat persistence as uncertain and compensate the
         * previous value.
         */
        const val METADATA_WRITE_UNCERTAIN = "camera_prefs_write_uncertain"
    }
}
