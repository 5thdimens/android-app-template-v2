package com.template.domain.permission.model

/**
 * Runtime permissions the app can ask for (domain vocabulary — no Android types).
 * [androidName] is the platform permission string resolved by infra implementations.
 */
enum class AppPermission(val androidName: String) {
    CAMERA("android.permission.CAMERA"),
}

/**
 * Snapshot of a runtime permission, as reported by the OS.
 *
 * [Denied.canAskAgain] is `false` once the user has permanently denied (or the
 * platform forbids re-asking) — the UI should then offer the system Settings
 * screen instead of re-requesting.
 */
sealed interface PermissionState {
    data object Granted : PermissionState

    data class Denied(val canAskAgain: Boolean) : PermissionState

    /** Never asked yet (or status not yet determined). */
    data object NotDetermined : PermissionState

    val isGranted: Boolean get() = this is Granted
}
