package com.template.core.remote

import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * HTTP client configuration, built once in the composition root (`:app`)
 * from `BuildConfig` values. Pure values — no Android types — so the whole
 * client layer stays unit-testable on the JVM.
 *
 * [certificatePins] are full OkHttp pin strings (`hostname=sha256/<base64>`);
 * empty (the default) means platform trust only. Prefer pins plus a backup
 * pin in production (see https://square.github.io/okhttp/features/#certificate-pinning).
 */
data class RemoteConfig(
    /** API root. MUST end with `/` (Retrofit requirement). */
    val baseUrl: String,
    val connectTimeoutMs: Long = 10_000,
    val readTimeoutMs: Long = 30_000,
    val writeTimeoutMs: Long = 30_000,
    /** Whole-call deadline; 0 = no call timeout (default for file transfers). */
    val callTimeoutMs: Long = 0,
    /** Emits one redacted request/result line per call (never headers/bodies). */
    val logRequests: Boolean = false,
    val certificatePins: List<String> = emptyList(),
) {
    init {
        require(baseUrl.endsWith('/')) { "RemoteConfig baseUrl must end with '/'" }
        require(connectTimeoutMs > 0 && readTimeoutMs > 0 && writeTimeoutMs > 0) {
            "RemoteConfig timeouts must be positive"
        }
        require(callTimeoutMs >= 0) { "RemoteConfig callTimeoutMs must be >= 0 (0 = none)" }
        require(certificatePins.all { PIN_REGEX.matches(it) }) {
            "RemoteConfig pins must look like host=sha256/<base64>"
        }
    }

    /**
     * Trusted origin for bearer credentials, derived from [baseUrl] as
     * `scheme://host:effectivePort` with [okhttp3.HttpUrl] normalisation
     * (lower-case scheme/host, scheme default port filled in — e.g.
     * `https://api.example.com/` → `https://api.example.com:443`).
     * `AuthInterceptor` attaches tokens and `TokenAuthenticator`
     * refreshes/replays only for requests to this exact origin; absolute
     * `@Url` calls to any other host go out anonymously and never trigger
     * a refresh. An unparseable [baseUrl] fails fast here
     * (IllegalArgumentException).
     */
    val trustedOrigin: String = baseUrl.toHttpUrl().let { url ->
        "${url.scheme}://${url.host}:${url.port}"
    }

    private companion object {
        val PIN_REGEX = Regex("""^[\w.\-*]+=sha256/[A-Za-z0-9+/]+={0,2}$""")
    }
}

/**
 * The one JSON instance for the wire: lenient about unknown keys (servers
 * add fields freely) and omits nulls on encode (sparse upload payloads).
 * Pretty-printing stays off — bodies are never logged anyway.
 */
object RemoteJson {
    val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }
}
