package com.template.core.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.CancellationSignal
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.foundation.error.AppError
import com.template.core.foundation.log.Logger
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.foundation.time.Clock
import com.template.domain.location.model.LocationFix
import com.template.domain.location.model.LocationPriority
import com.template.domain.location.model.LocationRequest
import com.template.domain.location.port.LocationPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

/**
 * [LocationPort] backed by the platform [LocationManager] (no Play
 * Services dependency — works on every device, matches the template's
 * platform-first ports).
 *
 * Foreground lifecycle is the collector's: [updates] registers OS updates
 * on collection and removes them in `awaitClose`; cancelling a one-shot
 * [current] removes its listener (API 26–29 path) or cancels the platform
 * request (API 30+ `CancellationSignal`).
 *
 * One-shot fetches *race* the candidate providers: the first acceptable
 * fix wins and the losers are cancelled, so a GPS provider that cannot see
 * satellites indoors never eats the whole timeout budget before the
 * network provider is tried. With only approximate (COARSE) permission
 * the GPS provider is not a candidate at all.
 *
 * Platform fixes are sanitized at this boundary (`toDomainFixOrNull`):
 * a malformed fix (NaN/out-of-range coordinates, emulator or mock junk)
 * is skipped/failed typed, never constructed into a [LocationFix] whose
 * init would throw inside a main-looper callback.
 *
 * Failures never escape as exceptions — permission/provider/timeout are
 * typed [AppResult.Failure]s (see the port contract). Coordinates are never
 * logged here (PII-free error rule).
 */
class AndroidLocationPort(
    context: Context,
    private val dispatchers: DispatcherProvider = DispatcherProvider.Default,
    private val clock: Clock = Clock.SYSTEM,
    private val logger: Logger? = null,
) : LocationPort {

    private val appContext = context.applicationContext
    private val locationManager: LocationManager? =
        appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { command -> mainHandler.post(command) }

    override suspend fun isEnabled(): Boolean = providerEnabled()

    // Permission is verified in preflight() before any platform call — the
    // lint check cannot see the runtime guard, hence the targeted suppress.
    @SuppressLint("MissingPermission")
    override suspend fun current(request: LocationRequest): AppResult<LocationFix> {
        val manager = locationManager ?: return Result.Failure(systemErrorUnavailable())
        preflight(manager)?.let { return it }
        val fix = withTimeoutOrNull(request.timeoutMs) {
            fetchFirstFix(manager, request)
        }
        return if (fix != null) {
            Result.Success(fix)
        } else {
            Result.Failure(
                AppError.Network(
                    code = "ERR_LOCATION_TIMEOUT",
                    message = "Location fix timed out",
                    isRetryable = true,
                ),
            )
        }
    }

    @SuppressLint("MissingPermission")
    override fun updates(request: LocationRequest): Flow<AppResult<LocationFix>> = callbackFlow {
        val manager = locationManager
        if (manager == null) {
            trySend(Result.Failure(systemErrorUnavailable()))
            close()
            return@callbackFlow
        }
        preflight(manager)?.let { failure ->
            trySend(failure)
            close()
            return@callbackFlow
        }
        val candidates = providersFor(request.priority, manager)
        if (candidates.isEmpty()) {
            trySend(Result.Failure(providerOffError()))
            close()
            return@callbackFlow
        }

        // Stream bookkeeping shared between the builder thread (registration)
        // and the main looper (listener callbacks).
        val nextCandidate = AtomicInteger(0)
        val currentProvider = AtomicReference<String?>(null)
        val lastSentAt = AtomicLong(0L)
        val liveReceived = AtomicBoolean(false)

        // Assigned below, before any registration attempt runs (the local
        // helpers and the listener reference each other).
        lateinit var listener: LocationListener

        fun tryRegister(provider: String): RegisterOutcome = try {
            manager.requestLocationUpdates(
                provider,
                request.intervalMs,
                request.minDistanceMeters,
                listener,
                Looper.getMainLooper(),
            )
            currentProvider.set(provider)
            RegisterOutcome.OK
        } catch (t: SecurityException) {
            // Permission revoked between preflight and registration (or a
            // coarse-only grant reaching for GPS — filtered out up front,
            // so this is a genuine revocation race).
            RegisterOutcome.PERMISSION_DENIED
        } catch (t: IllegalArgumentException) {
            // Provider vanished between the check and registration.
            RegisterOutcome.VANISHED
        } catch (t: Exception) {
            logger?.warn(TAG, "Location update registration failed (${t.javaClass.simpleName})")
            RegisterOutcome.VANISHED
        }

        fun advanceToNextProvider(): RegisterOutcome {
            while (true) {
                val index = nextCandidate.getAndIncrement()
                val provider = candidates.getOrNull(index) ?: return RegisterOutcome.EXHAUSTED
                if (!isProviderEnabledNow(manager, provider)) continue
                val outcome = tryRegister(provider)
                if (outcome != RegisterOutcome.VANISHED) return outcome
                // Vanished between check and registration: keep walking.
            }
        }

        listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val fix = location.toDomainFixOrNull()
                if (fix == null) {
                    logger?.warn(TAG, "Skipped malformed location update")
                    return
                }
                // Drop out-of-order deliveries (multi-provider races inside
                // the platform can surface an older fix after a newer one).
                if (lastSentAt.get() > 0L && fix.capturedAtMillis < lastSentAt.get()) return
                liveReceived.set(true)
                lastSentAt.set(fix.capturedAtMillis)
                trySend(Result.Success(fix))
            }

            override fun onProviderDisabled(provider: String) {
                if (provider != currentProvider.get()) return
                currentProvider.set(null)
                try {
                    manager.removeUpdates(this)
                } catch (t: Exception) {
                    // Best-effort; registration below replaces it.
                }
                when (advanceToNextProvider()) {
                    RegisterOutcome.OK -> Unit
                    RegisterOutcome.PERMISSION_DENIED -> {
                        trySend(Result.Failure(permissionDeniedError(null)))
                        close()
                    }
                    RegisterOutcome.VANISHED, RegisterOutcome.EXHAUSTED -> {
                        // Stay open: onProviderEnabled re-registers if a
                        // provider comes back, so collectors see recovery.
                        trySend(Result.Failure(providerOffError()))
                    }
                }
            }

            override fun onProviderEnabled(provider: String) {
                if (currentProvider.get() != null) return
                if (provider !in candidates) return
                if (advanceToNextProvider() == RegisterOutcome.PERMISSION_DENIED) {
                    trySend(Result.Failure(permissionDeniedError(null)))
                    close()
                }
            }

            @Deprecated("Deprecated in API 29")
            override fun onStatusChanged(
                provider: String?,
                status: Int,
                extras: android.os.Bundle?,
            ) = Unit
        }

        // Capture the seed BEFORE registering (but only send it after a
        // successful registration, and only if no live fix beat it) so a
        // live fix delivered instantly can never be followed by an older
        // cached one.
        val seed = lastKnownFix()
        when (advanceToNextProvider()) {
            RegisterOutcome.OK -> Unit
            RegisterOutcome.PERMISSION_DENIED -> {
                trySend(Result.Failure(permissionDeniedError(null)))
                close()
                return@callbackFlow
            }
            RegisterOutcome.VANISHED, RegisterOutcome.EXHAUSTED -> {
                trySend(Result.Failure(providerOffError()))
                close()
                return@callbackFlow
            }
        }
        // Seed with the freshest cached fix so collectors render instantly
        // while the first live fix is in flight (best-effort, age-gated:
        // an ancient cached position must not pose as a live fix).
        if (!liveReceived.get() && seed != null) {
            val ageMs = (clock.now().toEpochMilli() - seed.capturedAtMillis).coerceAtLeast(0L)
            if (ageMs <= SEED_MAX_AGE_MS && seed.capturedAtMillis >= lastSentAt.get()) {
                lastSentAt.set(seed.capturedAtMillis)
                trySend(Result.Success(seed))
            }
        }
        awaitClose {
            try {
                manager.removeUpdates(listener)
            } catch (t: Exception) {
                // Already removed / provider gone — nothing left to release.
            }
        }
    }

    override suspend fun lastKnown(): AppResult<LocationFix> {
        val fix = lastKnownFix()
        return if (fix != null) {
            Result.Success(fix)
        } else {
            Result.Failure(
                AppError.Business(
                    code = "ERR_LOCATION_NO_CACHED_FIX",
                    message = "No cached location fix available",
                    userFacingKey = "location_error_no_fix",
                    recoverable = true,
                ),
            )
        }
    }

    override fun openLocationSettings() {
        val intents = listOf(
            Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in intents) {
            try {
                appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (t: Exception) {
                // Try the next fallback; no inline activity may exist.
            }
        }
    }

    // -- internals ---------------------------------------------------------

    private suspend fun fetchFirstFix(
        manager: LocationManager,
        request: LocationRequest,
    ): LocationFix? {
        // Newest cached fix across candidate providers wins if it is
        // already fresh — instant answer without waking hardware. Skipped
        // for HIGH_ACCURACY: a fresh *network* fix must not satisfy a
        // request that explicitly asked for GPS-tier accuracy. Future-dated
        // fixes (bad provider clocks) are never "fresh".
        if (request.priority != LocationPriority.HIGH_ACCURACY) {
            lastKnownFix()?.let { cached ->
                val ageMs = clock.now().toEpochMilli() - cached.capturedAtMillis
                if (ageMs in 0..FRESH_CACHE_MS) {
                    return cached
                }
            }
        }
        val providers = providersFor(request.priority, manager)
        if (providers.isEmpty()) return null
        // Race the providers: first valid fix wins, losers are cancelled
        // with the scope (legacy listeners removed, API 30+ signals
        // cancelled). The outer withTimeoutOrNull in current() bounds the
        // whole race.
        return coroutineScope {
            val deferreds = providers.map { provider -> async { fetchFromProvider(manager, provider) } }
            val pending = deferreds.toMutableList()
            var found: LocationFix? = null
            while (pending.isNotEmpty() && found == null) {
                val (index, fix) = select<Pair<Int, LocationFix?>> {
                    pending.forEachIndexed { i, deferred ->
                        deferred.onAwait { i to it }
                    }
                }
                pending.removeAt(index)
                found = fix
            }
            found
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun fetchFromProvider(
        manager: LocationManager,
        provider: String,
    ): LocationFix? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            suspendCancellableCoroutine<LocationFix?> { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                try {
                    manager.getCurrentLocation(provider, signal, mainExecutor) { location ->
                        if (cont.isActive) cont.resume(location?.toDomainFixOrNull())
                    }
                } catch (t: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        } else {
            fetchLegacy(manager, provider)
        }
    } catch (t: CancellationException) {
        throw t
    } catch (t: Exception) {
        null
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private suspend fun fetchLegacy(
        manager: LocationManager,
        provider: String,
    ): LocationFix? = suspendCancellableCoroutine<LocationFix?> { cont ->
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val fix = location.toDomainFixOrNull()
                if (fix == null) {
                    // Malformed fix: keep waiting for a valid one (the
                    // outer timeout bounds the wait).
                    logger?.warn(TAG, "Skipped malformed location fix")
                    return
                }
                try {
                    manager.removeUpdates(this)
                } catch (t: Exception) {
                    // Best-effort cleanup; the fix still counts.
                }
                if (cont.isActive) cont.resume(fix)
            }

            override fun onProviderDisabled(provider: String) {
                // This provider is gone: complete null so the race in
                // fetchFirstFix can be won by another provider instead of
                // hanging until the whole request times out.
                if (cont.isActive) cont.resume(null)
            }

            override fun onProviderEnabled(provider: String) = Unit

            @Deprecated("Deprecated in API 29")
            override fun onStatusChanged(
                provider: String?,
                status: Int,
                extras: android.os.Bundle?,
            ) = Unit
        }
        cont.invokeOnCancellation {
            try {
                manager.removeUpdates(listener)
            } catch (t: Exception) {
                // Already removed — cancellation cleanup is best-effort.
            }
        }
        try {
            manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
        } catch (t: Exception) {
            if (cont.isActive) cont.resume(null)
        }
    }

    /** Null when permission is missing or every provider is off. */
    private fun preflight(manager: LocationManager): Result.Failure? = when {
        !hasAnyLocationPermission() -> Result.Failure(permissionDeniedError(null))
        !providerEnabled(manager) -> Result.Failure(providerOffError())
        else -> null
    }

    private fun hasFinePermission(): Boolean = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun hasAnyLocationPermission(): Boolean =
        hasFinePermission() || hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            permission,
        ) == PackageManager.PERMISSION_GRANTED

    private fun providerEnabled(manager: LocationManager? = locationManager): Boolean {
        val mgr = manager ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                mgr.isLocationEnabled
            } else {
                @Suppress("DEPRECATION")
                mgr.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    @Suppress("DEPRECATION")
                    mgr.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }
        } catch (t: Exception) {
            false
        }
    }

    private fun isProviderEnabledNow(manager: LocationManager, provider: String): Boolean = try {
        @Suppress("DEPRECATION")
        manager.isProviderEnabled(provider)
    } catch (t: Exception) {
        false
    }

    /**
     * Candidate providers for [priority], best first, enabled ones only.
     * Without FINE permission the GPS provider is not eligible (an
     * approximate grant must degrade to network/passive, never fail
     * naming GPS); the ordered eligible list is the final fallback so a
     * provider enabled between check and use still works.
     */
    private fun providersFor(priority: LocationPriority, manager: LocationManager): List<String> {
        val ordered = when (priority) {
            LocationPriority.HIGH_ACCURACY -> listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER,
            )

            LocationPriority.BALANCED -> listOf(
                LocationManager.NETWORK_PROVIDER,
                LocationManager.GPS_PROVIDER,
                LocationManager.PASSIVE_PROVIDER,
            )

            LocationPriority.PASSIVE -> listOf(
                LocationManager.PASSIVE_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.GPS_PROVIDER,
            )
        }
        val eligible = if (hasFinePermission()) ordered else ordered - LocationManager.GPS_PROVIDER
        val enabled = eligible.filter { provider -> isProviderEnabledNow(manager, provider) }
        return enabled.ifEmpty { eligible }
    }

    @SuppressLint("MissingPermission")
    private suspend fun lastKnownFix(): LocationFix? = withContext(dispatchers.io) {
        val manager = locationManager ?: return@withContext null
        if (!hasAnyLocationPermission()) return@withContext null
        val candidates = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )
        var newest: Location? = null
        for (provider in candidates) {
            try {
                @Suppress("DEPRECATION")
                val fix = manager.getLastKnownLocation(provider) ?: continue
                if (newest == null || fix.time > newest.time) newest = fix
            } catch (t: Exception) {
                // SecurityException races / missing provider: skip silently.
            }
        }
        newest?.toDomainFixOrNull()
    }

    private fun permissionDeniedError(cause: Throwable?): AppError = AppError.Business(
        code = "ERR_LOCATION_PERMISSION_DENIED",
        message = "Location permission not granted",
        userFacingKey = "location_error_permission_denied",
        recoverable = true,
        cause = cause,
    )

    private fun providerOffError(): AppError = AppError.Business(
        code = "ERR_LOCATION_PROVIDER_OFF",
        message = "Location services are turned off",
        userFacingKey = "location_error_provider_off",
        recoverable = true,
    )

    private fun systemErrorUnavailable(): AppError = AppError.System(
        code = "ERR_LOCATION_UNAVAILABLE",
        message = "Location manager unavailable",
        subsystem = AppError.Subsystem.LOCATION,
    )

    private enum class RegisterOutcome { OK, PERMISSION_DENIED, VANISHED, EXHAUSTED }

    private companion object {
        const val TAG = "Location"

        /** Cached fixes younger than this satisfy a one-shot immediately. */
        const val FRESH_CACHE_MS = 30_000L

        /** Cached fixes older than this are not seeded into [updates]. */
        const val SEED_MAX_AGE_MS = 5 * 60_000L
    }
}

/**
 * Platform fix → domain model, or null when the fix is malformed.
 * Coordinates must be finite and in range; each optional field is kept
 * only when present (`has*()`) and finite/in-range, else null. Returning
 * null (instead of constructing a [LocationFix] whose init throws)
 * keeps a junk emulator/mock fix from crashing main-looper callbacks.
 */
internal fun Location.toDomainFixOrNull(): LocationFix? {
    if (!latitude.isFinite() || latitude !in -90.0..90.0) return null
    if (!longitude.isFinite() || longitude !in -180.0..180.0) return null
    return LocationFix(
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = if (hasAccuracy() && accuracy.isFinite() && accuracy >= 0f) accuracy else null,
        altitudeMeters = altitude.takeIf { hasAltitude() && it.isFinite() },
        bearingDegrees = bearing.takeIf { hasBearing() && it.isFinite() },
        speedMps = if (hasSpeed() && speed.isFinite() && speed >= 0f) speed else null,
        capturedAtMillis = time.coerceAtLeast(0L),
        provider = provider,
    )
}
