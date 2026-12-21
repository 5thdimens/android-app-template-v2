package com.template.core.remote.errors

import com.template.core.foundation.error.AppError
import com.template.core.foundation.error.typeDisplayName
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

/**
 * Thrown by the connectivity interceptor when the device has no validated
 * internet path; mapped to `ERR_NETWORK_OFFLINE` by [NetworkErrorMapper].
 * Internal to the client layer — callers only ever see [AppError.Network].
 */
internal class OfflineException : IOException("Device is offline")

/**
 * The single boundary where HTTP/IO throwables become domain errors.
 *
 * Sanitisation contract (mirrors the foundation kernel): messages are fixed
 * strings or throwable *class names* — never raw exception messages, URLs
 * with query strings (signed-URL parameters!), or response bodies, all of
 * which can carry paths/credentials. [AppError.Network.endpoint] keeps only
 * the URL path (≤128 chars). Cancellation is never mapped: it propagates.
 */
object NetworkErrorMapper {

    /** Maps a Retrofit [HttpException] (non-2xx response) to a typed error. */
    fun fromHttpException(
        error: HttpException,
        endpoint: String? = null,
    ): AppError.Network {
        val status = error.code()
        return AppError.Network(
            code = "ERR_HTTP_$status",
            message = "HTTP $status",
            httpStatus = status,
            endpoint = endpoint?.let(::sanitizeEndpoint)
                ?: error.response()?.raw()?.request?.url?.encodedPath?.let(::sanitizeEndpoint),
            isRetryable = isRetryableStatus(status),
            cause = error,
        )
    }

    /** Maps any non-successful [Response] without touching its body. */
    fun fromResponse(
        response: Response<*>,
        endpoint: String? = null,
    ): AppError.Network = fromHttpException(HttpException(response), endpoint)

    /** Maps transport/parse failures; [CancellationException] propagates. */
    fun fromThrowable(
        throwable: Throwable,
        endpoint: String? = null,
    ): AppError.Network {
        if (throwable is CancellationException) throw throwable
        val (code, message, retryable) = when (throwable) {
            is OfflineException ->
                Triple("ERR_NETWORK_OFFLINE", "Device is offline", true)
            is HttpException -> {
                val http = fromHttpException(throwable, endpoint)
                return http
            }
            is InterruptedIOException ->
                Triple("ERR_NETWORK_TIMEOUT", "Request timed out", true)
            is UnknownHostException ->
                Triple("ERR_NETWORK_DNS", "Host could not be resolved", true)
            is ConnectException, is SocketException ->
                Triple("ERR_NETWORK_CONNECTION", "Connection failed", true)
            is SSLException, is CertificateException ->
                Triple("ERR_NETWORK_TLS", "Secure connection failed", false)
            is SerializationException ->
                Triple("ERR_NETWORK_SERIALIZATION", "Malformed server response", false)
            is IllegalArgumentException ->
                Triple("ERR_NETWORK_REQUEST", "Invalid request", false)
            is IOException ->
                Triple("ERR_NETWORK_IO", throwable.typeDisplayName(), true)
            else ->
                Triple("ERR_NETWORK_UNKNOWN", throwable.typeDisplayName(), false)
        }
        return AppError.Network(
            code = code,
            message = message,
            endpoint = endpoint?.let(::sanitizeEndpoint),
            isRetryable = retryable,
            cause = throwable,
        )
    }

    /** 408/429/5xx are worth retrying; other 4xx are caller problems. */
    fun isRetryableStatus(status: Int): Boolean =
        status == 408 || status == 429 || status in 500..599

    /**
     * Reduces [raw] (full URL or bare path) to a log-safe endpoint: raw
     * (still percent-encoded) path only — scheme, host, userinfo, query and
     * fragment are dropped so signed URLs and credentials can never reach
     * logs/errors. The raw path (not the decoded one) is kept so encoded
     * delimiters (`%3F`/`%23`/`%0A`) stay encoded and can never decode into
     * query/fragment structure or log-forging newlines. Null/blank (or a
     * path that reduces to nothing) yields null.
     */
    fun sanitizeEndpoint(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        val candidate = try {
            val uri = java.net.URI(trimmed)
            // Raw path only: an absolute URL with no path has nothing
            // log-safe to report; returning its authority would leak
            // host/userinfo. rawPath (not path) keeps encoded delimiters
            // encoded instead of decoding them into the output.
            uri.rawPath?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            // Unparseable as a URI: strip query/fragment, then keep only the
            // path after the authority (or a leading-slash relative path).
            val withoutQuery = trimmed.substringBefore('?').substringBefore('#')
            val schemeEnd = withoutQuery.indexOf("://")
            if (schemeEnd >= 0) {
                val afterScheme = withoutQuery.substring(schemeEnd + 3)
                val slash = afterScheme.indexOf('/')
                if (slash >= 0) afterScheme.substring(slash) else null
            } else if (withoutQuery.startsWith("/")) {
                withoutQuery
            } else {
                null
            }
        }
        return candidate
            // Malformed/unparseable URLs can carry raw control characters
            // (including CR/LF) through the fallback branch. Never emit them:
            // a log-safe endpoint must not be able to forge lines.
            ?.takeIf { value -> value.none(Char::isISOControl) }
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.take(MAX_ENDPOINT_LENGTH)
    }

    private const val MAX_ENDPOINT_LENGTH = 128
}
