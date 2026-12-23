package com.template.domain.network.usecase

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.network.model.NetworkState
import com.template.domain.network.port.NetworkPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import java.util.concurrent.atomic.AtomicLong

/**
 * Single entry point for connectivity state (mirrors
 * `ObserveMediaLibraryUseCase`): transient port failures retry with
 * backoff (per-collection budget, reset only when the emitted state
 * actually *changes* — a port that re-emits the same seed snapshot
 * before each failure must not reset the budget and loop forever) before degrading to one final
 * [NetworkState.OFFLINE] emission instead of escaping into the collector;
 * cancellation always propagates. The port itself is documented
 * never-throws for *snapshots*, but its stream can close exceptionally
 * when platform registration fails, which is exactly what the retry
 * recovers from here.
 */
class ObserveNetworkUseCase(
    private val networkPort: NetworkPort,
) {
    operator fun invoke(): Flow<NetworkState> = flow {
        val retryAttempts = AtomicLong(0)
        // Captured outside the retry so it survives resubscriptions: only a
        // *changed* state proves the port recovered and resets the budget.
        // (Resetting on every emission let a port that seeds OFFLINE then
        // throws on registration loop forever: seed -> reset -> throw.)
        var lastEmitted: NetworkState? = null
        emitAll(
            flow { emitAll(networkPort.state) }
                .onEach { state ->
                    if (state != lastEmitted) {
                        lastEmitted = state
                        retryAttempts.set(0)
                    }
                }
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
                    emit(NetworkState.OFFLINE)
                },
        )
    }

    /** One-shot snapshot, as a result (never throws except cancellation). */
    suspend fun current(): AppResult<NetworkState> = try {
        Result.Success(networkPort.current())
    } catch (t: CancellationException) {
        throw t
    } catch (t: Exception) {
        Result.Failure(
            AppError.System(
                code = "ERR_NETWORK_CURRENT_FAILED",
                message = "Reading current network failed",
                subsystem = AppError.Subsystem.OS_RUNTIME,
                cause = t,
            ),
        )
    }

    /** Fire-and-forget deep-link to system wireless Settings. */
    fun openNetworkSettings() = networkPort.openNetworkSettings()

    private companion object {
        const val MAX_RETRIES = 3L
        const val BASE_RETRY_DELAY_MS = 100L
    }
}
