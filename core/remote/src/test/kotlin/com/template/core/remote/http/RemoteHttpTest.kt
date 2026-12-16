package com.template.core.remote.http

import com.template.core.foundation.error.AppError
import com.template.core.foundation.log.Logger
import com.template.core.foundation.result.Result
import com.template.core.remote.RemoteConfig
import com.template.core.remote.files.countingRequestBody
import com.template.domain.network.model.NetworkState
import com.template.domain.network.model.NetworkTransport
import com.template.domain.network.port.NetworkPort
import com.template.domain.remote.port.AccessTokenPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import retrofit2.Response
import retrofit2.http.GET
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

private interface TextApi {
    @GET("text")
    suspend fun text(): Response<ResponseBody>

    @GET("health")
    suspend fun healthRaw(): Response<ResponseBody>
}

private class FakeNetworkPort(var currentState: NetworkState) : NetworkPort {
    override val state: Flow<NetworkState>
        get() = flowOf(currentState)

    override suspend fun current(): NetworkState = currentState

    override fun openNetworkSettings() = Unit
}

private class FakeTokenPort(
    @Volatile var token: String?,
    var refreshedToken: String? = null,
    var refreshDelayMs: Long = 0,
) : AccessTokenPort {
    val refreshCalls = AtomicInteger(0)

    override suspend fun accessToken(): String? = token

    override suspend fun refreshAccessToken(): String? {
        refreshCalls.incrementAndGet()
        if (refreshDelayMs > 0) delay(refreshDelayMs)
        refreshedToken?.let { token = it }
        return refreshedToken
    }
}

private class FakeLogger : Logger {
    data class Entry(val level: String, val tag: String, val message: String, val throwable: Throwable?)

    val entries = mutableListOf<Entry>()

    override fun verbose(tag: String, message: String, throwable: Throwable?) {
        entries += Entry("verbose", tag, message, throwable)
    }

    override fun debug(tag: String, message: String, throwable: Throwable?) {
        entries += Entry("debug", tag, message, throwable)
    }

    override fun info(tag: String, message: String, throwable: Throwable?) {
        entries += Entry("info", tag, message, throwable)
    }

    override fun warn(tag: String, message: String, throwable: Throwable?) {
        entries += Entry("warn", tag, message, throwable)
    }

    override fun error(tag: String, message: String, throwable: Throwable?) {
        entries += Entry("error", tag, message, throwable)
    }
}

private val ONLINE = NetworkState(
    isConnected = true,
    hasInternet = true,
    isMetered = false,
    transport = NetworkTransport.WIFI,
)

class RemoteHttpTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun config(logRequests: Boolean = false) = RemoteConfig(
        baseUrl = server.url("/").toString(),
        logRequests = logRequests,
    )

    private fun api(
        network: FakeNetworkPort = FakeNetworkPort(ONLINE),
        tokens: FakeTokenPort = FakeTokenPort(null),
        logger: FakeLogger? = null,
    ): TextApi = RetrofitFactory.create(
        config = config(logRequests = logger != null),
        networkPort = network,
        tokenPort = tokens,
        logger = logger,
    ).api()

    @Test
    fun offline_failsFastWithoutTouchingServer() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        val result = remoteCall(endpoint = "text") {
            api(network = FakeNetworkPort(NetworkState.OFFLINE)).text().bodyOrThrow()
        }

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_NETWORK_OFFLINE", error.code)
        assertTrue(error.isRetryable)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun noToken_sendsNoAuthorizationHeader() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))

        val result = remoteCall { api().text().bodyOrThrow() }

        assertTrue(result is Result.Success)
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun token_sendsBearerAuthorizationHeader() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))

        val result = remoteCall {
            api(tokens = FakeTokenPort("abc123")).text().bodyOrThrow()
        }

        assertTrue(result is Result.Success)
        assertEquals("Bearer abc123", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun unauthorized_refreshesOnceAndReplaysAllConcurrentCalls() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.getHeader("Authorization") == "Bearer new") {
                    MockResponse().setResponseCode(200).setBody("ok")
                } else {
                    MockResponse().setResponseCode(401).setBody("unauthorized")
                }
        }
        val tokens = FakeTokenPort(token = "old", refreshedToken = "new", refreshDelayMs = 150)
        val testApi = api(tokens = tokens)

        val bodies = coroutineScope {
            (1..5).map {
                async(Dispatchers.IO) {
                    remoteCall(endpoint = "text") { testApi.text().bodyOrThrow() }
                }
            }.awaitAll()
        }

        assertTrue(bodies.all { it is Result.Success })
        assertTrue(bodies.all { (it as Result.Success).value.string() == "ok" })
        assertEquals(1, tokens.refreshCalls.get())
        assertEquals(10, server.requestCount)
    }

    @Test
    fun unauthorized_refreshFails_surfaces401() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("nope"))
        val tokens = FakeTokenPort(token = "old", refreshedToken = null)

        val result = remoteCall(endpoint = "text") {
            api(tokens = tokens).text().bodyOrThrow()
        }

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_HTTP_401", error.code)
        assertEquals(401, error.httpStatus)
        assertEquals(1, tokens.refreshCalls.get())
    }

    @Test
    fun authenticator_refusesOneShotBodies() {
        val tokens = FakeTokenPort(token = "old", refreshedToken = "new")
        val request = Request.Builder()
            .url(server.url("/files"))
            .post(
                countingRequestBody(
                    input = ByteArrayInputStream(byteArrayOf(1, 2, 3)),
                    mediaType = "text/plain",
                    contentLength = 3,
                ),
            )
            .header("Authorization", "Bearer old")
            .build()
        val response = okhttp3.Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(401)
            .message("Unauthorized")
            .body(bodyOf("no"))
            .build()

        val replay = TokenAuthenticator(tokens).authenticate(null, response)

        assertNull(replay)
        assertEquals(0, tokens.refreshCalls.get())
    }

    private fun bodyOf(text: String): ResponseBody =
        text.toResponseBody("text/plain".toMediaType())

    @Test
    fun logging_isRedacted_neverHeadersOrBodies() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("topsecret-body"))
        val logger = FakeLogger()

        val result = remoteCall {
            api(tokens = FakeTokenPort("supersecrettoken"), logger = logger)
                .text()
                .bodyOrThrow()
        }

        assertTrue(result is Result.Success)
        val logged = logger.entries.joinToString("\n") { it.message }
        assertTrue("expected a request line, was: $logged", logged.contains("GET /text -> 200"))
        assertFalse(logged.contains("supersecrettoken"))
        assertFalse(logged.contains("topsecret-body"))
        assertFalse(logged.contains("Authorization"))
    }

    @Test
    fun remoteCall_mapsHttpErrorWithPathOnlyEndpoint() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503).setBody("down"))

        val result = remoteCall { api().text().bodyOrThrow() }

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_HTTP_503", error.code)
        assertTrue(error.isRetryable)
        assertEquals("/text", error.endpoint)
    }

    @Test
    fun remoteCall_cancellationPropagates() = runTest {
        try {
            remoteCall<Unit> { throw CancellationException("stop") }
            fail("CancellationException must propagate")
        } catch (expected: CancellationException) {
            // expected
        }
    }

    @Test
    fun config_rejectsBaseUrlWithoutTrailingSlash() {
        try {
            RemoteConfig(baseUrl = "https://example.com/api")
            fail("baseUrl without trailing slash must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertNotNull(expected.message)
        }
    }

    @Test
    fun clientExecute_offlineThrowsIOException() {
        val client = RetrofitFactory.createOkHttpClient(
            config = config(),
            networkPort = FakeNetworkPort(NetworkState.OFFLINE),
            tokenPort = FakeTokenPort(null),
        )
        val request = Request.Builder().url(server.url("/text")).build()
        try {
            client.newCall(request).execute()
            fail("offline must throw")
        } catch (expected: IOException) {
            assertEquals("Device is offline", expected.message)
        }
        assertEquals(0, server.requestCount)
    }
}
