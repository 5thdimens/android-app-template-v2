package com.template.domain.remote.port

/**
 * Local persistence for session tokens (access + refresh), behind a port
 * so the HTTP layer (`:core:remote` interceptors / `:data` refresh) never
 * touches storage directly.
 *
 * Contract: **local reads/writes only — never network.** Reading the
 * access token must be cheap and side-effect free (it runs on the
 * request path of every API call); a new access token is *generated*
 * only by a refresh round-trip (`AccessTokenPort.refreshAccessToken`,
 * invoked by the client solely after a 401) and persisted here before
 * it is handed back, so every subsequent request applies the stored
 * bearer token. Null/blank reads mean "signed out": requests then go
 * out anonymously.
 *
 * Implementations must not throw for ordinary storage failures: reads
 * degrade to null, [saveTokens] reports failure via its Boolean, and
 * [clearTokens] is best-effort. Cancellation always propagates.
 * Token values must never be logged.
 */
interface SessionTokenStore {

    /** Stored access token, or null when signed out / not yet stored. */
    suspend fun readAccessToken(): String?

    /** Stored refresh token, or null when none was issued. */
    suspend fun readRefreshToken(): String?

    /**
     * Persists [accessToken] (and [refreshToken] when non-null, e.g. a
     * rotated refresh token; null keeps the previously stored refresh
     * token where the implementation supports it, or clears it — see
     * the implementation contract). Returns true iff the tokens are
     * durably stored and readable by later processes.
     */
    suspend fun saveTokens(accessToken: String, refreshToken: String?): Boolean

    /** Drops all stored tokens (sign-out / rejected refresh). Best-effort. */
    suspend fun clearTokens()

    /**
     * Clears stored tokens ONLY if the currently stored refresh token still
     * equals [expected]. Returns true iff the stored refresh token matched
     * [expected] and the clear committed; false on mismatch, blank
     * [expected] or persistence failure.
     *
     * Guards a refresh round-trip started against [expected] from wiping a
     * newer session signed in while the network call was in flight. The
     * default delegates directly to [clearTokens] (test fakes / legacy stores);
     * durable stores must override atomically with blank guards. Cancellation
     * always propagates.
     */
    suspend fun clearTokensIfRefreshToken(expected: String): Boolean {
        clearTokens()
        return true
    }

    /**
     * Saves tokens ONLY if the currently stored refresh token still equals
     * [expected]; [refreshToken] null keeps the existing stored refresh token
     * (same semantics as [saveTokens]). Returns true iff the stored refresh
     * token matched [expected] and the save committed; false on mismatch,
     * blank [expected]/[accessToken] or persistence failure. On a false result
     * the caller must NOT use the refreshed access token (the session it
     * belongs to is no longer current).
     *
     * Default delegates directly to [saveTokens] (test fakes / legacy stores);
     * durable stores must override atomically with blank guards. Cancellation
     * always propagates.
     */
    suspend fun saveTokensIfRefreshToken(
        expected: String,
        accessToken: String,
        refreshToken: String?,
    ): Boolean = saveTokens(accessToken, refreshToken)
}
