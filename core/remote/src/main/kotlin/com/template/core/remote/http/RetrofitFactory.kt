package com.template.core.remote.http

import com.template.core.foundation.log.Logger
import com.template.core.remote.RemoteConfig
import com.template.core.remote.RemoteJson
import com.template.domain.network.port.NetworkPort
import com.template.domain.remote.port.AccessTokenPort
import okhttp3.Authenticator
import okhttp3.CertificatePinner
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

/**
 * Builds the app's single [OkHttpClient] + [Retrofit] pair. Interceptor
 * order matters: one-shot normalization → connectivity → auth → (logging) →
 * authenticator (401 replay is handled by OkHttp between calls, after the
 * last interceptor).
 *
 * One client per process (bound as a Koin singleton in `:app`): connection
 * pooling and thread pools are shared, and the authenticator's single-flight
 * mutex is only meaningful client-wide.
 */
object RetrofitFactory {

    fun createOkHttpClient(
        config: RemoteConfig,
        networkPort: NetworkPort,
        tokenPort: AccessTokenPort,
        logger: Logger? = null,
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(config.connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(config.readTimeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(config.writeTimeoutMs, TimeUnit.MILLISECONDS)
            .addInterceptor(OneShotBodyInterceptor())
            .addInterceptor(ConnectivityInterceptor(networkPort))
            .addInterceptor(AuthInterceptor(tokenPort, config.trustedOrigin))
            .addInterceptor(ErrorBodyCapInterceptor())
            .authenticator(TokenAuthenticator(tokenPort, config.trustedOrigin))
        if (config.callTimeoutMs > 0) {
            builder.callTimeout(config.callTimeoutMs, TimeUnit.MILLISECONDS)
        }
        if (config.logRequests && logger != null) {
            builder.addInterceptor(RedactedLoggingInterceptor(logger))
        }
        if (config.certificatePins.isNotEmpty()) {
            val pinner = CertificatePinner.Builder()
                .apply {
                    config.certificatePins.forEach { entry ->
                        val (host, pin) = entry.split('=', limit = 2)
                        add(host, pin)
                    }
                }
                .build()
            builder.certificatePinner(pinner)
        }
        return builder.build()
    }

    fun create(
        config: RemoteConfig,
        client: OkHttpClient,
    ): Retrofit = Retrofit.Builder()
        .baseUrl(config.baseUrl)
        .client(client)
        .addConverterFactory(
            RemoteJson.json.asConverterFactory("application/json".toMediaType()),
        )
        .build()

    fun create(
        config: RemoteConfig,
        networkPort: NetworkPort,
        tokenPort: AccessTokenPort,
        logger: Logger? = null,
    ): Retrofit = create(
        config,
        createOkHttpClient(config, networkPort, tokenPort, logger),
    )
}

/**
 * Upload-safety view of [this] client: same interceptors, timeouts and
 * authenticator, and — via [OkHttpClient.newBuilder] — the same connection
 * pool and dispatcher, but with redirects disabled.
 *
 * Uploads must surface 3xx responses as typed failures instead of following
 * them. [OneShotBodyInterceptor] alone cannot do that: it only protects
 * 307/308 (their follow-up preserves the body, so OkHttp's one-shot check
 * refuses the replay) and the authenticator path — for 301/302/303 OkHttp
 * converts POST to GET and follows without consulting body one-shot at all
 * (verified against okhttp-4.12.0 `RetryAndFollowUpInterceptor` bytecode).
 * Ordinary GET/download calls keep the redirect-following client.
 */
fun OkHttpClient.withRedirectsDisabled(): OkHttpClient = newBuilder()
    .followRedirects(false)
    .followSslRedirects(false)
    .build()

/**
 * Auth-safety view of [this] client for the token-refresh endpoint:
 * same connection pool, but NO [TokenAuthenticator], NO bearer attach
 * ([AuthInterceptor] stripped — the refresh must not carry the stale
 * access token that just 401'd; a backend bearer filter rejecting it
 * would masquerade as a rejected refresh token and wipe the session),
 * and its OWN [Dispatcher]. The refresh executes nested inside
 * `TokenAuthenticator.authenticate()` on a dispatcher thread while
 * sibling calls block on the single-flight mutex: on the shared
 * dispatcher (default `maxRequestsPerHost = 5`) the refresh call could
 * never get a slot behind ≥5 concurrent 401s and deadlocked until the
 * authenticator's 45s bound. The refresh call itself must fail as a
 * plain typed 401 when the presented refresh credential is rejected —
 * with the authenticator attached it would recurse into a refresh
 * while the single-flight mutex is held. Redirects are off because a
 * 307/308 would re-POST the refresh token to the target host.
 */
fun OkHttpClient.withoutAuthenticator(): OkHttpClient {
    val builder = newBuilder()
        .authenticator(Authenticator.NONE)
        .dispatcher(Dispatcher())
        .followRedirects(false)
        .followSslRedirects(false)
    val interceptors = builder.interceptors()
    val iterator = interceptors.listIterator()
    while (iterator.hasNext()) {
        if (iterator.next() is AuthInterceptor) iterator.remove()
    }
    return builder.build()
}
