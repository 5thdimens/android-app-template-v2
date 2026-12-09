package com.template.domain.permission.port

import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import kotlinx.coroutines.flow.Flow

/**
 * Permission *status* port. Implementations (e.g. `:core:permissions`) read the
 * OS state; they never pop the system dialog themselves — requesting is driven
 * by the UI layer via an Activity Result launcher so rationale UX stays in
 * the feature and `ui-kit`.
 */
interface PermissionPort {
    suspend fun check(permission: AppPermission): PermissionState

    /** Emits whenever the effective status may have changed (e.g. returning from Settings). */
    fun observe(permission: AppPermission): Flow<PermissionState>

    /**
     * Records that the system permission dialog was shown and how it ended.
     * Lets implementations distinguish "never asked" from "permanently denied"
     * (Android reports `shouldShowRationale == false` for both). Called by the
     * UI layer after its Activity Result launcher returns.
     */
    suspend fun recordRequestOutcome(permission: AppPermission, granted: Boolean) {}

    /**
     * Releases process-lifetime registrations (e.g. Activity lifecycle
     * callbacks). No-op by default; the production singleton is never
     * closed, but test/preview instances must be able to unregister.
     */
    fun close() {}
}
