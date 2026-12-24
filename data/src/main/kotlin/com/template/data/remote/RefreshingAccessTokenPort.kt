package com.template.data.remote

import com.template.core.foundation.log.Logger
import com.template.core.foundation.error.typeDisplayName
import com.template.domain.remote.port.AccessTokenPort
import com.template.domain.remote.port.SessionTokenStore
import kotlinx.coroutines.CancellationException
import java.net.HttpURLConnection

/**
 * [AccessTokenPort] implementing the template's generate-on-401 auth model:
 *
 * - [accessToken] is a pure local read ([SessionTokenStore]) — it never
 *   generates a token and never touches the network, so the interceptor
 *   applying the bearer header on every request costs one cached read.
 * - [refreshAccessToken] is the only generation path, and the HTTP
 *   authenticator invokes it solely after a 401 (single-flight). It
 *   exchanges the stored refresh token via [TemplateAuthApi] (bound to a
 *   no-authenticator client in `:app`), **persists the generated access
 *   token locally**, and only then returns it — the replay, and every
 *   request after it, applies the stored token.
 *
 * A 401 from the refresh endpoint means the refresh token itself is
 * rejected: stored tokens are cleared (signed-out state) and null is
 * returned so the original 401 surfaces. Both the 401 clear and the 200
 * save are conditional on the stored refresh token still being the one
 * presented at the start of the round-trip ([SessionTokenStore.clearTokensIfRefreshToken]
 * / [SessionTokenStore.saveTokensIfRefreshToken]), so a concurrent sign-in
 * or sign-out can never be clobbered by a late response (a mismatch returns
 * null without writing or replaying). Other failures (5xx, transport)
 * keep the stored tokens untouched and also return null. A persistence
 * failure returns null rather than handing out a token that was not
 * stored locally. Token values are never logged.
 */
class RefreshingAccessTokenPort(
    private val store: SessionTokenStore,
    private val authApi: () -> TemplateAuthApi,
    private val logger: Logger? = null,
) : AccessTokenPort {

    override suspend fun accessToken(): String? = try {
        store.readAccessToken()?.takeIf { it.isNotBlank() }
    } catch (t: CancellationException) {
        throw t
    } catch (t: Exception) {
        // Same failure posture as the refresh path: a throwing local store
        // degrades to anonymous (null) instead of failing every request
        // through the auth interceptor.
        logger?.warn(TAG, "Token read failed (${t.typeDisplayName()})")
        null
    }

    override suspend fun refreshAccessToken(): String? {
        // The port owns its "failure -> null" contract: a throwing store
        // must degrade to null (surface the original 401), never escape
        // into the authenticator and fail the API call with a store error.
        val presentedRefresh = try {
            store.readRefreshToken()?.takeIf { it.isNotBlank() }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            logger?.warn(TAG, "Token refresh failed (${t.typeDisplayName()})")
            null
        } ?: return null
        val response = try {
            authApi().refresh(RefreshTokenRequestDto(refreshToken = presentedRefresh))
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            logger?.warn(TAG, "Token refresh failed (${t.typeDisplayName()})")
            return null
        }
        if (!response.isSuccessful) {
            try {
                if (response.code() == HttpURLConnection.HTTP_UNAUTHORIZED) {
                    // Refresh token rejected: drop the local session so later
                    // requests go out anonymously instead of replaying a dead
                    // credential — ONLY if the stored refresh token is still
                    // [presentedRefresh]. A concurrent sign-in may have stored
                    // a NEW session while our request was in flight; never
                    // wipe that newer session on an old token's 401.
                    try {
                        store.clearTokensIfRefreshToken(presentedRefresh)
                    } catch (t: CancellationException) {
                        throw t
                    } catch (t: Exception) {
                        logger?.warn(TAG, "Clearing rejected tokens failed (${t.typeDisplayName()})")
                    }
                } else {
                    logger?.warn(TAG, "Token refresh rejected (HTTP ${response.code()})")
                }
            } finally {
                // A close failure must never mask the null result below.
                runCatching { response.errorBody()?.close() }
            }
            return null
        }
        val generated = response.body()?.accessToken?.takeIf { it.isNotBlank() } ?: return null
        val rotatedRefresh = response.body()?.refreshToken?.takeIf { it.isNotBlank() }
        val persisted = try {
            // Compare-and-set against the refresh token this round-trip used:
            // if the user signed out or signed in as someone else during the
            // network call, do NOT overwrite (or resurrect) their tokens and
            // do NOT hand [generated] to the authenticator for a replay.
            store.saveTokensIfRefreshToken(
                expected = presentedRefresh,
                accessToken = generated,
                refreshToken = rotatedRefresh ?: presentedRefresh,
            )
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            logger?.warn(TAG, "Generated token could not be persisted locally (${t.typeDisplayName()})")
            false
        }
        if (!persisted) {
            logger?.warn(TAG, "Generated token could not be persisted locally")
            return null
        }
        return generated
    }

    private companion object {
        const val TAG = "AccessToken"
    }
}
