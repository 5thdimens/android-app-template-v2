package com.template.core.remote.http

import com.template.core.foundation.error.typeDisplayName
import com.template.core.foundation.log.Logger
import com.template.core.remote.errors.OfflineException
import com.template.domain.network.port.NetworkPort
import com.template.domain.remote.port.AccessTokenPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Authenticator
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.Route
import okio.BufferedSink
import okio.BufferedSource
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import java.net.HttpURLConnection

/**
 * Canonical origin key (`scheme://host:effectivePort`) for [this] URL — the
 * same [okhttp3.HttpUrl] normalisation `RemoteConfig.trustedOrigin` is
 * derived with, so string equality is an exact same-origin test (scheme,
 * host and effective port must all match; default ports included).
 */
private fun HttpUrl.origin(): String = "$scheme://$host:$port"

/**
 * One-shot check that also looks inside [MultipartBody] parts. OkHttp's own
 * [MultipartBody.isOneShot] does NOT propagate [RequestBody.isOneShot] from
 * its parts (verified against okhttp-4.12.0 bytecode and at runtime), so
 * without this a multipart streaming upload would look replayable and be
 * re-sent with an exhausted stream.
 */
private fun RequestBody?.isOneShotDeep(): Boolean = when (this) {
    null -> false
    is MultipartBody -> isOneShot() || parts.any { it.body.isOneShotDeep() }
    else -> isOneShot()
}

/**
 * Presents a deeply one-shot body as one-shot to OkHttp itself. Application
 * interceptors run before RetryAndFollowUpInterceptor, so this protects the
 * 307/308 redirect path (their follow-up preserves the body, so OkHttp's
 * one-shot check refuses the replay) as well as the [TokenAuthenticator]
 * replay path. Without the wrapper, MultipartBody reports itself replayable
 * even when a part owns an exhausted private-file stream.
 *
 * It does NOT protect 301/302/303: OkHttp converts those POST redirects to
 * a bodyless GET follow-up without consulting one-shot — uploads therefore
 * run on a no-redirect client (see `withRedirectsDisabled`).
 *
 * Delegation contract: every [RequestBody] member ([contentType],
 * [contentLength], [isDuplex], [writeTo]) forwards to the original body;
 * only [isOneShot] is overridden.
 */
internal class OneShotBodyInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val body = request.body ?: return chain.proceed(request)
        if (body.isOneShot() || !body.isOneShotDeep()) return chain.proceed(request)

        val oneShot = object : RequestBody() {
            override fun contentType() = body.contentType()
            override fun contentLength() = body.contentLength()
            override fun isDuplex() = body.isDuplex()
            override fun isOneShot(): Boolean = true
            override fun writeTo(sink: BufferedSink) {
                body.writeTo(sink)
            }
        }
        return chain.proceed(request.newBuilder().method(request.method, oneShot).build())
    }
}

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
    private val timeoutMs: Long = PORT_CALL_TIMEOUT_MS,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        // Bounded: a wedged snapshot must not pin an OkHttp dispatcher
        // thread forever. Timeout degrades to offline (fail-fast).
        val online = runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(timeoutMs) { networkPort.current().isOnline } ?: false
        }
        if (!online) throw OfflineException()
        return chain.proceed(chain.request())
    }
}

/**
 * Marker stamped (`Request.tag`) on requests whose bearer header came
 * from [AuthInterceptor] itself. [TokenAuthenticator] uses it to tell
 * "our token, refreshable" apart from an explicit per-request credential
 * (which must surface a 401 untouched instead of being swapped for the
 * stored token). Value equality cannot distinguish the two — a stale
 * copy of our own token looks exactly like a caller's distinct token.
 */
internal object BearerStamp

/**
 * Adds `Authorization: Bearer <token>` when the port has one, the request
 * targets the trusted origin (`RemoteConfig.trustedOrigin`) and the request
 * carries no Authorization header yet (explicit per-request headers win).
 * Absolute-`@Url` requests to any other host — CDNs, signed download URLs —
 * go out anonymously: the token must never leave the configured API origin.
 * The token itself is never logged anywhere in this module.
 */
internal class AuthInterceptor(
    private val tokenPort: AccessTokenPort,
    private val trustedOrigin: String,
    private val timeoutMs: Long = PORT_CALL_TIMEOUT_MS,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.header("Authorization") != null) {
            return chain.proceed(request)
        }
        if (request.url.origin() != trustedOrigin) {
            return chain.proceed(request)
        }
        // Bounded (see ConnectivityInterceptor): a wedged token port goes
        // out anonymously instead of pinning the dispatcher thread.
        val token = try {
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(timeoutMs) { tokenPort.accessToken() }
            }
        } catch (t: kotlinx.coroutines.CancellationException) {
            throw t
        } catch (_: Exception) {
            null
        }
        if (token.isNullOrBlank()) {
            return chain.proceed(request)
        }
        return chain.proceed(
            request.newBuilder()
                .header("Authorization", "Bearer $token")
                .tag(BearerStamp::class.java, BearerStamp)
                .build(),
        )
    }
}

/**
 * Single-flight 401 recovery for the trusted origin
 * (`RemoteConfig.trustedOrigin`): the first 401 refreshes the token (under a
 * mutex, so N concurrent 401s refresh exactly once); later arrivals reuse
 * the refreshed token without refreshing again. Each original request is
 * replayed at most once — the [Response.priorResponse] chain is walked for
 * an actual prior 401 (a redirect/3xx in the chain is NOT a replay, so the
 * first 401 after redirects still gets exactly one refresh attempt).
 * Returns null (surfaces the 401) when the request targets a foreign origin
 * (absolute `@Url` host or cross-origin redirect target — credentials are
 * never refreshed or replayed towards it), when the request carries
 * explicit credentials that are not a well-formed Bearer header (non-Bearer
 * scheme or blank Bearer value — explicit credentials always win), when
 * there is no token, when refresh fails, or when the replay would carry the
 * same token that was just rejected. One-shot bodies also return null (never
 * replayed), but refresh still runs so a fresh-stream retry uses the new token.
 *
 * Contract for [AccessTokenPort.refreshAccessToken] implementations: do NOT
 * perform the refresh through this same client/authenticator (the mutex is
 * held and a re-entrant 401 would deadlock until timeout) — use a bare
 * client or a token endpoint excluded from auth.
 */
internal class TokenAuthenticator(
    private val tokenPort: AccessTokenPort,
    private val trustedOrigin: String,
    private val refreshTimeoutMs: Long = REFRESH_TIMEOUT_MS,
) : Authenticator {

    private val refreshMutex = Mutex()

    // Single-flight failure coalescing: concurrent 401s that all presented
    // the same rejected token must not each hammer refreshAccessToken() when
    // the first refresh fails. Coalescing is short-lived so a later user
    // retry can still trigger a fresh refresh attempt. Guarded by refreshMutex.
    private var lastRefreshFailedAtNanos = 0L
    private var failedForToken: String? = null

    override fun authenticate(route: Route?, response: Response): Request? {
        // Credentials never leave the trusted origin — including towards a
        // cross-origin redirect target, whose 401 must surface anonymously
        // instead of triggering a refresh + token-bearing replay.
        if (response.request.url.origin() != trustedOrigin) return null

        // Already replayed once for this call chain: a prior 401 anywhere in
        // the chain means this 401 follows an auth replay — surface it.
        // Redirects (3xx) in the chain are not replays and are allowed.
        var prior = response.priorResponse
        while (prior != null) {
            if (prior.code == HttpURLConnection.HTTP_UNAUTHORIZED) return null
            prior = prior.priorResponse
        }

        // One-shot bodies (streaming file uploads) cannot be REPLAYED: the
        // source stream is exhausted/closed. They still run the refresh below
        // so the rejected token is replaced in the token store: callers retry
        // uploads with a fresh stream (see countingRequestBody) and that retry
        // reads the fresh stored token. Without refreshing here, every retry
        // with a fresh stream would 401 on the same stale token forever.
        // Repeatable bodies (JSON, GET) refresh-and-replay as before. The
        // check looks inside MultipartBody parts — OkHttp does not propagate
        // one-shot from parts (see isOneShotDeep).
        val oneShot = response.request.body.isOneShotDeep()

        // Explicit credentials always win: only a well-formed
        // "Bearer <token>" header is ours to refresh. A non-Bearer scheme
        // (Basic, Digest, …) or a blank Bearer value surfaces the 401
        // without refresh or replay — swapping caller-set credentials for a
        // refreshed token would break their auth contract. (OkHttp trims
        // header values, so a blank "Bearer " arrives here as "Bearer".)
        val authHeader = response.request.header("Authorization")
        // Explicit per-request credentials (no BearerStamp from
        // AuthInterceptor) always win: surface the 401 untouched rather
        // than swapping the caller's distinct token for the stored one.
        if (authHeader != null && response.request.tag(BearerStamp::class.java) == null) {
            return null
        }
        val presented = when {
            authHeader == null -> null
            !authHeader.startsWith("Bearer ", ignoreCase = true) -> return null
            else -> authHeader.substring("Bearer ".length).takeIf { it.isNotBlank() } ?: return null
        }

        // Bounded refresh: a wedged token port times out (surfaces the
        // 401) instead of pinning this dispatcher thread and, via the
        // mutex, every other host call queued behind it. Cooperative
        // suspend ports cancel cleanly under withTimeoutOrNull.
        return runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(refreshTimeoutMs) {
            refreshMutex.withLock {
                val current = try {
                    tokenPort.accessToken()
                } catch (t: kotlinx.coroutines.CancellationException) {
                    throw t
                } catch (_: Exception) {
                    null
                }
                val nowNanos = System.nanoTime()
                val coalesceFailure =
                    failedForToken == presented &&
                        lastRefreshFailedAtNanos != 0L &&
                        nowNanos - lastRefreshFailedAtNanos in 0..REFRESH_FAILURE_COALESCE_NS
                val usable = when {
                    current != null && current != presented -> {
                        // Another in-flight call already refreshed while we waited.
                        lastRefreshFailedAtNanos = 0L
                        failedForToken = null
                        current
                    }
                    coalesceFailure -> {
                        // A concurrent 401 already attempted refresh for this
                        // exact rejected token and failed: coalesce the burst.
                        null
                    }
                    else -> {
                        val refreshed = try {
                            tokenPort.refreshAccessToken()
                        } catch (t: kotlinx.coroutines.CancellationException) {
                            throw t
                        } catch (_: Exception) {
                            null
                        }
                        if (refreshed.isNullOrBlank() || refreshed == presented) {
                            lastRefreshFailedAtNanos = System.nanoTime()
                            failedForToken = presented
                            null
                        } else {
                            lastRefreshFailedAtNanos = 0L
                            failedForToken = null
                            refreshed
                        }
                    }
                }
                // One-shot upload: never build a replay Request (surface the
                // original 401 so the caller retries with a fresh stream), but
                // the store now holds `usable` if refresh succeeded.
                if (oneShot || usable.isNullOrBlank() || usable == presented) {
                    return@withLock null as Request?
                }
                response.request.newBuilder()
                    .header("Authorization", "Bearer $usable")
                    .build()
            }
            }
        }
    }
}

internal const val REFRESH_FAILURE_COALESCE_NS = 500_000_000L

/** Bound for snapshot/token reads bridged into interceptors. */
internal const val PORT_CALL_TIMEOUT_MS = 5_000L

/**
 * Bound for a single-flight refresh (whole mutex hold), ms. Must exceed
 * the client's connect+read timeouts (10s+30s defaults) so a slow-but-
 * healthy refresh on a poor network is not cancelled mid-flight and
 * misreported as a plain 401.
 */
internal const val REFRESH_TIMEOUT_MS = 45_000L

/** Cap applied to non-2xx bodies before Retrofit buffers them (matches
 * the `:data` error-code parse cap; error bodies are only ever mined for
 * a short server `code`, never used whole). */
internal const val ERROR_BODY_CAP_BYTES: Long = 8 * 1024

/**
 * Bounds non-2xx response bodies at [ERROR_BODY_CAP_BYTES]: Retrofit
 * buffers the *whole* error body (`Utils.buffer`) before callers see
 * `errorBody()`, so a hostile/broken backend returning a giant 4xx body
 * could OOM the process before any typed mapping. This application
 * interceptor wraps over-cap/unknown-length error bodies in a source
 * that EOFs at the cap, bounding what Retrofit can buffer. 2xx bodies
 * (downloads/uploads) are untouched.
 */
internal class ErrorBodyCapInterceptor(
    private val maxBytes: Long = ERROR_BODY_CAP_BYTES,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        if (response.code in 200..299) return response
        val body = response.body ?: return response
        val declared = body.contentLength()
        if (declared in 0..maxBytes) return response
        val capped = object : ResponseBody() {
            override fun contentType() = body.contentType()
            // Unknown: the cap truncates, so any claimed length would lie
            // (consumers reading by declared length would hit EOF early).
            override fun contentLength(): Long = -1L
            override fun source(): BufferedSource {
                var remaining = maxBytes
                var delegateClosed = false
                val upstream = body.source()
                val limited = object : ForwardingSource(upstream) {
                    override fun read(sink: Buffer, byteCount: Long): Long {
                        if (remaining <= 0L) {
                            // Fake EOF: close the delegate so the transport
                            // discards the connection instead of pinning a
                            // pool slot on a stream with unread bytes (the
                            // buffering reader never closes the copy it made).
                            if (!delegateClosed) {
                                delegateClosed = true
                                runCatching { upstream.close() }
                            }
                            return -1L
                        }
                        val read = super.read(sink, minOf(byteCount, remaining))
                        if (read > 0L) remaining -= read
                        return read
                    }

                    override fun close() {
                        if (!delegateClosed) {
                            delegateClosed = true
                            super.close()
                        }
                    }
                }
                return limited.buffer()
            }
        }
        return response.newBuilder().body(capped).build()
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
                "${request.method} $endpoint failed (${t.typeDisplayName()}, ${elapsedMs}ms)",
            )
            throw t
        }
    }

    private companion object {
        const val TAG = "RemoteHttp"
    }
}
