package com.template.core.remote.http

import com.template.core.foundation.log.Logger
import com.template.core.remote.RemoteConfig
import com.template.core.remote.RemoteJson
import com.template.domain.network.port.NetworkPort
import com.template.domain.remote.port.AccessTokenPort
import okhttp3.CertificatePinner
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

/**
 * Builds the app's single [OkHttpClient] + [Retrofit] pair. Interceptor
 * order matters: connectivity → auth → (logging) → authenticator (401
 * replay is handled by OkHttp between calls, after the last interceptor).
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
            .addInterceptor(ConnectivityInterceptor(networkPort))
            .addInterceptor(AuthInterceptor(tokenPort))
            .authenticator(TokenAuthenticator(tokenPort))
        if (config.callTimeoutMs > 0) {
            builder.callTimeout(config.callTimeoutMs, TimeUnit.MILLISECONDS)
        }
        if (config.logRequests && logger != null) {
            builder.addInterceptor(RedactedLoggingInterceptor(logger))
        }
        if (config.certificatePins.isNotEmpty()) {
            val pinner = CertificatePinner.Builder()
                .apply { config.certificatePins.forEach { add(it) } }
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
