package com.template.domain.permission.usecase

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.foundation.result.runCatchingAppErrorAsync
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.port.PermissionPort
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen

/**
 * Single entry point for camera-permission state.
 *
 * This use case only *reads* status — requesting the permission (system
 * dialog) is a UI concern driven by an Activity Result launcher, so rationale
 * copy and denial UX stay in the feature/`ui-kit` layer. The UI asks through
 * its launcher, then re-checks through here (status also refreshes on resume
 * via [observe]).
 */
class EnsureCameraPermissionUseCase(
    private val permissionPort: PermissionPort,
) {
    suspend operator fun invoke(
        permission: AppPermission = AppPermission.CAMERA,
    ): AppResult<PermissionState> = runCatchingAppErrorAsync(
        errorFactory = { t ->
            AppError.System(
                code = "ERR_PERMISSION_CHECK_FAILED",
                message = t.message ?: "Permission check failed",
                subsystem = AppError.Subsystem.PERMISSIONS,
                cause = t,
            )
        },
    ) { permissionPort.check(permission) }

    /** Bookkeeping for the UI's permission launcher result; refreshes observed state. */
    suspend fun recordRequestOutcome(
        permission: AppPermission = AppPermission.CAMERA,
        granted: Boolean,
    ): AppResult<PermissionState> = runCatchingAppErrorAsync(
        errorFactory = { t ->
            AppError.System(
                code = "ERR_PERMISSION_RECORD_FAILED",
                message = t.message ?: "Recording permission outcome failed",
                subsystem = AppError.Subsystem.PERMISSIONS,
                cause = t,
            )
        },
    ) {
        permissionPort.recordRequestOutcome(permission, granted)
        permissionPort.check(permission)
    }

    fun observe(
        permission: AppPermission = AppPermission.CAMERA,
    ): Flow<AppResult<PermissionState>> =
        permissionPort.observe(permission)
            .map { state -> Result.Success<PermissionState>(state) as AppResult<PermissionState> }
            // A transient source failure must not permanently terminate the
            // collector: retry a few times before surfacing Failure.
            .retryWhen { cause, attempt ->
                if (cause is kotlinx.coroutines.CancellationException) throw cause
                if (attempt >= MAX_OBSERVE_RETRIES) {
                    false
                } else {
                    delay(OBSERVE_RETRY_BASE_DELAY_MS * (1L shl attempt.toInt()))
                    true
                }
            }
            .catch { t ->
                // A failing status source must surface as a Failure the UI can
                // handle, not as an uncaught exception in a collector coroutine.
                if (t is kotlinx.coroutines.CancellationException) throw t
                emit(
                    Result.Failure(
                        AppError.System(
                            code = "ERR_PERMISSION_OBSERVE_FAILED",
                            message = t.message ?: "Permission observation failed",
                            subsystem = AppError.Subsystem.PERMISSIONS,
                            cause = t,
                        ),
                    ),
                )
            }

    private companion object {
        const val MAX_OBSERVE_RETRIES = 3L
        const val OBSERVE_RETRY_BASE_DELAY_MS = 100L
    }
}
