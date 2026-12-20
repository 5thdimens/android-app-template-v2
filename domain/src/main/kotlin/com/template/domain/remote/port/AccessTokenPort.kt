package com.template.domain.remote.port

/**
 * Bearer-token source for the HTTP client (`:core:remote`).
 *
 * Token lifecycle (the template's auth model):
 * 1. [accessToken] is a **local read only** — it runs on the request path
 *    of every call and must never generate a token or touch the network.
 *    It returns the token stored locally (see [SessionTokenStore]), or
 *    null when signed out (requests then go out anonymously).
 * 2. A token is **generated only after a 401**: the client's
 *    single-flight authenticator calls [refreshAccessToken] at most once
 *    per 401 burst. The implementation performs the refresh round-trip,
 *    **persists the generated token locally first**, and only then
 *    returns it — so the replayed request and every later request apply
 *    the stored bearer token.
 *
 * The client layer only ever sees the access token string and must never
 * log it. [refreshAccessToken] returns null when refresh is impossible
 * (signed out, rejected, or persistence failed) and the 401 then
 * surfaces to the caller. Implementations should be idempotent under
 * concurrent calls; the client also serialises them.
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
