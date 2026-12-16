package com.template.domain.remote.port

/**
 * Bearer-token source for the HTTP client (`:core:remote`).
 *
 * Implementations own credential storage/refresh (secure vault, auth
 * backend); the client layer only ever sees the access token string and
 * must never log it. A null token means "send the request anonymously"
 * (public endpoints) — it is not an error.
 *
 * [refreshAccessToken] is called at most once per 401 burst by the client's
 * single-flight authenticator and must return the *new* token (or null when
 * refresh is impossible, e.g. signed out). Implementations should be
 * idempotent under concurrent calls; the client also serialises them.
 */
interface AccessTokenPort {

    /** Current access token, or null when signed out / no token yet. */
    suspend fun accessToken(): String?

    /** Attempts one refresh and returns the new token, or null on failure. */
    suspend fun refreshAccessToken(): String?
}

/** Signed-out/no-auth implementation: every request goes out anonymously. */
object NoOpAccessTokenPort : AccessTokenPort {
    override suspend fun accessToken(): String? = null
    override suspend fun refreshAccessToken(): String? = null
}
