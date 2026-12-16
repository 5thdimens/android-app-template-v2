package com.template.core.remote.http

import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.remote.errors.NetworkErrorMapper
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException
import retrofit2.Response
import retrofit2.Retrofit
import java.io.IOException

/**
 * Runs a suspending Retrofit call and normalises the outcome to
 * [AppResult]: transport/HTTP/parse failures become typed
 * [com.template.core.foundation.error.AppError.Network] failures via
 * [NetworkErrorMapper]; cancellation always propagates (structured
 * concurrency — a cancelled call is never a domain failure).
 *
 * [endpoint] is an optional log-safe label (a path like `"files"`); when
 * null, the failing request's own path is used by the mapper.
 */
suspend fun <T> remoteCall(
    endpoint: String? = null,
    block: suspend () -> T,
): AppResult<T> = try {
    Result.Success(block())
} catch (t: CancellationException) {
    throw t
} catch (t: Exception) {
    Result.Failure(NetworkErrorMapper.fromThrowable(t, endpoint))
}

/** Typed API factory: `retrofit.api<TemplateApi>()`. */
inline fun <reified T> Retrofit.api(): T = create(T::class.java)

/**
 * Returns the body of a successful [Response], or throws [HttpException]
 * (which [remoteCall] maps, deriving the endpoint from the request path)
 * for non-2xx. A null body on 2xx is a server contract violation →
 * [IOException] → `ERR_NETWORK_IO`.
 */
fun <T> Response<T>.bodyOrThrow(): T {
    if (!isSuccessful) throw HttpException(this)
    return body() ?: throw IOException("Empty response body")
}
