package com.template.domain.camera.usecase

import com.template.core.foundation.error.AppError
import com.template.core.foundation.error.typeDisplayName
import com.template.core.foundation.log.Logger
import com.template.core.foundation.log.NoOpLogger
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.port.CameraPort
import com.template.domain.camera.port.CameraPreferencesPort
import com.template.domain.media.model.MediaItem
import com.template.domain.media.port.FileStorePort
import com.template.domain.media.port.MediaRepositoryPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Captures one photo with the in-app camera and registers it in the
 * app-owned private library.
 *
 * Order matters for consistency:
 *  1. camera captures into private temp storage and promotes the file,
 *  2. repository registers metadata for the promoted file,
 *  3. library caps are enforced (oldest items pruned; the just-registered
 *     item is sacred).
 *
 * Failure protocol: no [Exception] from any port escapes this use case as an
 * exception ([CancellationException] always propagates; [Error]s such as OOM
 * deliberately propagate too, matching the foundation kernel contract). The
 * fallback prefs read (null [config]) is time-bounded: a wedged prefs flow
 * must fail typed instead of suspending the capture (and trapping the
 * camera screen's Back suppression) forever.
 * If registration fails or throws, the orphaned private file is deleted
 * best-effort under [NonCancellable] with a guarded, logged cleanup so a
 * failing delete can never mask the original error or leak the file
 * silently. A failed registration returns the repository's original error
 * unchanged (code/user-facing key preserved for the UI).
 */
class CapturePhotoUseCase(
    private val cameraPort: CameraPort,
    private val mediaRepository: MediaRepositoryPort,
    private val cameraPreferences: CameraPreferencesPort,
    private val fileStore: FileStorePort,
    private val logger: Logger = NoOpLogger,
) {
    suspend operator fun invoke(
        config: CameraConfig? = null,
    ): AppResult<MediaItem> {
        val effectiveConfig = try {
            config ?: withTimeoutOrNull(PREFS_READ_TIMEOUT_MS) {
                cameraPreferences.config.first()
            } ?: return Result.Failure(
                AppError.System(
                    code = "ERR_PREFS_CAMERA_READ_FAILED",
                    message = "Could not read camera configuration",
                    subsystem = AppError.Subsystem.PERSISTENCE,
                    cause = IllegalStateException("Camera prefs read timed out"),
                ),
            )
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            return Result.Failure(
                AppError.System(
                    code = "ERR_PREFS_CAMERA_READ_FAILED",
                    message = "Could not read camera configuration",
                    subsystem = AppError.Subsystem.PERSISTENCE,
                    cause = t,
                ),
            )
        }

        val stored = try {
            when (val result = cameraPort.capture(effectiveConfig)) {
                is Result.Success -> result.value
                is Result.Failure -> return result
            }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            return Result.Failure(
                AppError.System(
                    code = "ERR_CAMERA_CAPTURE_FAILED",
                    message = "Camera capture failed",
                    subsystem = AppError.Subsystem.CAMERA,
                    cause = t,
                ),
            )
        }

        val registered = try {
            mediaRepository.registerCaptured(stored)
        } catch (t: CancellationException) {
            // Cancelled mid-registration: the promoted file would leak as an
            // orphan if we simply propagated, so remove it best-effort first.
            deleteCapturedFileQuietly(stored.ref)
            throw t
        } catch (t: Error) {
            // Errors propagate per the kernel contract, but only after the
            // promoted file is cleaned up like every other failure path.
            deleteCapturedFileQuietly(stored.ref)
            throw t
        } catch (t: Exception) {
            deleteCapturedFileQuietly(stored.ref)
            return Result.Failure(
                AppError.System(
                    code = "ERR_MEDIA_REGISTER_CAPTURE_FAILED",
                    message = "Captured photo could not be registered",
                    subsystem = AppError.Subsystem.MEDIA,
                    cause = t,
                ),
            )
        }
        if (registered is Result.Failure) {
            // Best-effort cleanup; the repository's error (code + user-facing
            // key) is returned unchanged so the UI can localise it.
            deleteCapturedFileQuietly(stored.ref)
            return registered
        }

        pruneQuietly(sacredId = (registered as Result.Success).value.id)
        return registered
    }

    private suspend fun pruneQuietly(sacredId: String) {
        try {
            val pruned = mediaRepository.pruneLibrary(
                maxBytes = MediaRepositoryPort.DEFAULT_MAX_LIBRARY_BYTES,
                maxCount = MediaRepositoryPort.DEFAULT_MAX_LIBRARY_COUNT,
                sacredId = sacredId,
            )
            if (pruned is Result.Failure) {
                // The photo is registered; a failed prune only means caps are
                // enforced on the next capture/import. Log, never fail here.
                logger.warn(TAG, "Prune after capture failed: ${pruned.error.code}")
            }
        } catch (t: CancellationException) {
            // Real caller cancellation wins. A spurious CE thrown by the
            // port while our job is still ACTIVE must not discard a capture
            // that already committed (pass-63 close/CE convention): rethrowing
            // it would cancel viewModelScope's coroutine silently and skip
            // navigation to the saved photo.
            if (!currentCoroutineContext().isActive) throw t
            logger.warn(TAG, "Prune after capture cancelled unexpectedly: ${t.typeDisplayName()}")
        } catch (t: Exception) {
            logger.warn(TAG, "Prune after capture threw: ${t.typeDisplayName()}")
        }
    }

    /**
     * Deletes [ref] under [NonCancellable] (a racing cancellation must not
     * leak the file) and never throws: cleanup failures are logged so they
     * cannot mask the original registration error.
     */
    private suspend fun deleteCapturedFileQuietly(ref: String) {
        try {
            val result = withContext(NonCancellable) { fileStore.delete(ref) }
            if (result is Result.Failure) {
                logger.warn(TAG, "Cleanup delete failed for captured file: ${result.error.code}")
            }
        } catch (t: Throwable) {
            // Includes a CancellationException thrown *by the delete impl*
            // inside NonCancellable: the original error/cancellation wins.
            logger.warn(TAG, "Cleanup delete threw: ${t.typeDisplayName()}")
        }
    }

    private companion object {
        const val TAG = "CapturePhotoUseCase"

        /** Bounds the fallback prefs read (see class doc). */
        const val PREFS_READ_TIMEOUT_MS = 10_000L
    }
}
