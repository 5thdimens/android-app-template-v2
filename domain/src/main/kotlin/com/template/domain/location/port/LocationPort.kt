package com.template.domain.location.port

import com.template.core.foundation.result.AppResult
import com.template.domain.location.model.LocationFix
import com.template.domain.location.model.LocationRequest
import kotlinx.coroutines.flow.Flow

/**
 * Foreground location port (`:core:location` implements it against the
 * platform `LocationManager`).
 *
 * Viewing/controlling GPS from an app is observation + lifecycle, not radio
 * control (Android forbids toggling location services programmatically):
 * callers *request* fixes/updates, *stop* by cancelling collection, and
 * *deep-link* to system Settings via [openLocationSettings].
 *
 * Runtime permission is **not** requested here — status flows through
 * `:domain`'s `PermissionPort` (`AppPermission.LOCATION_FINE` /
 * `LOCATION_COARSE`) and the system dialog is driven by feature UI
 * launchers, exactly like Camera. Every operation returns
 * [AppResult]: permission missing, provider off, and timeout are expected
 * failures (`AppError.System(LOCATION)` / business errors with
 * `userFacingKey`s the UI maps to copy + Settings actions), never thrown
 * platform exceptions.
 *
 * Foreground only in v1: no background-location permission, no foreground
 * service, nothing is persisted by this port — fixes exist only for the
 * collector that asked for them.
 */
interface LocationPort {

    /** True iff at least one location provider is enabled device-wide. */
    suspend fun isEnabled(): Boolean

    /**
     * One-shot fix bounded by [LocationRequest.timeoutMs]. Resolves to the
     * first acceptable fix from the providers [LocationRequest.priority]
     * selects; a timeout is a retryable failure, not a hang. When no
     * candidate provider reports enabled, fails fast with the typed
     * provider-off error rather than racing disabled providers into a
     * timeout.
     */
    suspend fun current(request: LocationRequest = LocationRequest.BALANCED): AppResult<LocationFix>

    /**
     * Update stream: collecting starts OS updates at the requested
     * interval/distance, cancelling the collection stops them immediately.
     * Pre-flight failures (no permission / provider off) emit one
     * [AppResult.Failure] and complete, so collectors never park forever.
     * The same terminal contract applies mid-stream: if every candidate
     * provider is lost, the stream emits one provider-off [AppResult.Failure]
     * and completes — no listener remains registered at that point, so
     * waiting for a provider to come back would park collectors forever.
     */
    fun updates(request: LocationRequest = LocationRequest.BALANCED): Flow<AppResult<LocationFix>>

    /** Most recent cached fix from any provider, or failure if none exists yet. */
    suspend fun lastKnown(): AppResult<LocationFix>

    /**
     * Opens the system location Settings screen. Best-effort: platform
     * failures (no resolvable activity) are swallowed silently.
     */
    fun openLocationSettings()
}
