package com.template.core.permissions

import com.template.domain.permission.model.PermissionState

/**
 * Pure mapping from raw platform signals to domain [PermissionState].
 * Kept Android-free so the rationale matrix is unit-testable on the JVM.
 *
 * Android reports `shouldShowRationale == false` both before the first ask
 * and after a permanent denial; [hasRequestedBefore] (persisted by the port
 * implementation) disambiguates the two.
 *
 * [shouldShowRationale] is nullable: `null` means "never observed with a
 * resumed Activity" (e.g. this process constructed the port after the
 * Activity had already resumed — lifecycle callbacks do not replay, so no
 * Activity is known yet). Unknown must NOT be conflated with `false`:
 * with a prior ask recorded, unknown maps to askable (`canAskAgain=true`),
 * which self-corrects to the authoritative verdict after the next
 * dialog/resume cycle updates it; mapping unknown to permanent would
 * strand a merely-once-denied user on the Settings screen until some
 * unrelated pause/resume happened to fire.
 */
object PermissionStatusMapper {

    fun map(
        granted: Boolean,
        shouldShowRationale: Boolean?,
        hasRequestedBefore: Boolean,
    ): PermissionState = when {
        granted -> PermissionState.Granted
        !hasRequestedBefore && shouldShowRationale != true -> PermissionState.NotDetermined
        else -> PermissionState.Denied(canAskAgain = shouldShowRationale ?: true)
    }
}
