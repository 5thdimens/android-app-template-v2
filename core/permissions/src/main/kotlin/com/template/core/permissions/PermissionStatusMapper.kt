package com.template.core.permissions

import com.template.domain.permission.model.PermissionState

/**
 * Pure mapping from raw platform signals to domain [PermissionState].
 * Kept Android-free so the rationale matrix is unit-testable on the JVM.
 *
 * Android reports `shouldShowRationale == false` both before the first ask
 * and after a permanent denial; [hasRequestedBefore] (persisted by the port
 * implementation) disambiguates the two.
 */
object PermissionStatusMapper {

    fun map(
        granted: Boolean,
        shouldShowRationale: Boolean,
        hasRequestedBefore: Boolean,
    ): PermissionState = when {
        granted -> PermissionState.Granted
        !hasRequestedBefore && !shouldShowRationale -> PermissionState.NotDetermined
        else -> PermissionState.Denied(canAskAgain = shouldShowRationale)
    }
}
