package com.template.domain.camera.usecase

import com.template.core.foundation.result.AppResult
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.port.CameraPort
import com.template.domain.camera.port.CameraPreferencesPort

/**
 * Applies a new camera configuration to the live camera and persists it as
 * the user's preference for the next session.
 *
 * Persistence runs first: if saving fails the live camera is left untouched,
 * so UI state (driven by the persisted config) and the bound camera can never
 * silently disagree.
 */
class UpdateCameraConfigUseCase(
    private val cameraPort: CameraPort,
    private val cameraPreferences: CameraPreferencesPort,
) {
    suspend operator fun invoke(config: CameraConfig): AppResult<Unit> {
        val persisted = cameraPreferences.updateConfig(config)
        if (persisted is com.template.core.foundation.result.Result.Failure) return persisted
        return cameraPort.updateConfig(config)
    }
}
