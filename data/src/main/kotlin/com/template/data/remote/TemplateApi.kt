package com.template.data.remote

import com.template.domain.remote.model.RemoteFileInfo
import kotlinx.serialization.Serializable
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.PartMap
import retrofit2.http.Streaming
import retrofit2.http.Url

/**
 * Reference Retrofit service for the template backend contract (paths are
 * relative to `RemoteConfig.baseUrl`). This is the shape a real backend
 * plugs into — replace endpoints/DTOs, keep the transport helpers.
 *
 * Suspend functions + [Response] so callers decide success handling
 * (`bodyOrThrow()` / error-body parsing) instead of Retrofit throwing
 * opaque exceptions at them.
 *
 * Bound to the redirect-following client; uploads live on [TemplateUploadApi].
 */
interface TemplateApi {

    @GET("health")
    suspend fun health(): Response<HealthDto>


    /** Absolute [url] (e.g. a `downloadUrl` from a previous upload). */
    @Streaming
    @GET
    suspend fun downloadFile(@Url url: String): Response<ResponseBody>
}

/**
 * Token-refresh endpoint: the ONLY place an access token is generated.
 * Called exclusively from `RefreshingAccessTokenPort.refreshAccessToken`
 * (which the HTTP authenticator invokes after a 401) — never from the
 * per-request path. Bound in `:app` to a client WITHOUT the token
 * authenticator (`withoutAuthenticator()` in `:core:remote`): a 401 here
 * must surface as a typed failure, not recurse into another refresh
 * while the authenticator holds its single-flight mutex.
 *
 * Replace the path/DTO shape with the real backend's contract; keep the
 * generation-on-401 + persist-locally + apply-afterwards flow intact.
 */
interface TemplateAuthApi {

    @POST("auth/refresh")
    suspend fun refresh(@Body request: RefreshTokenRequestDto): Response<RefreshTokenResponseDto>
}

/** Refresh exchange: the stored refresh token in, a generated access token out. */
@Serializable
data class RefreshTokenRequestDto(val refreshToken: String)

/** [refreshToken] rotates when the server issues a replacement; null = keep the presented one. */
@Serializable
data class RefreshTokenResponseDto(
    val accessToken: String,
    val refreshToken: String? = null,
)

/**
 * Upload endpoint, bound to the no-redirect view of the shared client (see
 * `withRedirectsDisabled` in `:core:remote`): a 3xx response must surface
 * as a typed failure, not be followed — 301/302/303 would otherwise convert
 * the POST to a GET follow-up without consulting body one-shot, and 307/308
 * would replay the consumed stream. Keeping this a separate interface (no
 * qualifier needed) is what lets the composition root bind it to the
 * no-redirect client while [TemplateApi] keeps following redirects.
 */
interface TemplateUploadApi {

    @Multipart
    @POST("files")
    suspend fun uploadFile(
        @Part file: MultipartBody.Part,
        // @JvmSuppressWildcards: Kotlin's Map variance would otherwise emit
        // Map<String, ? extends RequestBody>, which Retrofit rejects.
        @PartMap fields: Map<String, @JvmSuppressWildcards RequestBody>,
    ): Response<FileDto>
}

@Serializable
data class HealthDto(val status: String)

@Serializable
data class FileDto(
    val id: String,
    val name: String? = null,
    val sizeBytes: Long? = null,
    val mimeType: String? = null,
    val downloadUrl: String? = null,
)

/** Server error payload; only [code] is ever surfaced (messages can carry PII). */
@Serializable
data class ApiErrorDto(
    val code: String? = null,
    val message: String? = null,
)

internal fun FileDto.toDomain(): RemoteFileInfo = RemoteFileInfo(
    id = id,
    name = name,
    sizeBytes = sizeBytes,
    mimeType = mimeType,
    downloadUrl = downloadUrl,
)
