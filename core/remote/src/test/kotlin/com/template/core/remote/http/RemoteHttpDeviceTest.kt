package com.template.core.remote.http
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

import com.template.core.foundation.error.AppError
import com.template.core.foundation.log.Logger
import com.template.core.foundation.result.Result
import com.template.core.remote.RemoteConfig
import com.template.core.remote.files.countingRequestBody
import com.template.domain.network.model.NetworkState
import com.template.domain.network.model.NetworkTransport
import com.template.domain.network.port.NetworkPort
import com.template.domain.remote.port.AccessTokenPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4
import retrofit2.Response
import retrofit2.http.GET
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * On-device twin of the JVM RemoteHttpTest: same MockWebServer contract,
 * but running against the device's real OkHttp dispatcher threads, TLS
 * stack and loopback networking. This is where the `runBlocking(IO)`
 * bridges in the interceptors/authenticator can actually deadlock or
 * starve — behaviour the JVM suite cannot reproduce.
 *
 * The mock backend is test-only: MockWebServer binds an ephemeral
 * loopback port inside the instrumentation process. No production code,
 * no shipped fake server, no real backend.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class RemoteHttpDeviceTest {

    private interface TextApi {
        @GET("text")
        suspend fun text(): Response<ResponseBody>

        @GET("health")
        suspend fun healthRaw(): Response<ResponseBody>
    }

    private class FakeNetworkPort(var currentState: NetworkState) : NetworkPort {
        override val state: Flow<NetworkState> get() = flowOf(currentState)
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
        override fun verbose(tag: String, message: String, throwable: Throwable?) { entries += Entry("verbose", tag, message, throwable) }
        override fun debug(tag: String, message: String, throwable: Throwable?) { entries += Entry("debug", tag, message, throwable) }
        override fun info(tag: String, message: String, throwable: Throwable?) { entries += Entry("info", tag, message, throwable) }
        override fun warn(tag: String, message: String, throwable: Throwable?) { entries += Entry("warn", tag, message, throwable) }
        override fun error(tag: String, message: String, throwable: Throwable?) { entries += Entry("error", tag, message, throwable) }
    }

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
    fun healthAndText_roundTripOnDeviceLoopback() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"status":"ok","unknownFutureField":42}"""),
        )
        val result = remoteCall(endpoint = "health") { api().healthRaw().bodyOrThrow() }
        assertTrue("expected Success, was: $result", result is Result.Success)
        assertTrue((result as Result.Success).value.string().contains("\"status\":\"ok\""))
        assertEquals("/health", server.takeRequest().path)
    }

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
    fun bearerToken_attachedOnlyWhenPresent() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))

        val noToken = remoteCall { api().text().bodyOrThrow() }
        assertTrue(noToken is Result.Success)
        assertNull(server.takeRequest().getHeader("Authorization"))

        val withToken = remoteCall {
            api(tokens = FakeTokenPort("device-token-1")).text().bodyOrThrow()
        }
        assertTrue(withToken is Result.Success)
        assertEquals("Bearer device-token-1", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun unauthorized_refreshesOnceAndReplaysAllConcurrentCalls_onDeviceThreads() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.getHeader("Authorization") == "Bearer new") {
                    MockResponse().setResponseCode(200).setBody("ok")
                } else {
                    MockResponse().setResponseCode(401).setBody("unauthorized")
                }
        }
        val tokens = FakeTokenPort(token = "old", refreshedToken = "new", refreshDelayMs = 200)
        val testApi = api(tokens = tokens)

        val bodies = coroutineScope {
            (1..5).map {
                async(Dispatchers.IO) {
                    remoteCall(endpoint = "text") { testApi.text().bodyOrThrow() }
                }
            }.awaitAll()
        }

        assertTrue(bodies.all { it is Result.Success })
        assertEquals(1, tokens.refreshCalls.get())
        assertEquals(10, server.requestCount)
    }

    @Test
    fun unauthorized_refreshFails_surfacesTyped401() = runBlocking {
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
    fun authenticator_doesNotReplayOneShotBodies_butRefreshesToken() {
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
            .tag(BearerStamp::class.java, BearerStamp)
            .build()
        val response = okhttp3.Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(401)
            .message("Unauthorized")
            .body("no".toResponseBody("text/plain".toMediaType()))
            .build()

        val replay = TokenAuthenticator(
            tokens,
            RemoteConfig(baseUrl = server.url("/").toString()).trustedOrigin,
        ).authenticate(null, response)

        assertNull(replay)
        assertEquals(1, tokens.refreshCalls.get())
        assertEquals("new", tokens.token)
    }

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
    fun httpError_mapsToTypedNetworkWithPathOnlyEndpoint() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503).setBody("down"))
        val result = remoteCall { api().text().bodyOrThrow() }
        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_HTTP_503", error.code)
        assertTrue(error.isRetryable)
        assertEquals("/text", error.endpoint)
    }

    @Test
    fun slowServer_readTimeoutMapsToTypedNetworkFailure() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("slow")
                .setBodyDelay(3, java.util.concurrent.TimeUnit.SECONDS),
        )
        val slowApi = RetrofitFactory.create(
            config = RemoteConfig(
                baseUrl = server.url("/").toString(),
                connectTimeoutMs = 2_000,
                readTimeoutMs = 400,
                writeTimeoutMs = 2_000,
            ),
            networkPort = FakeNetworkPort(ONLINE),
            tokenPort = FakeTokenPort(null),
        ).api<TextApi>()

        val result = remoteCall(endpoint = "text") { slowApi.text().bodyOrThrow() }
        val error = (result as Result.Failure).error as AppError.Network
        assertTrue(
            "expected a retryable network error, was ${error.code}",
            error.isRetryable,
        )
    }

    @Test
    fun clientExecute_offlineThrowsIOExceptionWithoutSocket() {
        val client = RetrofitFactory.createOkHttpClient(
            config = config(),
            networkPort = FakeNetworkPort(NetworkState.OFFLINE),
            tokenPort = FakeTokenPort(null),
        )
        val request = Request.Builder().url(server.url("/text")).build()
        try {
            client.newCall(request).execute()
            throw AssertionError("offline must throw")
        } catch (expected: IOException) {
            assertEquals("Device is offline", expected.message)
        }
        assertEquals(0, server.requestCount)
    }

    private companion object {
        val ONLINE = NetworkState(
            isConnected = true,
            hasInternet = true,
            isMetered = false,
            transport = NetworkTransport.WIFI,
        )
    }
}
