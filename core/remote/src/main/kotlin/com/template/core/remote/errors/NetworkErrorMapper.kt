package com.template.core.remote.errors

import com.template.core.foundation.error.AppError
import com.template.core.foundation.error.typeDisplayName
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
        val normalizedSlashes = trimmed.replace('\\', '/')
        val candidate = try {
            val uri = java.net.URI(trimmed)
            // OkHttp skips every leading slash/backslash before reading an
            // authority, and accepts single-slash HTTP(S) forms such as
            // "https:/user@host/path". Java URI can instead treat that
            // authority as path. When the URI saw no authority for an
            // authority-bearing URL, use the HTTP client's own parsed path
            // (or the manual fallback) so credentials can never leak.
            val scheme = SCHEME_PATTERN.find(trimmed)?.groupValues?.get(1)?.lowercase()
            val hasSchemePrefix = scheme == "http" || scheme == "https" ||
                (scheme != null && trimmed.startsWith("://", scheme.length)) ||
                hasSingleSlashAuthority(normalizedSlashes)
            val authorityRelative = normalizedSlashes.startsWith("//")
            val authorityBearing = hasSchemePrefix || authorityRelative
            if (uri.rawAuthority == null && authorityBearing) {
                val httpCandidate = if (authorityRelative && scheme == null) {
                    "http:$normalizedSlashes"
                } else {
                    normalizedSlashes
                }
                val httpUrl = httpCandidate.toHttpUrlOrNull()
                if (httpUrl != null) {
                    httpUrl.encodedPath
                } else {
                    // Java URI parsed the authority as a path, but OkHttp
                    // rejected it (for example an out-of-range port). Never
                    // fall back to uri.rawPath here: it begins with the
                    // authority and may contain userinfo/credentials. Strip
                    // the authority using the same manual fallback as below.
                    stripAuthorityPath(trimmed)
                }
            } else {
                // Raw path only: an absolute URL with no path has nothing
                // log-safe to report; returning its authority would leak
                // host/userinfo. rawPath (not path) keeps encoded delimiters
                // encoded instead of decoding them into the output.
                uri.rawPath?.takeIf { it.isNotEmpty() }
            }
        } catch (_: Exception) {
            // Unparseable as a URI: strip query/fragment, then keep only the
            // path after the authority (or a leading-slash relative path).
            stripAuthorityPath(trimmed)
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

    /**
     * Manual authority stripping for URLs that cannot be parsed safely by
     * [java.net.URI]/OkHttp together. Never returns query, fragment, host or
     * userinfo; only a leading-slash path survives.
     */
    private fun stripAuthorityPath(raw: String): String? {
        val withoutQueryRaw = raw.substringBefore('?').substringBefore('#')
        val withoutQuery = withoutQueryRaw.replace('\\', '/')
        val schemeMatch = SCHEME_PATTERN.find(withoutQueryRaw)
        if (schemeMatch != null) {
            val scheme = schemeMatch.groupValues[1].lowercase()
            val afterColonRaw = withoutQueryRaw.substring(schemeMatch.range.last + 1)
            val afterColon = afterColonRaw.replace('\\', '/')
            // HTTP(S) accepts single-slash forms such as
            // "https:/user@host/path"; other schemes may also carry an
            // authority-like userinfo/port segment after one slash, e.g.
            // "ftp:/user@host/path". Ordinary single-slash paths such as
            // "custom:/path/to" are left untouched.
            if (scheme == "http" || scheme == "https" ||
                afterColon.startsWith("//") || hasSingleSlashAuthority(withoutQuery)
            ) {
                val prefixLength = afterColon.length - afterColon.dropAuthorityPrefix().length
                return extractPathAfterAuthority(afterColonRaw.substring(prefixLength))
            }
        }
        if (withoutQuery.startsWith("//")) {
            // Protocol-relative (authority-bearing) URL that failed URI
            // parsing (e.g. a space in the path), including backslash
            // variants normalized above: drop the authority (userinfo/host)
            // and keep only the path.
            val prefixLength = withoutQuery.length - withoutQuery.dropAuthorityPrefix().length
            return extractPathAfterAuthority(withoutQueryRaw.substring(prefixLength))
        }
        return if (withoutQuery.startsWith("/")) withoutQuery else null
    }

    /**
     * Extracts the path after an authority from [remaining] using the first
     * real `/` in the original text. Backslashes inside malformed authorities
     * are not path separators; treating them as such would return the rest of
     * the authority (credentials/host) as a path. Backslashes in the actual
     * path are normalized after the separator is found.
     */
    private fun extractPathAfterAuthority(remaining: String): String? {
        val slash = remaining.indexOf('/')
        return if (slash >= 0) remaining.substring(slash).replace('\\', '/') else null
    }

    /**
     * Drops leading slashes/whitespace that malformed authority forms can
     * place before the first authority component. Otherwise a slash after
     * whitespace can be mistaken for the path separator, returning the
     * remaining userinfo/host as if it were a path.
     */
    private fun String.dropAuthorityPrefix(): String =
        trimStart { it == '/' || it.isWhitespace() || it.isISOControl() }

    private fun hasSingleSlashAuthority(normalized: String): Boolean {
        val schemeMatch = SCHEME_PATTERN.find(normalized) ?: return false
        val afterColon = normalized.substring(schemeMatch.range.last + 1)
        if (!afterColon.startsWith("/") || afterColon.startsWith("//")) return false
        val authority = afterColon.substring(1)
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
        if ('@' in authority) return true
        val scheme = schemeMatch.groupValues[1].lowercase()
        return scheme in SINGLE_SLASH_AUTHORITY_SCHEMES
    }

    private val SINGLE_SLASH_AUTHORITY_SCHEMES = setOf(
        "http", "https", "ws", "wss", "ftp", "ftps", "sftp",
    )

    private val SCHEME_PATTERN = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")

    private const val MAX_ENDPOINT_LENGTH = 128
}
