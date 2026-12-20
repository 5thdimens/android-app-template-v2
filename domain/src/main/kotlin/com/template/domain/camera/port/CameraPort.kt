package com.template.domain.camera.port

import com.template.core.foundation.result.AppResult
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.CameraState
import com.template.domain.media.model.StoredFile
import kotlinx.coroutines.flow.Flow

/**
 * In-app still-camera port (CameraX-backed in `:core:camera`).
 *
 * Preview binding is owned by the UI layer (it holds the AndroidView), which
 * drives the implementation through the UI-facing preview-binding interface
 * (`PreviewController` in `:core:camera`); all *operations* (capture,
 * reconfiguring) go through this port so feature ViewModels stay Android-free
 * and unit-testable.
 *
 * Captured files always land in private internal storage — never in the
 * public gallery.
 */
interface CameraPort {

    val state: Flow<CameraState>

    /**
     * Applies [config], rebinding use cases if necessary.
     *
     * Success means the config was APPLIED — never merely deferred: when a
     * capture is in flight the apply queues behind it and completes before
     * this returns. The one exception is a not-yet-attached preview, where
     * the config is recorded as the desired config that `attach` will apply
     * (documented queueing, not a dropped request). This honesty is what
     * `UpdateCameraConfigUseCase`'s persisted+applied invariant relies on.
     */
    suspend fun updateConfig(config: CameraConfig): AppResult<Unit>

    /**
     * Captures one still image into private storage and returns the stored
     * file (already promoted out of the temp area). Fails with
     * `AppError.System(CAMERA)` if the camera is not bound, a capture is
     * already in flight, or the platform capture fails — temp files are
     * cleaned up by the implementation on failure.
     */
    suspend fun capture(config: CameraConfig): AppResult<StoredFile>
}
