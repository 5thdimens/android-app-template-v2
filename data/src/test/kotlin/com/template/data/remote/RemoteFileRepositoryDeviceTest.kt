package com.template.data.remote

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.template.core.files.AppFileStore
import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.Result
import com.template.core.remote.RemoteConfig
import com.template.core.remote.http.RetrofitFactory
import com.template.core.remote.http.api
import com.template.core.remote.http.withRedirectsDisabled
import com.template.domain.network.model.NetworkState
import com.template.domain.network.model.NetworkTransport
import com.template.domain.network.port.NetworkPort
import com.template.domain.remote.port.AccessTokenPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Collections

/**
 * On-device end-to-end for remote file transfer: [RemoteFileRepository]
 * over the real `:core:remote` client + real [AppFileStore], against a
 * loopback MockWebServer acting as the (currently nonexistent) backend.
 * Covers upload multipart integrity, download→private-temp→promote,
 * oversized/cancelled cleanup, offline fail-fast and server error-code
 * surfacing without message leakage.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class RemoteFileRepositoryDeviceTest {

    private class FakeNetworkPort(var currentState: NetworkState) : NetworkPort {
        override val state: Flow<NetworkState> get() = flowOf(currentState)
        override suspend fun current(): NetworkState = currentState
        override fun openNetworkSettings() = Unit
    }

    private object NoToken : AccessTokenPort {
        override suspend fun accessToken(): String? = null
        override suspend fun refreshAccessToken(): String? = null
    }

    private lateinit var context: Context
    private lateinit var store: AppFileStore
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        store = AppFileStore(context)
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        server.shutdown()
        for (dir in listOf("media", "tmp", "survey")) {
            File(context.filesDir, dir).listFiles()?.forEach { it.delete() }
        }
    }

    private fun repository(network: NetworkPort = onlinePort()): RemoteFileRepository {
        val config = RemoteConfig(baseUrl = server.url("/").toString())
        val client = RetrofitFactory.createOkHttpClient(
            config = config,
            networkPort = network,
            tokenPort = NoToken,
        )
        // Same wiring as :app: downloads follow redirects, uploads run on
        // the no-redirect view of the shared client.
        val api = RetrofitFactory.create(config = config, client = client).api<TemplateApi>()
        val uploadApi = RetrofitFactory.create(
            config = config,
            client = client.withRedirectsDisabled(),
        ).api<TemplateUploadApi>()
        return RemoteFileRepository(api = api, uploadApi = uploadApi, fileStore = store)
    }

    private fun onlinePort() = FakeNetworkPort(
        NetworkState(
            isConnected = true,
            hasInternet = true,
            isMetered = false,
            transport = NetworkTransport.WIFI,
        ),
    )

    private fun pngBytes(): ByteArray {
        val bitmap = Bitmap.createBitmap(16, 12, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun tempFileCount(): Int =
        File(context.filesDir, "tmp").listFiles()?.size ?: 0

    @Test
    fun upload_sendsMultipartFieldsAndBytes_andReturnsServerInfo() = runBlocking {
        val payload = pngBytes()
        val stored = (store.saveImageStream(
            ByteArrayInputStream(payload), "image/png",
        ) as Result.Success).value

        val receivedBodies = Collections.synchronizedList(mutableListOf<String>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                receivedBodies += request.body.readUtf8()
                val downloadUrl = server.url("/files/srv-1").toString()
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(
                        """{"id":"srv-1","name":"photo.png","sizeBytes":${payload.size},""" +
                            """"mimeType":"image/png","downloadUrl":"$downloadUrl"}""",
                    )
            }
        }

        val progress = Collections.synchronizedList(mutableListOf<Pair<Long, Long>>())
        val result = repository().upload(
            ref = stored.ref,
            mimeType = stored.mimeType,
            sizeBytes = stored.sizeBytes,
            fields = mapOf("owner" to "field-7"),
        ) { sent, total -> progress += sent to total }

        val info = (result as Result.Success).value
        assertEquals("srv-1", info.id)
        assertEquals("photo.png", info.name)
        assertEquals(payload.size.toLong(), info.sizeBytes)
        assertTrue(info.downloadUrl!!.contains("/files/srv-1"))

        val body = receivedBodies.single()
        assertTrue("owner field missing: $body", body.contains("field-7"))
        assertTrue("filename missing: $body", body.contains("photo.png") || body.contains(File(stored.ref).name))
        // Source file untouched by upload.
        assertTrue(File(stored.ref).exists())
        assertEquals(payload.size.toLong(), File(stored.ref).length())
        // Progress monotonic, ending at the full size.
        assertTrue(progress.isNotEmpty())
        assertEquals(payload.size.toLong(), progress.last().first)
        assertEquals(payload.size.toLong(), progress.last().second)
        assertTrue(progress.zipWithNext().all { (a, b) -> b.first >= a.first })
    }

    @Test
    fun download_streamsToPrivateTemp_thenPromotesWithMatchingSha() = runBlocking {
        val payload = ByteArray(4_096) { (it % 251).toByte() }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(200).setBody(payloadString(payload))
        }

        val progress = Collections.synchronizedList(mutableListOf<Pair<Long, Long?>>())
        val result = repository().download(
            url = server.url("/files/srv-1").toString(),
            maxBytes = 1_000_000,
        ) { received, total -> progress += received to total }

        val blob = (result as Result.Success).value
        assertTrue("blob must land in private tmp", blob.ref.contains("/tmp/"))
        assertEquals(payload.size.toLong(), blob.sizeBytes)
        val expectedSha = MessageDigest.getInstance("SHA-256")
            .digest(payload).joinToString("") { "%02x".format(it) }
        assertEquals(expectedSha, blob.sha256)

        val roundTrip = store.openReadStream(blob.ref)
        val bytes = (roundTrip as Result.Success).value.use { it.readBytes() }
        assertTrue(payload.contentEquals(bytes))
        assertTrue(progress.isNotEmpty())
        assertEquals(payload.size.toLong(), progress.last().first)

        val promoted = store.promoteTempBlob(
            blob.ref,
            "application/octet-stream",
            maxBytes = 1_000_000,
        )
        val stored = (promoted as Result.Success).value
        assertTrue(stored.ref.contains("/media/"))
        assertTrue(File(stored.ref).exists())
    }

    @Test
    fun download_overCap_failsTypedAndLeavesNoTempFile() = runBlocking {
        val payload = ByteArray(1_000) { 0x41 }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(200).setBody(payloadString(payload))
        }
        val before = tempFileCount()

        val result = repository().download(
            url = server.url("/files/big").toString(),
            maxBytes = 16,
        )

        assertTrue(result is Result.Failure)
        assertEquals(before, tempFileCount())
    }

    @Test
    fun download_cancelledMidFlight_leavesNoTempFile() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(200).setBody("slow-body")
                    .setBodyDelay(10, java.util.concurrent.TimeUnit.SECONDS)
        }
        val before = tempFileCount()

        coroutineScope {
            val deferred = async {
                repository().download(server.url("/files/slow").toString(), maxBytes = 1_000_000)
            }
            delay(300)
            deferred.cancel()
            try {
                deferred.await()
                fail("cancellation must propagate")
            } catch (expected: CancellationException) {
                // expected
            }
        }
        assertEquals(before, tempFileCount())
    }

    @Test
    fun download_offline_failsFastAndServerSeesNothing() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        val result = repository(network = FakeNetworkPort(NetworkState.OFFLINE))
            .download(server.url("/files/srv-1").toString())

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_NETWORK_OFFLINE", error.code)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun download_httpError_surfacesServerCodeWithoutMessageLeak() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(429)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"code":"RATE_LIMITED","message":"user secret leak"}""")
        }

        val result = repository().download(server.url("/files/srv-1").toString())

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals(429, error.httpStatus)
        assertTrue(error.isRetryable)
        assertEquals("RATE_LIMITED", error.metadata["server_code"])
        assertFalse("server message must never leak: ${error.message}", error.message.contains("secret"))
        assertFalse(error.endpoint?.contains("secret") == true)
    }

    @Test
    fun upload_missingRef_failsTypedAndServerSeesNothing() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        val result = repository().upload(
            ref = "/nope/missing.bin",
            mimeType = "application/octet-stream",
            sizeBytes = 3,
        )
        assertTrue(result is Result.Failure)
        assertEquals(0, server.requestCount)
    }

    private fun payloadString(payload: ByteArray): okio.Buffer {
        val buffer = okio.Buffer()
        buffer.write(payload)
        return buffer
    }
}
