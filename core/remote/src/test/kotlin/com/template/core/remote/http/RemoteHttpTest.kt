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
import okhttp3.MultipartBody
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
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Url
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

private interface TextApi {
    @GET("text")
    suspend fun text(): Response<ResponseBody>

    @GET("health")
    suspend fun healthRaw(): Response<ResponseBody>

    /** Absolute-URL call (the `@Url` shape `TemplateApi.downloadFile` uses). */
    @GET
    suspend fun textAt(@Url url: String): Response<ResponseBody>

    @GET("text")
    suspend fun textWithAuth(@Header("Authorization") authorization: String): Response<ResponseBody>
}

private interface UploadApi {
    @Multipart
    @POST("files")
    suspend fun upload(@Part file: MultipartBody.Part): Response<ResponseBody>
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

    @Test
    fun certificatePinsAreAppliedToTheirHost() {
        val pin = "sha256/" + "A".repeat(43) + "="
        val client = RetrofitFactory.createOkHttpClient(
            config = config().copy(certificatePins = listOf("api.example.com=$pin")),
            networkPort = FakeNetworkPort(ONLINE),
            tokenPort = FakeTokenPort(null),
        )

        val applied = client.certificatePinner.pins.single()
        assertEquals("api.example.com", applied.pattern)
        assertEquals(pin, applied.toString())
    }

    @Test
    fun refreshClientDoesNotFollowRedirects() {
        server.enqueue(MockResponse().setResponseCode(307).addHeader("Location", "/elsewhere"))
        val client = RetrofitFactory.createOkHttpClient(
            config = config(),
            networkPort = FakeNetworkPort(ONLINE),
            tokenPort = FakeTokenPort(null),
        ).withoutAuthenticator()

        client.newCall(Request.Builder().url(server.url("/auth/refresh")).build()).execute().use {
            assertEquals(307, it.code)
        }
        assertEquals(1, server.requestCount)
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
    fun concurrent401s_refreshFailure_isCoalescedSingleFlight() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(401).setBody("unauthorized")
        }
        val tokens = FakeTokenPort(token = "old", refreshedToken = null, refreshDelayMs = 150)
        val testApi = api(tokens = tokens)

        val results = coroutineScope {
            (1..5).map {
                async(Dispatchers.IO) {
                    remoteCall(endpoint = "text") { testApi.text().bodyOrThrow() }
                }
            }.awaitAll()
        }

        assertTrue(results.all { it is Result.Failure })
        assertEquals(
            "concurrent 401s must coalesce a failed refresh attempt",
            1,
            tokens.refreshCalls.get(),
        )
        assertEquals(5, server.requestCount)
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
            .body(bodyOf("no"))
            .build()

        val replay = TokenAuthenticator(tokens, config().trustedOrigin).authenticate(null, response)

        assertNull(replay)
        assertEquals(1, tokens.refreshCalls.get())
        assertEquals("new", tokens.token)
    }

    @Test
    fun authenticator_doesNotReplayMultipartWrappedOneShotBody_butRefreshesToken() {
        // OkHttp's MultipartBody does not propagate isOneShot from its parts
        // (verified against okhttp-4.12.0) — the authenticator must look
        // inside the multipart body itself.
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addPart(
                MultipartBody.Part.createFormData(
                    "file",
                    "report.bin",
                    countingRequestBody(
                        input = ByteArrayInputStream(byteArrayOf(1, 2, 3)),
                        mediaType = "text/plain",
                        contentLength = 3,
                    ),
                ),
            )
            .build()
        assertFalse("OkHttp itself reports multipart as replayable", multipart.isOneShot())
        val tokens = FakeTokenPort(token = "old", refreshedToken = "new")
        val request = Request.Builder()
            .url(server.url("/files"))
            .post(multipart)
            .header("Authorization", "Bearer old")
.tag(BearerStamp::class.java, BearerStamp)
            .build()
        val response = okhttp3.Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(401)
            .message("Unauthorized")
            .body(bodyOf("no"))
            .build()

        val replay = TokenAuthenticator(tokens, config().trustedOrigin).authenticate(null, response)

        assertNull(replay)
        assertEquals(1, tokens.refreshCalls.get())
        assertEquals("new", tokens.token)
    }

    @Test
    fun multipartOneShotUpload_401SurfacesWithoutReplay_butRetryWithFreshStreamSucceeds() = runBlocking {
        // End-to-end through Retrofit: the @Multipart call wraps the one-shot
        // part in a real MultipartBody, which is what the authenticator sees.
        server.enqueue(MockResponse().setResponseCode(401).setBody("nope"))
        val tokens = FakeTokenPort(token = "old", refreshedToken = "new")
        val uploadApi = RetrofitFactory.create(
            config = config(),
            networkPort = FakeNetworkPort(ONLINE),
            tokenPort = tokens,
        ).api<UploadApi>()

        val result = remoteCall(endpoint = "files") {
            uploadApi.upload(
                MultipartBody.Part.createFormData(
                    "file",
                    "report.bin",
                    countingRequestBody(
                        input = ByteArrayInputStream("hello".toByteArray()),
                        mediaType = "text/plain",
                        contentLength = 5,
                    ),
                ),
            ).bodyOrThrow()
        }

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_HTTP_401", error.code)
        assertEquals("one-shot upload must never be replayed", 1, server.requestCount)
        assertEquals("401 on one-shot still refreshes the stored token for retry", 1, tokens.refreshCalls.get())

        // Documented recovery path: caller retries with a fresh stream — must
        // carry the refreshed token and succeed, NOT 401 again on "old".
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        val retryResponse = uploadApi.upload(
            MultipartBody.Part.createFormData(
                "file",
                "report.bin",
                countingRequestBody(
                    input = ByteArrayInputStream("hello".toByteArray()),
                    mediaType = "text/plain",
                    contentLength = 5,
                ),
            ),
        )
        assertTrue("fresh-stream retry must succeed after refresh", retryResponse.isSuccessful)
        assertEquals(1, tokens.refreshCalls.get())
        assertEquals("2 requests total: original 401 + retry (never an auth replay)", 2, server.requestCount)
        val first = server.takeRequest()
        val second = server.takeRequest()
        assertEquals("Bearer old", first.getHeader("Authorization"))
        assertEquals("Bearer new", second.getHeader("Authorization"))
        assertTrue("retry must send a full fresh body", second.body.readUtf8().contains("hello"))
    }

    @Test
    fun multipartOneShotUpload_redirectIsNotReplayed() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path == "/files") {
                    MockResponse().setResponseCode(307)
                        .addHeader("Location", server.url("/redirected").toString())
                } else {
                    MockResponse().setResponseCode(200).setBody("replayed")
                }
        }
        val client = RetrofitFactory.createOkHttpClient(
            config = config(),
            networkPort = FakeNetworkPort(ONLINE),
            tokenPort = FakeTokenPort(null),
        )
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addPart(
                MultipartBody.Part.createFormData(
                    "file",
                    "report.bin",
                    countingRequestBody(
                        input = ByteArrayInputStream("hello".toByteArray()),
                        mediaType = "text/plain",
                        contentLength = 5,
                    ),
                ),
            )
            .build()
        val request = Request.Builder().url(server.url("/files")).post(multipart).build()

        client.newCall(request).execute().use { response ->
            assertEquals("one-shot redirect must surface instead of replaying", 307, response.code)
        }
        assertEquals("redirect target must never receive the consumed stream", 1, server.requestCount)
    }

    @Test
    fun uploadClient_redirect3xx_surfacesTypedFailureWithoutFollowing() = runBlocking {
        // Uploads run on the no-redirect client: every 3xx surfaces as a
        // typed failure after exactly one request. 301/302/303 would
        // otherwise convert the POST to a GET follow-up without consulting
        // body one-shot; 307/308 are only stopped by the one-shot wrapper.
        val client = RetrofitFactory.createOkHttpClient(
            config = config(),
            networkPort = FakeNetworkPort(ONLINE),
            tokenPort = FakeTokenPort(null),
        )
        val uploadApi = RetrofitFactory.create(
            config = config(),
            client = client.withRedirectsDisabled(),
        ).api<UploadApi>()

        for (code in listOf(301, 302, 303, 307, 308)) {
            server.enqueue(
                MockResponse().setResponseCode(code)
                    .addHeader("Location", server.url("/followed").toString()),
            )
            val before = server.requestCount

            val result = remoteCall(endpoint = "files") {
                uploadApi.upload(
                    MultipartBody.Part.createFormData(
                        "file",
                        "report.bin",
                        countingRequestBody(
                            input = ByteArrayInputStream("hello".toByteArray()),
                            mediaType = "text/plain",
                            contentLength = 5,
                        ),
                    ),
                ).bodyOrThrow()
            }

            val error = (result as Result.Failure).error as AppError.Network
            assertEquals("ERR_HTTP_$code", error.code)
            assertEquals(code, error.httpStatus)
            assertEquals("redirect $code must not be followed", before + 1, server.requestCount)
        }
    }

    @Test
    fun defaultClient_getRedirect_isFollowed() = runBlocking {
        // Ordinary GET/download calls keep the redirect-following client.
        server.enqueue(
            MockResponse().setResponseCode(302)
                .addHeader("Location", server.url("/text").toString()),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))

        val result = remoteCall {
            api().textAt(server.url("/old").toString()).bodyOrThrow()
        }

        assertTrue(result is Result.Success)
        assertEquals("ok", (result as Result.Success).value.string())
        assertEquals("ordinary GET redirects still work", 2, server.requestCount)
    }

    @Test
    fun defaultClient_post302_followsAsGet_oneShotWrapperAloneDoesNotPrevent() = runBlocking {
        // Characterization test documenting why uploads need the no-redirect
        // client: on the default (redirect-following) client a 302 converts
        // the POST to a bodyless GET follow-up that never consults body
        // one-shot — the OneShotBodyInterceptor wrapper cannot prevent it.
        server.enqueue(
            MockResponse().setResponseCode(302)
                .addHeader("Location", server.url("/followed").toString()),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("followed"))
        val uploadApi = RetrofitFactory.create(
            config = config(),
            networkPort = FakeNetworkPort(ONLINE),
            tokenPort = FakeTokenPort(null),
        ).api<UploadApi>()

        val result = remoteCall(endpoint = "files") {
            uploadApi.upload(
                MultipartBody.Part.createFormData(
                    "file",
                    "report.bin",
                    countingRequestBody(
                        input = ByteArrayInputStream("hello".toByteArray()),
                        mediaType = "text/plain",
                        contentLength = 5,
                    ),
                ),
            ).bodyOrThrow()
        }

        assertTrue("302 POST is followed as GET on the default client", result is Result.Success)
        assertEquals(2, server.requestCount)
        server.takeRequest() // the original POST
        val followUp = server.takeRequest()
        assertEquals("GET", followUp.method)
        assertEquals("/followed", followUp.path)
    }

    @Test
    fun authenticator_surfaces401_forNonBearerExplicitHeader() {
        // Explicit credentials always win: a Basic header must never be
        // replaced by a refreshed Bearer token.
        val tokens = FakeTokenPort(token = "old", refreshedToken = "new")
        val request = Request.Builder()
            .url(server.url("/text"))
            .header("Authorization", "Basic dXNlcjpwdy==")
            .build()
        val response = okhttp3.Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(401)
            .message("Unauthorized")
            .body(bodyOf("no"))
            .build()

        val replay = TokenAuthenticator(tokens, config().trustedOrigin).authenticate(null, response)

        assertNull(replay)
        assertEquals(0, tokens.refreshCalls.get())
    }

    @Test
    fun authenticator_surfaces401_forBlankBearerHeader() {
        // OkHttp trims header values, so a blank "Bearer " arrives as
        // "Bearer" — still explicit credentials, never a refresh trigger.
        val tokens = FakeTokenPort(token = "old", refreshedToken = "new")
        val request = Request.Builder()
            .url(server.url("/text"))
            .header("Authorization", "Bearer ")
            .build()
        assertEquals("Bearer", request.header("Authorization"))
        val response = okhttp3.Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(401)
            .message("Unauthorized")
            .body(bodyOf("no"))
            .build()

        val replay = TokenAuthenticator(tokens, config().trustedOrigin).authenticate(null, response)

        assertNull(replay)
        assertEquals(0, tokens.refreshCalls.get())
    }

    @Test
    fun basicAuth_401_endToEnd_surfacesWithoutRefreshOrReplay() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("nope"))
        val tokens = FakeTokenPort(token = "old", refreshedToken = "new")

        val result = remoteCall(endpoint = "text") {
            api(tokens = tokens)
                .textWithAuth("Basic dXNlcjpwdy==")
                .bodyOrThrow()
        }

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_HTTP_401", error.code)
        assertEquals(0, tokens.refreshCalls.get())
        assertEquals("explicit credentials are never replayed", 1, server.requestCount)
        assertEquals("Basic dXNlcjpwdy==", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun foreignAbsoluteUrl_getsNoTokenAndCausesNoRefresh() = runBlocking {
        val foreign = MockWebServer().apply { start() }
        try {
            foreign.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            foreign.enqueue(MockResponse().setResponseCode(401).setBody("nope"))
            val tokens = FakeTokenPort(token = "secret-token", refreshedToken = "new-token")
            val testApi = api(tokens = tokens)

            // Foreign host: the bearer token is not attached at all.
            val anon = remoteCall {
                testApi.textAt(foreign.url("/text").toString()).bodyOrThrow()
            }
            assertTrue(anon is Result.Success)
            assertNull(foreign.takeRequest().getHeader("Authorization"))

            // A foreign 401 never triggers a refresh or a token-bearing replay.
            val denied = remoteCall {
                testApi.textAt(foreign.url("/text").toString()).bodyOrThrow()
            }
            val error = (denied as Result.Failure).error as AppError.Network
            assertEquals("ERR_HTTP_401", error.code)
            assertEquals(0, tokens.refreshCalls.get())
            assertNull(foreign.takeRequest().getHeader("Authorization"))
            assertEquals(2, foreign.requestCount)
        } finally {
            foreign.shutdown()
        }
    }

    @Test
    fun sameOriginAbsoluteUrl_stillAttachesTokenAndRefreshes() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.getHeader("Authorization") == "Bearer new") {
                    MockResponse().setResponseCode(200).setBody("ok")
                } else {
                    MockResponse().setResponseCode(401).setBody("unauthorized")
                }
        }
        val tokens = FakeTokenPort(token = "old", refreshedToken = "new")

        // Absolute @Url pointing at the trusted origin itself must behave
        // exactly like a relative call.
        val result = remoteCall {
            api(tokens = tokens).textAt(server.url("/text").toString()).bodyOrThrow()
        }

        assertTrue(result is Result.Success)
        assertEquals(1, tokens.refreshCalls.get())
        assertEquals("Bearer old", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer new", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun explicitAuthorizationHeader_isPreservedOverTokenPort() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))

        val result = remoteCall {
            api(tokens = FakeTokenPort("port-token"))
                .textWithAuth("Bearer explicit-token")
                .bodyOrThrow()
        }

        assertTrue(result is Result.Success)
        assertEquals("Bearer explicit-token", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun redirect_then401_refreshesOnceAndSucceeds() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path == "/old") {
                    MockResponse().setResponseCode(302)
                        .addHeader("Location", server.url("/text").toString())
                } else if (request.getHeader("Authorization") == "Bearer new") {
                    MockResponse().setResponseCode(200).setBody("ok")
                } else {
                    MockResponse().setResponseCode(401).setBody("unauthorized")
                }
        }
        val tokens = FakeTokenPort(token = "old", refreshedToken = "new")

        // 302 -> 401: the redirect is not an auth replay, so the first 401
        // after it still gets exactly one refresh attempt.
        val result = remoteCall(endpoint = "old") {
            api(tokens = tokens).textAt(server.url("/old").toString()).bodyOrThrow()
        }

        assertTrue(result is Result.Success)
        assertEquals("ok", (result as Result.Success).value.string())
        assertEquals(1, tokens.refreshCalls.get())
        assertEquals(3, server.requestCount)
    }

    @Test
    fun repeated401_afterRefresh_surfacesWithoutLooping() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(401).setBody("unauthorized")
        }
        val tokens = FakeTokenPort(token = "old", refreshedToken = "new")

        val result = remoteCall(endpoint = "text") {
            api(tokens = tokens).text().bodyOrThrow()
        }

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_HTTP_401", error.code)
        assertEquals("exactly one refresh for the whole chain", 1, tokens.refreshCalls.get())
        assertEquals("original call + one replay, then stop", 2, server.requestCount)
    }

    @Test
    fun crossOriginRedirect_401NeverRefreshesNorLeaksToken() = runBlocking {
        val foreign = MockWebServer().apply { start() }
        try {
            foreign.enqueue(MockResponse().setResponseCode(401).setBody("foreign-nope"))
            server.enqueue(
                MockResponse().setResponseCode(302)
                    .addHeader("Location", foreign.url("/text").toString()),
            )
            val tokens = FakeTokenPort(token = "old", refreshedToken = "new")

            val result = remoteCall(endpoint = "text") {
                api(tokens = tokens).text().bodyOrThrow()
            }

            val error = (result as Result.Failure).error as AppError.Network
            assertEquals("ERR_HTTP_401", error.code)
            assertEquals(0, tokens.refreshCalls.get())
            // OkHttp strips Authorization on the cross-origin redirect, and
            // the authenticator must not re-attach a refreshed token to the
            // foreign request either.
            assertNull(foreign.takeRequest().getHeader("Authorization"))
            assertEquals(1, foreign.requestCount)
        } finally {
            foreign.shutdown()
        }
    }

    @Test
    fun config_derivesTrustedOriginWithEffectivePort() {
        assertEquals(
            "https://api.example.com:443",
            RemoteConfig(baseUrl = "https://api.example.com/").trustedOrigin,
        )
        assertEquals(
            "http://localhost:8080",
            RemoteConfig(baseUrl = "http://localhost:8080/api/").trustedOrigin,
        )
        // Host/scheme normalisation matches HttpUrl's own canonical form.
        assertEquals(
            "https://example.com:8443",
            RemoteConfig(baseUrl = "https://Example.COM:8443/").trustedOrigin,
        )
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

    @Test
    fun explicitBearerHeader_surfaces401WithoutRefresh() = runBlocking {
        // Pass-30 contract: a caller-set Authorization header (no
        // BearerStamp from AuthInterceptor) is explicit credentials —
        // the authenticator must surface the 401 untouched instead of
        // swapping in the stored/refreshed token, whatever the scheme
        // casing. Lowercase parsing of OUR stamped header is covered
        // by the stamped direct-authenticator tests above.
        server.enqueue(MockResponse().setResponseCode(401).setBody("expired"))
        val tokens = FakeTokenPort(token = "oldtok", refreshedToken = "newtok")

        val result = remoteCall { api(tokens = tokens).textWithAuth("bearer oldtok").bodyOrThrow() }

        assertTrue(result is Result.Failure)
        assertEquals(0, tokens.refreshCalls.get())
        assertEquals("bearer oldtok", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun wedgedRefresh_timesOutAndSurfaces401InsteadOfHanging() {
        val wedged = object : AccessTokenPort {
            override suspend fun accessToken(): String? = "oldtok"
            override suspend fun refreshAccessToken(): String? {
                delay(Long.MAX_VALUE / 4)
                return "newtok"
            }
        }
        val authenticator = TokenAuthenticator(
            tokenPort = wedged,
            trustedOrigin = config().trustedOrigin,
            refreshTimeoutMs = 150,
        )
        val request = Request.Builder()
            .url(server.url("/text"))
            .header("Authorization", "Bearer oldtok")
.tag(BearerStamp::class.java, BearerStamp)
            .build()
        val response = okhttp3.Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(401)
            .message("Unauthorized")
            .build()
        val startedNs = System.nanoTime()
        val replay = authenticator.authenticate(null, response)
        val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000
        assertNull(replay)
        assertTrue("wedged refresh must time out quickly, took ${elapsedMs}ms", elapsedMs < 5_000)
    }

    @Test
    fun oversizedErrorBody_isCappedBeforeRetrofitBuffersIt() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(500).setBody("x".repeat(100_000)),
        )
        val response = api().text()
        assertFalse(response.isSuccessful)
        val buffered = response.errorBody()!!.string()
        assertEquals(ERROR_BODY_CAP_BYTES.toInt(), buffered.length)
    }

    @Test
    fun authInterceptor_throwingAccessToken_degradesToAnonymous() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        val throwing = object : AccessTokenPort {
            override suspend fun accessToken(): String? = throw RuntimeException("store boom")
            override suspend fun refreshAccessToken(): String? = null
        }
        val textApi = RetrofitFactory.create(
            config = config(),
            networkPort = FakeNetworkPort(
                NetworkState(isConnected = true, hasInternet = true, isMetered = false, transport = NetworkTransport.WIFI),
            ),
            tokenPort = throwing,
        ).api<TextApi>()
        val response = textApi.text()
        assertTrue(response.isSuccessful)
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun tokenAuthenticator_throwingRefresh_coalescesConcurrent401sAndSurfaces401() = runBlocking {
        val refreshAttempts = AtomicInteger(0)
        val throwing = object : AccessTokenPort {
            override suspend fun accessToken(): String? = "oldtok"
            override suspend fun refreshAccessToken(): String? {
                refreshAttempts.incrementAndGet()
                throw RuntimeException("refresh boom")
            }
        }
        val authenticator = TokenAuthenticator(
            tokenPort = throwing,
            trustedOrigin = config().trustedOrigin,
        )
        fun unauthorizedResponse(): okhttp3.Response {
            val request = Request.Builder()
                .url(server.url("/text"))
                .header("Authorization", "Bearer oldtok")
                .tag(BearerStamp::class.java, BearerStamp)
                .build()
            return okhttp3.Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(401)
                .message("Unauthorized")
                .build()
        }

        val first = authenticator.authenticate(null, unauthorizedResponse())
        val second = authenticator.authenticate(null, unauthorizedResponse())

        assertNull(first)
        assertNull(second)
        assertEquals("throwing refresh should be coalesced for the burst", 1, refreshAttempts.get())
    }

    @Test
    fun emptyErrorBody_isLeftUnwrappedWithZeroContentLength() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody(""))
        val response = api().text()
        assertFalse(response.isSuccessful)
        assertEquals(0L, response.errorBody()!!.contentLength())
    }
}
