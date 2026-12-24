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
import android.os.HandlerThread
import android.os.SystemClock
import android.os.Looper
import android.os.CancellationSignal
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.foundation.error.AppError
import com.template.core.foundation.error.typeDisplayName
import com.template.core.foundation.log.Logger
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.location.model.LocationFix
import com.template.domain.location.model.LocationPriority
import com.template.domain.location.model.LocationRequest
import com.template.domain.location.port.LocationPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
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
 * Update-stream registration, callbacks and provider failover all run on a
 * per-collection background [HandlerThread], never the main looper: they
 * perform `removeUpdates`/`isProviderEnabled`/`requestLocationUpdates`
 * binder IPC, which must not jank the UI or contribute to an ANR. The
 * initial registration walk is posted onto the same thread as the listener
 * callbacks, so registration and provider events are totally ordered on one
 * thread (publishing the active provider on a separate binder thread used
 * to race the callback thread — losing disable events and double-registering
 * on enable events). Callbacks only `trySend`, so the thread's FIFO delivery
 * preserves event order and keeps the stream bookkeeping serialized; the
 * thread is retired on close.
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
 * init would throw inside a listener callback.
 *
 * Failures never escape as exceptions — permission/provider/timeout are
 * typed [AppResult.Failure]s (see the port contract). Coordinates are never
 * logged here (PII-free error rule).
 */
class AndroidLocationPort(
    context: Context,
    private val dispatchers: DispatcherProvider = DispatcherProvider.Default,
    private val logger: Logger? = null,
    /** Monotonic boot-clock ms for ordering and age math (never wall clock). */
    private val monotonicNowMs: () -> Long = { SystemClock.elapsedRealtime() },
) : LocationPort {

    private var preflightInterceptor: (suspend () -> Unit)? = null

    /** Internal test seam run on IO immediately before [current]'s platform preflight. */
    internal constructor(
        context: Context,
        dispatchers: DispatcherProvider,
        preflightInterceptor: suspend () -> Unit,
    ) : this(context, dispatchers) {
        this.preflightInterceptor = preflightInterceptor
    }

    private val appContext = context.applicationContext
    private val locationManager: LocationManager? =
        appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { command -> mainHandler.post(command) }

    override suspend fun isEnabled(): Boolean = withContext(dispatchers.io) { providerEnabled() }

    // Permission is verified in preflight() before any platform call — the
    // lint check cannot see the runtime guard, hence the targeted suppress.
    @SuppressLint("MissingPermission")
    override suspend fun current(request: LocationRequest): AppResult<LocationFix> {
        val manager = locationManager ?: return Result.Failure(systemErrorUnavailable())
        return try {
            coroutineScope {
                // The GPS head start is part of the same request budget: start
                // its timer before preflight so slow permission/provider checks
                // cannot leave the held fallback fix waiting past the deadline.
                val headStartMs = if (request.priority == LocationPriority.HIGH_ACCURACY) {
                    minOf(GPS_HEAD_START_MS, request.timeoutMs / 2)
                } else {
                    0L
                }
                val headStartSignal = if (headStartMs > 0L) {
                    async { delay(headStartMs) }
                } else {
                    null
                }
                try {
                    // Start the deadline before the IO handoff: dispatcher queueing and
                    // permission/provider preflight consume the same budget as the fetch.
                    // Binder-backed platform checks still run off the caller's thread.
                    val result = withTimeoutOrNull(request.timeoutMs) {
                        val preflightFailure = withContext(dispatchers.io) {
                            preflightInterceptor?.invoke()
                            preflight(manager)
                        }
                        preflightFailure ?: fetchFirstFix(manager, request, headStartSignal)
                    }
                    // Null means the deadline fired before preflight or the provider race
                    // settled; both otherwise return their typed result above. Parent
                    // cancellation always wins over timeout classification.
                    if (result != null) {
                        result
                    } else {
                        currentCoroutineContext().ensureActive()
                        Result.Failure(noFixError(request, manager))
                    }
                } finally {
                    headStartSignal?.cancel()
                }
            }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            Result.Failure(
                AppError.System(
                    code = "ERR_LOCATION_CURRENT_FAILED",
                    message = "Current location failed",
                    subsystem = AppError.Subsystem.LOCATION,
                    cause = t,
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
        withContext(dispatchers.io) { preflight(manager) }?.let { failure ->
            trySend(failure)
            close()
            return@callbackFlow
        }
        // Permission check is binder-backed too; keep it off the caller thread.
        val candidates = withContext(dispatchers.io) { eligibleProvidersFor(request.priority) }
        if (candidates.isEmpty()) {
            trySend(Result.Failure(providerOffError()))
            close()
            return@callbackFlow
        }

        // Callbacks and provider failover run on a per-collection background
        // thread, never the main looper: failover performs removeUpdates /
        // isProviderEnabled / requestLocationUpdates binder IPC, which must
        // not jank the UI or contribute to an ANR. Callbacks only trySend,
        // so the thread's FIFO delivery preserves event order and keeps the
        // stream bookkeeping serialized. The thread is retired by
        // releaseListenerAndThread (awaitClose / the finally below).
        val callbackThread = HandlerThread("LocationUpdates").apply { start() }
        val callbackHandler = Handler(callbackThread.looper)

        // Stream bookkeeping. Provider registration and failover are owned
        // by [controller] and confined to the single callback thread (see
        // [ProviderRegistrationController]); the emission gate is separate.
        val gate = LocationEmissionGate()

        // Assigned below, before any registration attempt runs (the
        // controller's platform lambdas and the listener reference each
        // other).
        lateinit var listener: LocationListener

        val controller = ProviderRegistrationController(
            candidates = candidates,
            isEnabled = { isProviderEnabledNow(manager, it) },
            register = { provider ->
                try {
                    manager.requestLocationUpdates(
                        provider,
                        request.intervalMs,
                        request.minDistanceMeters,
                        listener,
                        callbackThread.looper,
                    )
                    RegisterOutcome.OK
                } catch (t: SecurityException) {
                    // Permission revoked between preflight and registration
                    // (or a coarse-only grant reaching for GPS — filtered out
                    // up front, so this is a genuine revocation race).
                    RegisterOutcome.PERMISSION_DENIED
                } catch (t: IllegalArgumentException) {
                    // Provider vanished between the check and registration.
                    RegisterOutcome.VANISHED
                } catch (t: Exception) {
                    logger?.warn(TAG, "Location update registration failed (${t.typeDisplayName()})")
                    RegisterOutcome.VANISHED
                }
            },
            unregister = {
                try {
                    manager.removeUpdates(listener)
                } catch (t: Exception) {
                    // Best-effort; registration below replaces it.
                }
            },
        )

        val executeAction: (StreamAction?) -> Unit = { action ->
            when (action) {
                null, StreamAction.CONTINUE -> Unit
                StreamAction.EMIT_PERMISSION_DENIED_AND_CLOSE -> {
                    trySend(Result.Failure(permissionDeniedError(null)))
                    close()
                }
                StreamAction.EMIT_PROVIDER_OFF_AND_CLOSE -> {
                    trySend(Result.Failure(providerOffError()))
                    close()
                }
            }
        }

        listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val nowElapsed = monotonicNowMs()
                val pf = location.toPlatformFixOrNull(nowElapsed)
                if (pf == null) {
                    logger?.warn(TAG, "Skipped malformed location update")
                    return
                }
                if (!isPlausibleFixTime(pf.elapsedMs, nowElapsed)) {
                    logger?.warn(TAG, "Skipped future-dated location update")
                    return
                }
                // The gate atomically drops out-of-order deliveries (multi-
                // provider races inside the platform can surface an older fix
                // after a newer one) using MONOTONIC elapsed-realtime stamps,
                // never satellite-UTC Location.getTime() or mutable wall clock.
                gate.tryAcceptLive(pf.fix, pf.elapsedMs, nowElapsed) { accepted -> trySend(Result.Success(accepted)) }
            }

            override fun onProviderDisabled(provider: String) {
                // Delegated to the controller so the failover bookkeeping is
                // serialized with registration on the callback thread. The
                // failover unregisters the current listener first, so when no
                // new registration succeeds NO listener remains and
                // onProviderEnabled can never arrive: full exhaustion is
                // terminal (emit provider-off + complete), matching the
                // initial-exhaustion contract.
                executeAction(controller.onProviderDisabled(provider))
            }

            override fun onProviderEnabled(provider: String) {
                // This callback arrived ON a still-registered listener, so
                // exhaustion stays open here (a later onProviderEnabled
                // recovers), unlike the onProviderDisabled failover above.
                executeAction(controller.onProviderEnabled(provider))
            }

            @Deprecated("Deprecated in API 29")
            override fun onStatusChanged(
                provider: String?,
                status: Int,
                extras: android.os.Bundle?,
            ) = Unit
        }

        // Idempotent teardown: unregister the listener and retire the
        // callback thread. removeUpdates is binder IPC, so it is posted to
        // the callback thread — the collector cancelling may be on main.
        // Callbacks queued ahead of the cleanup drain first (FIFO); a
        // trySend after close is a no-op, so late callbacks are harmless.
        val cleanupStarted = AtomicBoolean(false)
        fun releaseListenerAndThread() {
            if (!cleanupStarted.compareAndSet(false, true)) return
            callbackHandler.post {
                try {
                    manager.removeUpdates(listener)
                } catch (t: Exception) {
                    // Already removed / provider gone — nothing left to release.
                }
                callbackThread.quitSafely()
            }
        }

        try {
            // Capture the seed BEFORE registering (but only send it after a
            // successful registration, and only if no live fix beat it) so a
            // live fix delivered instantly can never be followed by an older
            // cached one.
            val seed = lastKnownFix()
            // Serialize the initial registration walk onto the callback
            // thread: registration and provider callbacks are then totally
            // ordered on one thread. Publishing currentProvider on a binder
            // thread after requestLocationUpdates used to race the callback
            // thread — a disable delivered mid-call was lost (the provider was
            // not yet published) and an enable double-registered. The walk's
            // binder IPC still runs off the caller/main thread. If the
            // collector is cancelled mid-walk the continuation is inactive and
            // the finally below still releases listener + thread.
            val initialAction = suspendCancellableCoroutine<StreamAction> { cont ->
                callbackHandler.post {
                    val action = controller.initialWalk()
                    if (cont.isActive) cont.resume(action)
                }
            }
            when (initialAction) {
                StreamAction.CONTINUE -> Unit
                StreamAction.EMIT_PERMISSION_DENIED_AND_CLOSE -> {
                    trySend(Result.Failure(permissionDeniedError(null)))
                    close()
                    return@callbackFlow
                }
                StreamAction.EMIT_PROVIDER_OFF_AND_CLOSE -> {
                    trySend(Result.Failure(providerOffError()))
                    close()
                    return@callbackFlow
                }
            }
            // Seed with the freshest cached fix so collectors render instantly
            // while the first live fix is in flight (best-effort, age-gated:
            // an ancient cached position must not pose as a live fix). The
            // gate makes the check/mark/send atomic against live fixes.
            if (seed != null) {
                gate.tryAcceptSeed(seed.fix, seed.elapsedMs, monotonicNowMs(), SEED_MAX_AGE_MS) { accepted ->
                    trySend(Result.Success(accepted))
                }
            }
            awaitClose { releaseListenerAndThread() }
        } finally {
            // Covers cancellation landing before awaitClose is reached (the
            // awaitClose cleanup never runs in that case) and the
            // initial-failure returns above; a no-op when awaitClose already
            // ran the cleanup (idempotent guard).
            releaseListenerAndThread()
        }
    }
        // Unlimited downstream buffer (see AndroidNetworkPort): the
        // forwarder drains callbackFlow's 64-slot internal channel while
        // the collector is stalled, so a burst of rapid fixes can no
        // longer trySend-drop the final update past the emission gate.
        .buffer(Channel.UNLIMITED)

    override suspend fun lastKnown(): AppResult<LocationFix> {
        val fix = lastKnownFix()
        return if (fix != null) {
            Result.Success(fix.fix)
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
        headStartSignal: Deferred<Unit>?,
    ): AppResult<LocationFix> {
        // Newest cached fix across candidate providers wins if it is
        // already fresh — instant answer without waking hardware. Skipped
        // for HIGH_ACCURACY: a fresh *network* fix must not satisfy a
        // request that explicitly asked for GPS-tier accuracy. Future-dated
        // fixes (bad provider clocks) are never "fresh".
        if (request.priority != LocationPriority.HIGH_ACCURACY) {
            lastKnownFix()?.let { cached ->
                val ageMs = monotonicNowMs() - cached.elapsedMs
                if (ageMs in 0..FRESH_CACHE_MS) {
                    return Result.Success(cached.fix)
                }
            }
        }
        // Binder-backed provider checks stay off the caller's thread.
        val providers = withContext(dispatchers.io) { providersFor(request.priority, manager) }
        // Fail fast with the typed provider-off error when no candidate
        // provider is enabled: racing knowingly-disabled providers could
        // only end in a timeout, and the port contract reports provider-off.
        if (providers.isEmpty()) return Result.Failure(providerOffError())
        // Race the providers: first valid fix wins (HIGH_ACCURACY first gives
        // GPS a head start and holds a rougher fix meanwhile), losers are cancelled
        // (legacy listeners removed, API 30+ signals cancelled) so a silent
        // provider cannot keep the coroutineScope suspended until the outer
        // timeout. The outer withTimeoutOrNull in current() bounds the whole
        // race.
        val preferred = LocationManager.GPS_PROVIDER
            .takeIf { request.priority == LocationPriority.HIGH_ACCURACY }
        val fix = raceFirstFix(
            providers = providers,
            preferred = preferred,
            headStartSignal = headStartSignal,
        ) { provider -> fetchFromProvider(manager, provider) }
        return if (fix != null) {
            Result.Success(fix.fix)
        } else {
            Result.Failure(noFixError(request, manager))
        }
    }

    /**
     * Classifies a null one-shot result after permission and provider state
     * have already been checked once: permission revoked mid-fetch reports
     * permission-denied; master switch or all candidate providers toggled off
     * mid-fetch reports provider-off (never a misleading instant "timeout");
     * otherwise timeout. Binder/permission reads run on IO.
     */
    private suspend fun noFixError(request: LocationRequest, manager: LocationManager): AppError {
        val (permissionGranted, providersEnabled) = withContext(dispatchers.io) {
            val permissionOk = hasAnyLocationPermission()
            val providersOk = permissionOk &&
                providerEnabled(manager) &&
                providersFor(request.priority, manager).isNotEmpty()
            permissionOk to providersOk
        }
        return when {
            !permissionGranted -> permissionDeniedError(null)
            !providersEnabled -> providerOffError()
            else -> timeoutError()
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun fetchFromProvider(
        manager: LocationManager,
        provider: String,
    ): PlatformFix? = try {
        // The request itself is a binder call; keep it off the main thread
        // while the platform still delivers its callback on mainExecutor.
        withContext(dispatchers.io) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                suspendCancellableCoroutine<PlatformFix?> { cont ->
                    val signal = CancellationSignal()
                    cont.invokeOnCancellation { signal.cancel() }
                    try {
                        manager.getCurrentLocation(provider, signal, mainExecutor) { location ->
                            val nowElapsed = monotonicNowMs()
                            val pf = location?.toPlatformFixOrNull(nowElapsed)
                            if (location != null && pf == null) {
                                logger?.warn(TAG, "Skipped malformed location fix")
                                if (cont.isActive) cont.resume(null)
                            } else if (pf != null && !isPlausibleFixTime(pf.elapsedMs, nowElapsed)) {
                                // Future-dated monotonic stamp (mock/junk): fail
                                // this provider so the race can be won by
                                // another — a single-shot API cannot
                                // re-deliver a better fix.
                                logger?.warn(TAG, "Skipped future-dated location fix")
                                if (cont.isActive) cont.resume(null)
                            } else if (cont.isActive) {
                                cont.resume(pf)
                            }
                        }
                    } catch (t: Exception) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            } else {
                fetchLegacy(manager, provider)
            }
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
    ): PlatformFix? = suspendCancellableCoroutine<PlatformFix?> { cont ->
        // Callbacks arrive on the main looper (requestSingleUpdate below),
        // but removeUpdates is binder IPC and must not run on main.
        // Completion — unregister, THEN resume (the completeLegacyOneShot
        // contract, so a stale fix cannot land in an already-completed
        // race) — is therefore dispatched to an IO executor exactly once
        // across the fix / provider-disabled / cancellation races (see
        // [LegacyOneShotCompletion]); losing callbacks become no-ops.
        val requestedProvider = provider
        lateinit var listener: LocationListener
        val completion = LegacyOneShotCompletion(
            executor = dispatchers.io.asExecutor(),
            unregister = { manager.removeUpdates(listener) },
            isActive = { cont.isActive },
        )

        listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val nowElapsed = monotonicNowMs()
                val pf = location.toPlatformFixOrNull(nowElapsed)
                if (pf == null) {
                    // Malformed fix: keep waiting for a valid one (the
                    // outer timeout bounds the wait).
                    logger?.warn(TAG, "Skipped malformed location fix")
                    return
                }
                if (!isPlausibleFixTime(pf.elapsedMs, nowElapsed)) {
                    // Future-dated monotonic stamp (mock junk): keep waiting
                    // for a truthful one (the outer timeout bounds the wait).
                    logger?.warn(TAG, "Skipped future-dated location fix")
                    return
                }
                completion.complete { cont.resume(pf) }
            }

            override fun onProviderDisabled(provider: String) {
                // Ignore unrelated providers: only the REQUESTED provider
                // being disabled fails this one-shot — another provider's
                // state says nothing about it. Unregister first (a
                // requestSingleUpdate listener stays registered until a fix
                // arrives or removeUpdates is called — resuming without
                // unregistering leaks the listener), then complete null so
                // the race in fetchFirstFix can be won by another provider
                // instead of hanging until the whole request times out.
                if (provider != requestedProvider) return
                completion.complete { cont.resume(null) }
            }

            override fun onProviderEnabled(provider: String) = Unit

            @Deprecated("Deprecated in API 29")
            override fun onStatusChanged(
                provider: String?,
                status: Int,
                extras: android.os.Bundle?,
            ) = Unit
        }
        cont.invokeOnCancellation { completion.cancelCleanup() }
        try {
            // Cancellation may already have fired between the hook above and
            // this call: never register a listener for a dead continuation.
            if (!cont.isActive) return@suspendCancellableCoroutine
            manager.requestSingleUpdate(requestedProvider, listener, Looper.getMainLooper())
            if (!cont.isActive) {
                // Cancellation raced requestSingleUpdate: the hook's
                // removeUpdates may have run before registration completed,
                // so schedule one more removal AFTER the registration.
                try {
                    dispatchers.io.asExecutor().execute {
                        runCatching { manager.removeUpdates(listener) }
                    }
                } catch (_: Exception) {
                    // Best-effort cleanup; the outer timeout still bounds us.
                }
            }
        } catch (t: Exception) {
            completion.complete { cont.resume(null) }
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
     * Eligible providers for [priority], best first (COARSE-only grants
     * exclude GPS). Includes currently disabled providers so the update
     * stream can register one when it becomes enabled later.
     */
    private fun eligibleProvidersFor(priority: LocationPriority): List<String> =
        eligibleLocationProviders(priority, hasFinePermission())

    /**
     * Candidate providers for [priority] that currently report enabled, best
     * first. Returns empty when none are enabled — the caller then fails
     * fast with the typed provider-off error instead of racing disabled
     * providers into an eventual timeout (the port contract reports
     * provider-off). A provider enabled between this check and use is missed
     * until the next attempt (the error is retryable).
     */
    private fun providersFor(priority: LocationPriority, manager: LocationManager): List<String> =
        eligibleProvidersFor(priority).filter { provider -> isProviderEnabledNow(manager, provider) }

    @SuppressLint("MissingPermission")
    private suspend fun lastKnownFix(): PlatformFix? = withContext(dispatchers.io) {
        val manager = locationManager ?: return@withContext null
        if (!hasAnyLocationPermission()) return@withContext null
        val nowElapsed = monotonicNowMs()
        val candidates = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )
        val raw = candidates.mapNotNull { provider ->
            try {
                @Suppress("DEPRECATION")
                manager.getLastKnownLocation(provider)?.let { loc ->
                    loc.toPlatformFixOrNull(nowElapsed)?.takeIf { pf ->
                        // Monotonic timestamp cannot be in the future: bad
                        // mock timestamps are never a valid "last known" answer.
                        isPlausibleFixTime(pf.elapsedMs, nowElapsed)
                    }
                }
            } catch (t: Exception) {
                // SecurityException races / missing provider: skip silently.
                null
            }
        }
        // Select newest by MONOTONIC elapsed time (cross-provider `Location.getTime()`
        // clocks differ: GPS satellite UTC vs network device clock). Each
        // candidate was already sanitized before selection so a malformed
        // newest fix cannot mask an older valid fix.
        selectNewestSanitized(
            items = raw,
            sanitize = { it },
            timestamp = { it.elapsedMs },
        )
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

    private fun timeoutError(): AppError = AppError.Network(
        code = "ERR_LOCATION_TIMEOUT",
        message = "Location fix timed out",
        isRetryable = true,
    )

    private fun systemErrorUnavailable(): AppError = AppError.System(
        code = "ERR_LOCATION_UNAVAILABLE",
        message = "Location manager unavailable",
        subsystem = AppError.Subsystem.LOCATION,
    )

    private companion object {
        const val TAG = "Location"

        /** Cached fixes younger than this satisfy a one-shot immediately. */
        const val FRESH_CACHE_MS = 30_000L
        const val GPS_HEAD_START_MS = 5_000L

        /** Cached fixes older than this are not seeded into [updates]. */
        const val SEED_MAX_AGE_MS = 5 * 60_000L
    }
}

/**
 * Eligible providers for [priority], best first. Without FINE permission
 * GPS is excluded (an approximate grant must degrade to network/passive,
 * never fail naming GPS). Internal for JVM tests.
 */
internal fun eligibleLocationProviders(
    priority: LocationPriority,
    fineGranted: Boolean,
): List<String> {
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
    return if (fineGranted) ordered else ordered - LocationManager.GPS_PROVIDER
}

/**
 * Thread-safe cursor over [candidates] for the update stream. [reset]
 * restarts the scan from the highest-priority provider (provider disabled /
 * re-enabled recovery); [next] skips disabled providers and an optional
 * just-disabled provider. Internal so recovery edge cases are JVM-testable.
 */
internal class LocationProviderRotation(private val candidates: List<String>) {
    private var nextIndex = 0

    fun reset() {
        synchronized(this) { nextIndex = 0 }
    }

    fun next(skip: String? = null, isEnabled: (String) -> Boolean): String? =
        synchronized(this) {
            while (nextIndex < candidates.size) {
                val provider = candidates[nextIndex++]
                if (provider != skip && isEnabled(provider)) return provider
            }
            null
        }
}

/** Outcome of one provider registration attempt / failover walk. */
internal enum class RegisterOutcome { OK, PERMISSION_DENIED, VANISHED, EXHAUSTED }

/** What the update stream does with a registration/failover outcome. */
internal enum class StreamAction {
    /** A listener is registered (or still is); the stream stays open. */
    CONTINUE,

    /** Emit one provider-off failure and complete the stream. */
    EMIT_PROVIDER_OFF_AND_CLOSE,

    /** Emit one permission-denied failure and complete the stream. */
    EMIT_PERMISSION_DENIED_AND_CLOSE,
}

/**
 * Maps a registration/failover [outcome] to the stream action, given
 * whether a listener is still registered afterwards ([listenerRegisteredAfter]
 * — matters only for the exhausted/vanished outcomes; [RegisterOutcome.OK]
 * always continues).
 *
 * Terminal-failure contract: when NO listener remains registered, full
 * exhaustion is terminal — emit provider-off and complete — because no
 * onProviderEnabled callback can ever arrive to recover the stream (this
 * covers initial registration and the onProviderDisabled failover, which
 * unregisters the current listener first; staying open there used to park
 * collectors forever). When a listener IS still registered (the
 * onProviderEnabled re-scan arrives on it), exhaustion stays open so a
 * later provider-enabled callback can recover. Internal for JVM tests.
 */
internal fun streamActionFor(
    outcome: RegisterOutcome,
    listenerRegisteredAfter: Boolean,
): StreamAction = when (outcome) {
    RegisterOutcome.OK -> StreamAction.CONTINUE
    RegisterOutcome.PERMISSION_DENIED -> StreamAction.EMIT_PERMISSION_DENIED_AND_CLOSE
    RegisterOutcome.VANISHED, RegisterOutcome.EXHAUSTED ->
        if (listenerRegisteredAfter) {
            StreamAction.CONTINUE
        } else {
            StreamAction.EMIT_PROVIDER_OFF_AND_CLOSE
        }
}

/**
 * Serializes the update stream's provider registration and failover
 * bookkeeping (extracted for JVM tests). Owns the provider [rotation] and
 * the [currentProvider] publication so registration and provider callbacks
 * are totally ordered on ONE thread. The port confines every call to the
 * per-collection callback HandlerThread — the initial walk is posted onto
 * it and listener callbacks arrive on it — which is what used to race:
 * publishing [currentProvider] on a binder thread after
 * `requestLocationUpdates` while callbacks ran on the callback thread lost
 * disable events (provider not yet published) and double-registered on
 * enable events.
 *
 * All methods must be called from that single callback thread; the state is
 * deliberately not locked because the thread confinement IS the
 * serialization. [register]/[unregister] perform binder IPC and therefore
 * run on that same background thread, never the main looper. Internal for
 * JVM tests.
 */
internal class ProviderRegistrationController(
    private val candidates: List<String>,
    private val isEnabled: (String) -> Boolean,
    private val register: (String) -> RegisterOutcome,
    private val unregister: () -> Unit,
) {
    private val rotation = LocationProviderRotation(candidates)
    private var currentProvider: String? = null

    /** Currently registered provider, or null when none is. */
    fun currentProvider(): String? = currentProvider

    private fun advance(skip: String? = null): RegisterOutcome {
        while (true) {
            val provider = rotation.next(skip, isEnabled) ?: return RegisterOutcome.EXHAUSTED
            when (val outcome = register(provider)) {
                RegisterOutcome.OK -> {
                    currentProvider = provider
                    return outcome
                }
                // Vanished between check and registration: keep walking.
                RegisterOutcome.VANISHED -> continue
                else -> return outcome
            }
        }
    }

    /** Initial registration walk; terminal when no listener ends up registered. */
    fun initialWalk(): StreamAction =
        streamActionFor(advance(), listenerRegisteredAfter = false)

    /**
     * Provider-disabled failover. Returns null when [provider] is not the
     * active one (an unrelated provider's event is ignored). Otherwise
     * clears the publication, unregisters, then walks from the head
     * skipping [provider]; full exhaustion is terminal because no listener
     * remains to deliver a recovery callback.
     */
    fun onProviderDisabled(provider: String): StreamAction? {
        if (provider != currentProvider) return null
        currentProvider = null
        unregister()
        // Start from the head again: an earlier (higher-priority) provider
        // may have become enabled while this one was active.
        rotation.reset()
        return streamActionFor(advance(skip = provider), listenerRegisteredAfter = false)
    }

    /**
     * Provider-enabled recovery. Returns null when a provider is already
     * registered (no double-register) or [provider] is not a candidate. The
     * callback arrives ON a still-registered listener, so exhaustion stays
     * open for a later recovery.
     */
    fun onProviderEnabled(provider: String): StreamAction? {
        if (currentProvider != null) return null
        if (provider !in candidates) return null
        // Re-scan from the head: the previous walk may have exhausted the
        // candidate list, so without this reset the stream could never
        // recover.
        rotation.reset()
        return streamActionFor(advance(), listenerRegisteredAfter = true)
    }
}

/**
 * Serializes the update stream's emission gate (extracted for JVM tests):
 * the seed-vs-live decision, the high-water-mark update, and the emission
 * itself are atomic under one lock, so an older seed can never be emitted
 * after a live fix and the mark can never regress. All timestamps passed
 * here are MONOTONIC elapsed-realtime milliseconds (boot clock), never
 * `Location.getTime()` satellite/provider epoch wall-clock timestamps:
 * wall-clock steps or provider clock domains can never stall or reorder
 * the stream. Callbacks only `trySend` (non-blocking), so running [emit]
 * under the lock is safe.
 */
internal class LocationEmissionGate {
    private val lock = Any()
    private var lastSentAt = 0L
    private var liveReceived = false

    /**
     * Live-fix path: drops out-of-order deliveries (older than the
     * high-water mark); clamps the mark to [nowElapsedMs] so a slightly
     * future-skewed fix (within tolerance — checked by the caller) cannot
     * silence subsequent truthful fixes. Returns true when [emit] ran.
     */
    fun tryAcceptLive(
        fix: LocationFix,
        elapsedMs: Long,
        nowElapsedMs: Long,
        emit: (LocationFix) -> Unit,
    ): Boolean = synchronized(lock) {
        if (lastSentAt > 0L && elapsedMs < lastSentAt) return@synchronized false
        liveReceived = true
        lastSentAt = minOf(elapsedMs, nowElapsedMs).coerceAtLeast(lastSentAt)
        emit(fix)
        true
    }

    /**
     * Seed path: emits the cached fix only when no live fix beat it, it is
     * fresh (monotonic age in `0..[maxAgeMs]` — a future monotonic stamp has
     * negative age and is rejected), and it does not predate the mark.
     * Returns true when [emit] ran.
     */
    fun tryAcceptSeed(
        seed: LocationFix,
        seedElapsedMs: Long,
        nowElapsedMs: Long,
        maxAgeMs: Long,
        emit: (LocationFix) -> Unit,
    ): Boolean = synchronized(lock) {
        if (liveReceived) return@synchronized false
        val ageMs = nowElapsedMs - seedElapsedMs
        if (ageMs !in 0..maxAgeMs) return@synchronized false
        if (seedElapsedMs < lastSentAt) return@synchronized false
        lastSentAt = seedElapsedMs
        emit(seed)
        true
    }
}

/**
 * One-shot legacy-fetch completion protocol (extracted for JVM tests): the
 * platform listener is unregistered BEFORE the continuation resumes — a
 * `requestSingleUpdate` listener stays registered until a fix arrives or
 * `removeUpdates` is called, so resuming first leaks the listener and can
 * deliver a stale fix into an already-completed race. The unregister is
 * best-effort (a throwing cleanup never blocks completion) and an inactive
 * continuation is never resumed. Internal for JVM tests.
 */
internal fun completeLegacyOneShot(
    unregister: () -> Unit,
    isActive: () -> Boolean,
    resume: () -> Unit,
) {
    try {
        unregister()
    } catch (t: Exception) {
        // Best-effort: the continuation must complete either way.
    }
    if (isActive()) resume()
}

/**
 * Exactly-once completion dispatch for the legacy one-shot fetch (extracted
 * for JVM tests). The platform callbacks arrive on the main looper, but
 * `removeUpdates` is binder IPC and must not run there, so the completion —
 * unregister, THEN resume (the [completeLegacyOneShot] contract) — is
 * dispatched to a background [executor]. A CAS guard makes the dispatch
 * exactly-once across the fix / provider-disabled / cancellation races;
 * losing callbacks become no-ops, so a stale fix can never resume an
 * already-completed continuation and the listener is unregistered exactly
 * once. Internal for JVM tests.
 */
internal class LegacyOneShotCompletion(
    private val executor: Executor,
    private val unregister: () -> Unit,
    private val isActive: () -> Boolean,
) {
    private val completed = AtomicBoolean(false)

    /** Dispatches unregister-then-[resume] exactly once; later calls no-op. */
    fun complete(resume: () -> Unit) {
        if (!completed.compareAndSet(false, true)) return
        try {
            executor.execute {
                completeLegacyOneShot(unregister, isActive, resume)
            }
        } catch (_: Exception) {
            // Executor rejected dispatch: still resume so the caller never hangs.
            if (isActive()) resume()
        }
    }

    /** Cancellation path: dispatches the unregister exactly once (no resume). */
    fun cancelCleanup() {
        if (!completed.compareAndSet(false, true)) return
        try {
            executor.execute {
                try {
                    unregister()
                } catch (t: Exception) {
                    // Best-effort cancellation cleanup.
                }
            }
        } catch (_: Exception) {
            // Best-effort cancellation cleanup when executor rejects.
        }
    }
}

/**
 * Sanitizes every candidate first, then selects the newest valid one.
 * Selecting by raw timestamp before sanitization lets a malformed newest
 * candidate (e.g. NaN coordinates) null out the whole result and hide an
 * older valid fix. Internal for JVM tests.
 */
internal fun <T, R> selectNewestSanitized(
    items: List<T>,
    sanitize: (T) -> R?,
    timestamp: (R) -> Long,
): R? = items.mapNotNull(sanitize).maxByOrNull(timestamp)

/**
 * A fix whose timestamp is far in the future (bad provider clock, mock
 * injection, emulator glitch) must not poison the update stream's
 * high-water mark and silence all subsequent truthful fixes. A small
 * tolerance absorbs ordinary wall-clock jitter.
 */
internal fun isPlausibleFixTime(
    capturedAtMillis: Long,
    nowMillis: Long,
    toleranceMs: Long = FUTURE_FIX_TOLERANCE_MS,
): Boolean = capturedAtMillis <= nowMillis + toleranceMs

internal const val FUTURE_FIX_TOLERANCE_MS = 5_000L

/**
 * A sanitized domain [LocationFix] paired with its monotonic boot-clock
 * timestamp (`Location.getElapsedRealtimeNanos()` in ms) for ordering and
 * age checks inside `:core:location` (never domain-visible).
 */
internal data class PlatformFix(
    val fix: LocationFix,
    val elapsedMs: Long,
)

/**
 * Sanitizes to a domain fix and attaches the monotonic boot-clock timestamp.
 * `Location.getElapsedRealtimeNanos()` shares `SystemClock.elapsedRealtime()`'s
 * clock for every provider (API 17+); synthetic/mock Locations whose
 * `elapsedRealtimeNanos` was never set (0) fall back to [nowElapsedMs] so
 * mock fixtures keep working. Returns null for malformed coordinates/time.
 */
internal fun Location.toPlatformFixOrNull(nowElapsedMs: Long): PlatformFix? {
    val domain = toDomainFixOrNull() ?: return null
    val elapsed = if (elapsedRealtimeNanos > 0L) elapsedRealtimeNanos / 1_000_000L else nowElapsedMs
    return PlatformFix(domain, elapsed)
}

/**
 * Races [providers] and returns the first non-null fix, cancelling the
 * remaining provider coroutines immediately. Without the cancellation a
 * silent provider (e.g. GPS indoors) would keep [coroutineScope] waiting
 * until the caller's outer timeout, discarding a valid fix from another
 * provider. While [headStartSignal] (or the local [preferredWaitMs] fallback)
 * has not fired and [preferred] has not answered, other providers' fixes are
 * only held as a fallback.
 * Internal so the race contract is JVM-testable.
 */
internal suspend fun <T> raceFirstFix(
    providers: List<String>,
    preferred: String? = null,
    preferredWaitMs: Long = 0L,
    headStartSignal: Deferred<Unit>? = null,
    fetch: suspend (String) -> T?,
): T? = coroutineScope {
    val pending = providers.map { provider -> provider to async { fetch(provider) } }.toMutableList()
    var ownedHeadStart: Deferred<Unit>? = null
    val headStart = when {
        preferred !in providers -> null
        headStartSignal != null -> headStartSignal
        preferredWaitMs > 0L -> async { delay(preferredWaitMs) }.also { ownedHeadStart = it }
        else -> null
    }
    var waiting = headStart != null
    var fallback: T? = null
    var found: T? = null
    while (pending.isNotEmpty() && found == null) {
        select<Unit> {
            pending.forEach { entry ->
                val (provider, deferred) = entry
                deferred.onAwait { fix ->
                    pending.remove(entry)
                    if (provider == preferred) waiting = false
                    if (fix != null) {
                        if (!waiting) found = fix else if (fallback == null) fallback = fix
                    }
                }
            }
            if (waiting) headStart?.onAwait { waiting = false }
        }
        if (!waiting && found == null) found = fallback
    }
    pending.forEach { it.second.cancel() }
    ownedHeadStart?.cancel()
    found ?: fallback
}

/**
 * Platform fix → domain model, or null when the fix is malformed.
 * Coordinates must be finite and in range; each optional field is kept
 * only when present (`has*()`) and finite/in-range, else null. Returning
 * null (instead of constructing a [LocationFix] whose init throws)
 * keeps a junk emulator/mock fix from crashing listener callbacks.
 */
internal fun Location.toDomainFixOrNull(): LocationFix? {
    if (!latitude.isFinite() || latitude !in -90.0..90.0) return null
    if (!longitude.isFinite() || longitude !in -180.0..180.0) return null
    // An unset/bogus timestamp (0 or negative — mock-provider junk) is not
    // a usable fix: it would pass the future-dated check, poison freshness
    // math, and could be emitted/returned as an epoch fix.
    if (time <= 0L) return null
    return LocationFix(
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = if (hasAccuracy() && accuracy.isFinite() && accuracy >= 0f) accuracy else null,
        altitudeMeters = altitude.takeIf { hasAltitude() && it.isFinite() },
        bearingDegrees = bearing.takeIf { hasBearing() && it.isFinite() && it in 0f..360f },
        speedMps = if (hasSpeed() && speed.isFinite() && speed >= 0f) speed else null,
        capturedAtMillis = time,
        provider = provider,
    )
}
