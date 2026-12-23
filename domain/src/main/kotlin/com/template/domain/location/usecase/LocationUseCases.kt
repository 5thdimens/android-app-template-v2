package com.template.domain.location.usecase

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.location.model.LocationFix
import com.template.domain.location.model.LocationRequest
import com.template.domain.location.port.LocationPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/**
 * One-shot GPS grab for forms ("use my current position"). The port already
 * returns typed failures for permission/provider/timeout; this use case
 * adds a hard wall-clock bound (defence in depth: a wedged provider must
 * never park the caller past `request.timeoutMs + grace`) and contains any
 * unexpected throw as `AppError.System(LOCATION)`.
 */
class GetCurrentLocationUseCase(
    private val locationPort: LocationPort,
) {
    suspend operator fun invoke(
        request: LocationRequest = LocationRequest.HIGH_ACCURACY,
    ): AppResult<LocationFix> {
        val result = try {
            // Saturating add: an extreme timeoutMs must not wrap negative.
            withTimeoutOrNull(request.timeoutMs.coerceAtMost(Long.MAX_VALUE - TIMEOUT_GRACE_MS) + TIMEOUT_GRACE_MS) {
                locationPort.current(request)
            }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            // Port contract is never-throws; contain anyway so a wedged or
            // buggy implementation can never crash the calling ViewModel.
            return Result.Failure(
                AppError.System(
                    code = "ERR_LOCATION_CURRENT_FAILED",
                    message = "Current location failed",
                    subsystem = AppError.Subsystem.LOCATION,
                    cause = t,
                ),
            )
        } ?: return Result.Failure(timeoutError())
        return result
    }

    /** Last cached fix (may succeed before any live fix is available). */
    suspend fun lastKnown(): AppResult<LocationFix> = try {
        locationPort.lastKnown()
    } catch (t: CancellationException) {
        throw t
    } catch (t: Exception) {
        Result.Failure(
            AppError.System(
                code = "ERR_LOCATION_LAST_KNOWN_FAILED",
                message = "Reading last known location failed",
                subsystem = AppError.Subsystem.LOCATION,
                cause = t,
            ),
        )
    }

    /** True iff a location provider is enabled device-wide. */
    suspend fun isEnabled(): Boolean = try {
        locationPort.isEnabled()
    } catch (t: CancellationException) {
        throw t
    } catch (t: Exception) {
        false
    }

    companion object {
        const val TIMEOUT_GRACE_MS = 5_000L

        fun timeoutError(): AppError = AppError.Network(
            code = "ERR_LOCATION_TIMEOUT",
            message = "Location fix timed out",
            isRetryable = true,
        )
    }
}

/**
 * Live GPS updates for as long as the collector lives (start = collect,
 * stop = cancel). Transient port throws retry with backoff (per-collection
 * budget, reset on every emission); terminal typed failures arriving as
 * *values* (permission denied, provider off) complete normally and are
 * passed through untouched — never retried. Exhausted throws emit one
 * typed [Result.Failure] and complete; cancellation propagates.
 */
class ObserveLocationUpdatesUseCase(
    private val locationPort: LocationPort,
) {
    operator fun invoke(
        request: LocationRequest = LocationRequest.BALANCED,
    ): Flow<AppResult<LocationFix>> = flow {
        val retryAttempts = AtomicLong(0)
        emitAll(
            flow { emitAll(locationPort.updates(request)) }
                .onEach { retryAttempts.set(0) }
                .retryWhen { cause, _ ->
                    if (cause is CancellationException || cause is Error) throw cause
                    val attempt = retryAttempts.get()
                    if (attempt >= MAX_RETRIES) {
                        false
                    } else {
                        retryAttempts.incrementAndGet()
                        delay(BASE_RETRY_DELAY_MS * (1L shl attempt.toInt()) + attempt * 13)
                        true
                    }
                }
                .catch { t ->
                    if (t is CancellationException || t is Error) throw t
                    emit(
                        Result.Failure(
                            AppError.System(
                                code = "ERR_LOCATION_OBSERVE_FAILED",
                                message = "Location observation failed",
                                subsystem = AppError.Subsystem.LOCATION,
                                cause = t,
                            ),
                        ),
                    )
                },
        )
    }

    /** Fire-and-forget deep-link to system location Settings. */
    fun openLocationSettings() = locationPort.openLocationSettings()

    private companion object {
        const val MAX_RETRIES = 3L
        const val BASE_RETRY_DELAY_MS = 100L
    }
}
