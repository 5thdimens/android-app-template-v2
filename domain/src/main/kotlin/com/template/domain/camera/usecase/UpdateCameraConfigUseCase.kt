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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Applies a new camera configuration to the live camera and persists it as
 * the user's preference for the next session.
 *
 * Persistence runs first: if saving fails the live camera is left untouched,
 * so UI state (driven by the persisted config) and the bound camera can never
 * silently disagree. If applying to the live camera then fails, the previous
 * persisted config is rolled back (and re-applied best-effort) so persisted
 * and live config are restored to agreement before the failure is reported.
 * [CancellationException] propagates (after the same rollback — a cancel
 * landing during apply must not leave persisted ≠ live); [Error]s likewise
 * roll back and then propagate, per the kernel contract; other port
 * throwables become typed failures. Invocations are serialized on a mutex:
 * the read-persist-apply sequence is not atomic across concurrent calls.
 */
class UpdateCameraConfigUseCase(
    private val cameraPort: CameraPort,
    private val cameraPreferences: CameraPreferencesPort,
    private val logger: Logger = NoOpLogger,
) {
    private val invokeMutex = Mutex()

    suspend operator fun invoke(config: CameraConfig): AppResult<Unit> =
        invokeMutex.withLock { invokeLocked(config) }

    private suspend fun invokeLocked(config: CameraConfig): AppResult<Unit> {
        val previous = try {
            // Time-bounded: a wedged prefs flow must fail typed instead of
            // suspending forever (every later invocation queues behind
            // invokeMutex, and the feature's config worker behind it).
            withTimeoutOrNull(PREFS_READ_TIMEOUT_MS) {
                cameraPreferences.config.first()
            } ?: return Result.Failure(
                prefsError(IllegalStateException("Camera prefs read timed out")),
            )
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            return Result.Failure(prefsError(t))
        }

        val persisted = try {
            cameraPreferences.updateConfig(config)
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            return Result.Failure(prefsError(t))
        }
        if (persisted is Result.Failure) return persisted

        val applied = try {
            cameraPort.updateConfig(config)
        } catch (t: CancellationException) {
            // Persist already happened: roll back before propagating so the
            // persisted config never diverges from the live camera.
            rollbackTo(previous)
            throw t
        } catch (t: Error) {
            rollbackTo(previous)
            throw t
        } catch (t: Exception) {
            Result.Failure(
                AppError.System(
                    code = "ERR_CAMERA_CONFIG_APPLY_FAILED",
                    message = "Camera configuration could not be applied",
                    subsystem = AppError.Subsystem.CAMERA,
                    cause = t,
                ),
            )
        }
        if (applied is Result.Success) return applied

        rollbackTo(previous)
        return applied
    }

    /**
     * Best-effort restore of [previous]: persist first (the source of truth
     * the UI observes), then re-apply to the live camera. Runs under
     * [NonCancellable] and never throws — rollback failures are logged,
     * because the original apply failure is what the caller must see.
     */
    private suspend fun rollbackTo(previous: CameraConfig) {
        try {
            withContext(NonCancellable) {
                val restored = cameraPreferences.updateConfig(previous)
                if (restored is Result.Failure) {
                    logger.warn(TAG, "Config rollback persist failed: ${restored.error.code}")
                }
                val reapplied = cameraPort.updateConfig(previous)
                if (reapplied is Result.Failure) {
                    logger.warn(TAG, "Config rollback apply failed: ${reapplied.error.code}")
                }
            }
        } catch (t: Throwable) {
            logger.warn(TAG, "Config rollback threw: ${t.typeDisplayName()}")
        }
    }

    private fun prefsError(t: Throwable): AppError = AppError.System(
        code = "ERR_PREFS_CAMERA_UPDATE_FAILED",
        message = "Saving camera prefs failed",
        subsystem = AppError.Subsystem.PERSISTENCE,
        cause = t,
    )

    private companion object {
        const val TAG = "UpdateCameraConfigUseCase"

        /** Bounds the previous-config prefs read (see invokeLocked). */
        const val PREFS_READ_TIMEOUT_MS = 10_000L
    }
}
