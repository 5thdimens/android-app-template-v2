package com.template.core.foundation.result

import com.template.core.foundation.error.AppError

/**
 * Result monad used across every layer (blueprint §3.4).
 * Domain code returns [AppResult]; *expected* failures never cross layer
 * boundaries as exceptions. Code at boundaries must convert unexpected
 * throwables with [runCatchingAppErrorAsync] (or explicit try/catch) —
 * transforms passed to [map]/[flatMap]/[mapAsync] are programmer code and
 * may throw `IllegalArgumentException` etc. on contract violations; those
 * are bugs, not domain failures, and are deliberately not swallowed here.
 */
sealed interface Result<out T> {
    data class Success<T>(val value: T) : Result<T>

    data class Failure(val error: AppError) : Result<Nothing>

    val isSuccess: Boolean get() = this is Success
    val isFailure: Boolean get() = this is Failure

    fun getOrNull(): T? = (this as? Success)?.value
    fun errorOrNull(): AppError? = (this as? Failure)?.error

    fun <R> map(transform: (T) -> R): Result<R> = when (this) {
        is Success -> Success(transform(value))
        is Failure -> this
    }

    suspend fun <R> mapAsync(transform: suspend (T) -> R): Result<R> = when (this) {
        is Success -> Success(transform(value))
        is Failure -> this
    }

    fun <R> flatMap(transform: (T) -> Result<R>): Result<R> = when (this) {
        is Success -> transform(value)
        is Failure -> this
    }

    fun fold(onSuccess: (T) -> Unit, onFailure: (AppError) -> Unit) {
        when (this) {
            is Success -> onSuccess(value)
            is Failure -> onFailure(error)
        }
    }

    fun onSuccess(action: (T) -> Unit): Result<T> = also { if (this is Success) action(value) }
    fun onFailure(action: (AppError) -> Unit): Result<T> = also { if (this is Failure) action(error) }

    companion object {
        fun <T> success(value: T): Result<T> = Success(value)
        fun <T> failure(error: AppError): Result<T> = Failure(error)
    }
}

/** Convenience alias: everywhere outside the foundation, results carry [AppError]. */
typealias AppResult<T> = Result<T>

/**
 * Runs [block], mapping any [Exception] (never `CancellationException`, never
 * `Error` such as OOM — those must propagate) to a [Result.Failure] via
 * [errorFactory]. If [errorFactory] itself throws, that propagates too: a
 * broken factory is a programming error.
 */
inline fun <T> runCatchingAppError(
    errorFactory: (Throwable) -> AppError,
    block: () -> T,
): AppResult<T> = try {
    Result.Success(block())
} catch (t: kotlinx.coroutines.CancellationException) {
    throw t
} catch (t: Exception) {
    Result.Failure(errorFactory(t))
}

suspend inline fun <T> runCatchingAppErrorAsync(
    crossinline errorFactory: (Throwable) -> AppError,
    crossinline block: suspend () -> T,
): AppResult<T> = try {
    Result.Success(block())
} catch (t: kotlinx.coroutines.CancellationException) {
    // Structured concurrency: cancellation is never a domain failure.
    throw t
} catch (t: Exception) {
    Result.Failure(errorFactory(t))
}

/** Throws the domain error — only for programming errors at boundaries, never for expected failures. */
fun <T> AppResult<T>.orThrow(): T = when (this) {
    is Result.Success -> value
    is Result.Failure -> throw IllegalStateException(
        "Result failure: ${error.code} ${error.message}",
        error.cause,
    )
}
