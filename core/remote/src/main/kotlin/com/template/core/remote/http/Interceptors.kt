package com.template.core.remote.http

import com.template.core.foundation.log.Logger
import com.template.core.remote.errors.OfflineException
import com.template.domain.network.port.NetworkPort
import com.template.domain.remote.port.AccessTokenPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route

/**
 * Fail-fast offline guard: throws [OfflineException] (mapped to
 * `ERR_NETWORK_OFFLINE`) before any socket work when the OS reports no
 * validated internet path. [NetworkPort.current] never throws, so the only
 * failure mode here is genuinely-offline.
 *
 * Interceptors block, ports suspend: the bridge is `runBlocking(IO)` on the
 * OkHttp dispatcher thread — bounded (a snapshot read) and never called
 * from the main thread.
 */
internal class ConnectivityInterceptor(
    private val networkPort: NetworkPort,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val online = runBlocking(Dispatchers.IO) { networkPort.current().isOnline }
        if (!online) throw OfflineException()
        return chain.proceed(chain.request())
    }
}

/**
 * Adds `Authorization: Bearer <token>` when the port has one and the request
 * carries no Authorization header yet (explicit per-request headers win).
 * The token itself is never logged anywhere in this module.
 */
internal class AuthInterceptor(
    private val tokenPort: AccessTokenPort,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.header("Authorization") != null) {
            return chain.proceed(request)
        }
        val token = runBlocking(Dispatchers.IO) { tokenPort.accessToken() }
        if (token.isNullOrBlank()) {
            return chain.proceed(request)
        }
        return chain.proceed(
            request.newBuilder().header("Authorization", "Bearer $token").build(),
        )
    }
}

/**
 * Single-flight 401 recovery: the first 401 refreshes the token (under a
 * mutex, so N concurrent 401s refresh exactly once); later arrivals reuse
 * the refreshed token without refreshing again. Each original request is
 * replayed at most once (`priorResponse` chain check). Returns null
 * (surfaces the 401) when there is no token, refresh fails, or the replay
 * would carry the same token that was just rejected.
 *
 * Contract for [AccessTokenPort.refreshAccessToken] implementations: do NOT
 * perform the refresh through this same client/authenticator (the mutex is
 * held and a re-entrant 401 would deadlock until timeout) — use a bare
 * client or a token endpoint excluded from auth.
 */
internal class TokenAuthenticator(
    private val tokenPort: AccessTokenPort,
) : Authenticator {

    private val refreshMutex = Mutex()

    override fun authenticate(route: Route?, response: Response): Request? {
        // Already replayed once for this call chain: surface the 401.
        if (response.priorResponse != null) return null
        // One-shot bodies (streaming file uploads) cannot be replayed: the
        // source stream is exhausted/closed. Surface the 401 instead of
        // sending a truncated retry; callers retry uploads with a fresh
        // stream (see countingRequestBody). Repeatable bodies (JSON, GET)
        // are unaffected and still refresh-and-replay.
        if (response.request.body?.isOneShot() == true) return null

        val presented = response.request.header("Authorization")
            ?.removePrefix("Bearer ")
            ?.takeIf { it.isNotBlank() }

        return runBlocking(Dispatchers.IO) {
            refreshMutex.withLock {
                val current = tokenPort.accessToken()
                val usable = if (current != null && current != presented) {
                    // Another in-flight call already refreshed while we waited.
                    current
                } else {
                    tokenPort.refreshAccessToken()
                }
                if (usable.isNullOrBlank() || usable == presented) {
                    return@runBlocking null as Request?
                }
                response.request.newBuilder()
                    .header("Authorization", "Bearer $usable")
                    .build()
            }
        }
    }
}

/**
 * One redacted line per call through the foundation [Logger]:
 * `POST /files -> 200 (84ms)`. Headers and bodies are never read or logged
 * (they can carry tokens and PII); failures log the throwable class name
 * only, mirroring the telemetry sanitisation contract.
 */
internal class RedactedLoggingInterceptor(
    private val logger: Logger,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val endpoint = request.url.encodedPath
        val startedNs = System.nanoTime()
        return try {
            val response = chain.proceed(request)
            val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000
            logger.info(TAG, "${request.method} $endpoint -> ${response.code} (${elapsedMs}ms)")
            response
        } catch (t: Throwable) {
            val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000
            logger.warn(
                TAG,
                "${request.method} $endpoint failed (${t.javaClass.simpleName}, ${elapsedMs}ms)",
            )
            throw t
        }
    }

    private companion object {
        const val TAG = "RemoteHttp"
    }
}
