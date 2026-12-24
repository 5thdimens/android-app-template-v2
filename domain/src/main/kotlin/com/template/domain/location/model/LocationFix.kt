package com.template.domain.location.model

/**
 * How hard a location request should try (domain vocabulary — no Android
 * types). Mapped once to platform providers inside `:core:location`.
 */
enum class LocationPriority {
    /** GPS provider (best accuracy, most battery); falls back to network. */
    HIGH_ACCURACY,

    /** Network provider (city-block accuracy, cheap); GPS only if network is unavailable. */
    BALANCED,

    /** Whatever the platform already has; near-zero extra battery drain. */
    PASSIVE,
}

/**
 * Parameters of a location request: one-shot fix or update stream.
 *
 * [timeoutMs] bounds one-shot fetches (`current(...)`) only; the update
 * stream is unbounded until its collector cancels. Defaults are fieldwork
 * sane: [BALANCED] every 5 s, one-shot timeout 15 s.
 */
data class LocationRequest(
    val priority: LocationPriority = LocationPriority.BALANCED,
    val intervalMs: Long = 5_000L,
    val minDistanceMeters: Float = 0f,
    val timeoutMs: Long = 15_000L,
) {
    init {
        require(intervalMs > 0) { "LocationRequest intervalMs must be positive" }
        require(minDistanceMeters.isFinite() && minDistanceMeters >= 0f) {
            "LocationRequest minDistanceMeters must be finite and non-negative"
        }
        require(timeoutMs > 0) { "LocationRequest timeoutMs must be positive" }
    }

    companion object {
        /** Field GPS grab: GPS provider, generous settle timeout. */
        val HIGH_ACCURACY = LocationRequest(
            priority = LocationPriority.HIGH_ACCURACY,
            intervalMs = 2_000L,
            timeoutMs = 30_000L,
        )

        /** Cheap periodic updates (map/forms): network provider every 5 s. */
        val BALANCED = LocationRequest()
    }
}

/**
 * One position fix (domain model — deliberately mirrors the ranges
 * `Survey` already enforces for `latitude`/`longitude`).
 *
 * Optional fields are null-poor providers legitimately omit (network fixes
 * often lack altitude/bearing/speed; `accuracyMeters` may be unknown on
 * very old/emulated fixes). [capturedAtMillis] is the provider's Unix epoch
 * timestamp (`Location.getTime()`), not reception time — GNSS fixes use
 * satellite UTC and other providers may use another clock, so it is for
 * display/reporting only and must never be compared across providers or
 * against wall clock for ordering/age (`:core:location` uses monotonic
 * `elapsedRealtimeNanos` internally for those). [provider] is an opaque
 * platform provider name (`gps`, `network`, …) for
 * diagnostics only — never branch business logic on it.
 *
 * Coordinates fed to this model must never be logged raw by callers
 * (PII-free `AppError.message` rule); format for UI as needed.
 */
data class LocationFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float? = null,
    val altitudeMeters: Double? = null,
    val bearingDegrees: Float? = null,
    val speedMps: Float? = null,
    val capturedAtMillis: Long,
    val provider: String? = null,
) {
    init {
        require(latitude in -90.0..90.0) { "LocationFix latitude out of range: $latitude" }
        require(longitude in -180.0..180.0) { "LocationFix longitude out of range: $longitude" }
        require(accuracyMeters == null || (accuracyMeters.isFinite() && accuracyMeters >= 0f)) {
            "LocationFix accuracyMeters must be finite and non-negative"
        }
        require(altitudeMeters == null || altitudeMeters.isFinite()) {
            "LocationFix altitudeMeters must be finite"
        }
        require(
            bearingDegrees == null ||
                (bearingDegrees.isFinite() && bearingDegrees in 0f..360f),
        ) {
            "LocationFix bearingDegrees must be finite and within 0..360"
        }
        require(speedMps == null || (speedMps.isFinite() && speedMps >= 0f)) {
            "LocationFix speedMps must be finite and non-negative"
        }
        require(capturedAtMillis >= 0) { "LocationFix capturedAtMillis must not precede the epoch" }
    }
}
