package com.template.domain.permission.usecase

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.port.PermissionPort
import kotlinx.coroutines.CancellationException

/**
 * Generic runtime-permission status check (mirrors the camera-specific
 * [EnsureCameraPermissionUseCase] but is not named after one feature).
 * Only reads status — the system dialog stays a UI launcher concern.
 */
class CheckPermissionUseCase(
    private val permissionPort: PermissionPort,
) {
    suspend operator fun invoke(permission: AppPermission): AppResult<PermissionState> = try {
        Result.Success(permissionPort.check(permission))
    } catch (t: CancellationException) {
        throw t
    } catch (t: Error) {
        throw t
    } catch (t: Exception) {
        Result.Failure(
            AppError.System(
                code = "ERR_PERMISSION_CHECK_FAILED",
                message = "Permission check failed",
                subsystem = AppError.Subsystem.PERMISSIONS,
                cause = t,
            ),
        )
    }
}

/**
 * Records the outcome of a system permission dialog and returns the
 * refreshed authoritative state. Bookkeeping survives process death via
 * the port's private preferences.
 */
class RecordPermissionOutcomeUseCase(
    private val permissionPort: PermissionPort,
) {
    suspend operator fun invoke(
        permission: AppPermission,
        granted: Boolean,
    ): AppResult<PermissionState> = try {
        permissionPort.recordRequestOutcome(permission, granted)
        Result.Success(permissionPort.check(permission))
    } catch (t: CancellationException) {
        throw t
    } catch (t: Error) {
        throw t
    } catch (t: Exception) {
        Result.Failure(
            AppError.System(
                code = "ERR_PERMISSION_RECORD_FAILED",
                message = "Recording permission outcome failed",
                subsystem = AppError.Subsystem.PERMISSIONS,
                cause = t,
            ),
        )
    }
}
