package com.template.data.remote

import com.template.core.remote.RemoteConfig
import com.template.core.remote.http.RetrofitFactory
import com.template.core.remote.http.api
import com.template.core.remote.http.withoutAuthenticator
import com.template.domain.network.model.NetworkState
import com.template.domain.network.model.NetworkTransport
import com.template.domain.network.port.NetworkPort
import com.template.domain.remote.port.AccessTokenPort
import com.template.domain.remote.port.NoOpAccessTokenPort
import com.template.domain.remote.port.SessionTokenStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeSessionTokenStore : SessionTokenStore {
    @Volatile var accessToken: String? = null
    @Volatile var refreshToken: String? = null
    @Volatile var saveResult: Boolean = true
    var clearCalls: Int = 0
    var throwOnReadAccess: Boolean = false
    var throwOnReadRefresh: Boolean = false
    var throwOnSave: Boolean = false
    var throwOnClear: Boolean = false

    override suspend fun readAccessToken(): String? =
        if (throwOnReadAccess) throw IllegalStateException("store exploded") else accessToken
    override suspend fun readRefreshToken(): String? =
        if (throwOnReadRefresh) throw IllegalStateException("store exploded") else refreshToken

    override suspend fun saveTokens(accessToken: String, refreshToken: String?): Boolean {
        if (throwOnSave) throw IllegalStateException("store exploded")
        if (!saveResult) return false
        this.accessToken = accessToken
        if (refreshToken != null) this.refreshToken = refreshToken
        return true
    }

    override suspend fun clearTokens() {
        clearCalls++
        if (throwOnClear) throw IllegalStateException("store exploded")
        accessToken = null
        refreshToken = null
    }
}

private class OnlineNetworkPort : NetworkPort {
    private val online = NetworkState(
        isConnected = true,
        hasInternet = true,
        isMetered = false,
        transport = NetworkTransport.WIFI,
    )
    override val state: Flow<NetworkState> get() = flowOf(online)
    override suspend fun current(): NetworkState = online
    override fun openNetworkSettings() = Unit
}

class RefreshingAccessTokenPortTest {

    private lateinit var server: MockWebServer
    private val store = FakeSessionTokenStore()

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        store.accessToken = null
        store.refreshToken = null
        store.saveResult = true
        store.clearCalls = 0
        store.throwOnReadAccess = false
        store.throwOnReadRefresh = false
        store.throwOnSave = false
        store.throwOnClear = false
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun authApi(): TemplateAuthApi {
        val client = RetrofitFactory.createOkHttpClient(
            config = RemoteConfig(baseUrl = server.url("/").toString()),
            networkPort = OnlineNetworkPort(),
            tokenPort = NoOpAccessTokenPort,
        )
        return RetrofitFactory.create(
            config = RemoteConfig(baseUrl = server.url("/").toString()),
            client = client.withoutAuthenticator(),
        ).api()
    }

    private fun port(): AccessTokenPort =
        RefreshingAccessTokenPort(store = store, authApi = { authApi() })

    @Test
    fun accessToken_isLocalReadOnly_neverTouchesNetwork() = runBlocking {
        store.accessToken = "stored-access"
        store.refreshToken = "stored-refresh"

        assertEquals("stored-access", port().accessToken())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun accessToken_throwingStore_degradesToNullNotThrow() = runBlocking {
        // The per-request path must degrade to anonymous (null), not fail
        // every call, when the local store throws.
        store.throwOnReadAccess = true
        assertNull(port().accessToken())
    }

    @Test
    fun refresh_withoutStoredRefreshToken_returnsNullWithoutNetwork() = runBlocking {
        store.accessToken = "stale-access"

        assertNull(port().refreshAccessToken())
        assertEquals(0, server.requestCount)
        // Stored access token untouched on the no-refresh path.
        assertEquals("stale-access", store.accessToken)
    }

    @Test
    fun refresh_success_generatesPersistsAndReturnsNewToken() = runBlocking {
        store.accessToken = "expired-access"
        store.refreshToken = "refresh-1"
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"accessToken":"generated-access","refreshToken":"refresh-2"}"""),
        )

        val generated = port().refreshAccessToken()

        assertEquals("generated-access", generated)
        // Persisted locally, with the rotated refresh token...
        assertEquals("generated-access", store.accessToken)
        assertEquals("refresh-2", store.refreshToken)
        // ...and the generation round-trip carried the presented refresh token.
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/auth/refresh", request.path)
        assertTrue(request.body.readUtf8().contains("refresh-1"))
        // From now on the local read applies the generated token, no network.
        assertEquals("generated-access", port().accessToken())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun refresh_401_clearsLocalSessionAndReturnsNull() = runBlocking {
        store.accessToken = "expired-access"
        store.refreshToken = "rejected-refresh"
        server.enqueue(MockResponse().setResponseCode(401).setBody("no"))

        assertNull(port().refreshAccessToken())
        assertEquals(1, store.clearCalls)
        assertNull(store.accessToken)
        assertNull(store.refreshToken)
    }

    @Test
    fun refresh_401_clearTokensThrows_returnsNullWithoutThrowing() = runBlocking {
        // Port contract: store failures degrade to null (surface the 401),
        // never escape into the authenticator as a store exception.
        store.accessToken = "expired-access"
        store.refreshToken = "rejected-refresh"
        store.throwOnClear = true
        server.enqueue(MockResponse().setResponseCode(401).setBody("no"))

        assertNull(port().refreshAccessToken())
        assertEquals(1, store.clearCalls)
    }

    @Test
    fun refresh_saveTokensThrows_returnsNullWithoutThrowing() = runBlocking {
        store.refreshToken = "refresh-1"
        store.throwOnSave = true
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"accessToken":"generated-access"}"""),
        )

        assertNull(port().refreshAccessToken())
    }

    @Test
    fun refresh_readRefreshThrows_returnsNullWithoutNetwork() = runBlocking {
        store.accessToken = "expired-access"
        store.refreshToken = "refresh-1"
        store.throwOnReadRefresh = true

        assertNull(port().refreshAccessToken())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun refresh_500_keepsStoredTokensAndReturnsNull() = runBlocking {
        store.accessToken = "expired-access"
        store.refreshToken = "refresh-1"
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))

        assertNull(port().refreshAccessToken())
        assertEquals(0, store.clearCalls)
        assertEquals("expired-access", store.accessToken)
        assertEquals("refresh-1", store.refreshToken)
    }

    @Test
    fun refresh_persistenceFailure_returnsNull() = runBlocking {
        store.refreshToken = "refresh-1"
        store.saveResult = false
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"accessToken":"generated-access"}"""),
        )

        // A token that could not be stored locally must not be handed out.
        assertNull(port().refreshAccessToken())
        assertFalse(store.accessToken == "generated-access")
    }

    @Test
    fun refresh_transportFailure_returnsNull() = runBlocking {
        store.refreshToken = "refresh-1"
        val deadServer = MockWebServer().apply { start() }
        val deadUrl = deadServer.url("/").toString()
        deadServer.shutdown()
        val deadApi: TemplateAuthApi = RetrofitFactory.create(
            config = RemoteConfig(baseUrl = deadUrl),
            client = RetrofitFactory.createOkHttpClient(
                config = RemoteConfig(baseUrl = deadUrl),
                networkPort = OnlineNetworkPort(),
                tokenPort = NoOpAccessTokenPort,
            ).withoutAuthenticator(),
        ).api()
        val deadPort = RefreshingAccessTokenPort(store = store, authApi = { deadApi })

        assertNull(deadPort.refreshAccessToken())
        assertEquals("refresh-1", store.refreshToken)
    }

    @Test
    fun refresh_blankGeneratedToken_returnsNull() = runBlocking {
        store.refreshToken = "refresh-1"
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"accessToken":"  "}"""),
        )

        assertNull(port().refreshAccessToken())
        assertNull(store.accessToken)
    }
}
