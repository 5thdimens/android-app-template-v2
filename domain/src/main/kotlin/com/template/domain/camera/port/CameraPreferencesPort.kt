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
}
