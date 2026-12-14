package com.template.domain.permission.model

/**
 * Runtime permissions the app can ask for (domain vocabulary — no Android types).
 * [androidName] is the platform permission string resolved by infra implementations.
 */
enum class AppPermission(val androidName: String) {
    CAMERA("android.permission.CAMERA"),

    /**
     * Precise (GPS-capable) location — foreground only; see `:core:location`.
     * Status is satisfied by *either* a FINE or an approximate COARSE grant
     * (the location port accepts both; Android 12+ may grant COARSE-only),
     * so features should gate location UI on this entry (or check COARSE
     * exactly if they truly need precise fixes).
     */
    LOCATION_FINE("android.permission.ACCESS_FINE_LOCATION"),

    /** Approximate location — foreground only; see `:core:location`. */
    LOCATION_COARSE("android.permission.ACCESS_COARSE_LOCATION"),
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
