package com.template.domain.camera.usecase

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.port.CameraPort
import com.template.domain.camera.port.CameraPreferencesPort
import com.template.domain.media.model.MediaItem
import com.template.domain.media.port.FileStorePort
import com.template.domain.media.port.MediaRepositoryPort
import kotlinx.coroutines.flow.first

/**
 * Captures one photo with the in-app camera and registers it in the
 * app-owned private library.
 *
 * Order matters for consistency:
 *  1. camera captures into private temp storage and promotes the file,
 *  2. repository registers metadata for the promoted file,
 *  3. library caps are enforced (oldest items pruned).
 *
 * If registration fails, the orphaned private file is deleted best-effort so
 * storage never leaks rows-less files.
 */
class CapturePhotoUseCase(
    private val cameraPort: CameraPort,
    private val mediaRepository: MediaRepositoryPort,
    private val cameraPreferences: CameraPreferencesPort,
    private val fileStore: FileStorePort,
) {
    suspend operator fun invoke(
        config: CameraConfig? = null,
    ): AppResult<MediaItem> {
        val effectiveConfig = config ?: cameraPreferences.config.first()
        val stored = when (val result = cameraPort.capture(effectiveConfig)) {
            is Result.Success -> result.value
            is Result.Failure -> return result
        }

        val registered = try {
            mediaRepository.registerCaptured(stored)
        } catch (t: kotlinx.coroutines.CancellationException) {
            // Cancelled mid-registration: the promoted file would leak as an
            // orphan if we simply propagated, so remove it best-effort first.
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                fileStore.delete(stored.ref)
            }
            throw t
        }
        if (registered is Result.Failure) {
            // Best-effort cleanup: never leave an unregistered private file.
            fileStore.delete(stored.ref)
            return AppError.System(
                code = "ERR_MEDIA_REGISTER_CAPTURE_FAILED",
                message = "Captured photo could not be registered",
                subsystem = AppError.Subsystem.MEDIA,
                cause = registered.error.cause,
            ).let { Result.Failure(it) }
        }

        mediaRepository.pruneLibrary(
            maxBytes = MediaRepositoryPort.DEFAULT_MAX_LIBRARY_BYTES,
            maxCount = MediaRepositoryPort.DEFAULT_MAX_LIBRARY_COUNT,
        )

        return registered
    }
}
