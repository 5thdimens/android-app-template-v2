package com.template.data.remote

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.remote.RemoteConfig
import com.template.core.remote.http.RetrofitFactory
import com.template.core.remote.http.api
import com.template.core.remote.http.bodyOrThrow
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import com.template.domain.network.model.NetworkState
import com.template.domain.network.model.NetworkTransport
import com.template.domain.network.port.NetworkPort
import com.template.domain.remote.port.NoOpAccessTokenPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.time.Instant

private class FakeNetworkPort(initialState: NetworkState) : NetworkPort {
    private val snapshot: NetworkState = initialState
    override val state: Flow<NetworkState> = flowOf(snapshot)
    override suspend fun current(): NetworkState = snapshot
    override fun openNetworkSettings() = Unit
}

private class FakeFileStore(
    var uploadBytes: ByteArray = "hello".toByteArray(),
    var openFailure: AppResult<InputStream>? = null,
) : FileStorePort {
    var savedBytes: ByteArray? = null
    var openedRef: String? = null

    override suspend fun openReadStream(ref: String): AppResult<InputStream> {
        openedRef = ref
        openFailure?.let { return it }
        return Result.Success(ByteArrayInputStream(uploadBytes))
    }

    override suspend fun saveStreamToTemp(input: InputStream, maxBytes: Long): AppResult<StoredBlob> {
        val bytes = input.readBytes()
        if (bytes.size > maxBytes) {
            return Result.Failure(
                AppError.Business(
                    code = "ERR_FILE_TOO_LARGE",
                    message = "File exceeds size cap",
                    userFacingKey = "media_error_too_large",
                ),
            )
        }
        savedBytes = bytes
        return Result.Success(
            StoredBlob(
                ref = "private://tmp/blob_${bytes.size}.bin",
                mimeType = "application/octet-stream",
                sizeBytes = bytes.size.toLong(),
            ),
        )
    }

    override suspend fun saveImageStream(input: InputStream, mimeType: String?, maxBytes: Long): AppResult<StoredFile> =
        throw UnsupportedOperationException()

    override suspend fun saveSurveyImageStream(input: InputStream, mimeType: String?, maxBytes: Long): AppResult<StoredFile> =
        throw UnsupportedOperationException()

    override suspend fun createTempFile(): AppResult<String> = throw UnsupportedOperationException()
    override suspend fun promoteTempFile(tempRef: String, mimeType: String): AppResult<StoredFile> =
        throw UnsupportedOperationException()

    override suspend fun promoteTempBlob(tempRef: String, mimeType: String): AppResult<StoredBlob> =
        throw UnsupportedOperationException()

    override suspend fun delete(ref: String): AppResult<Unit> = Result.Success(Unit)
    override suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit> = Result.Success(Unit)
    override suspend fun listMediaRefs(): AppResult<List<String>> = Result.Success(emptyList())
}

private val ONLINE = NetworkState(
    isConnected = true,
    hasInternet = true,
    isMetered = false,
    transport = NetworkTransport.WIFI,
)

class RemoteFileRepositoryTest {

    private lateinit var server: MockWebServer
    private lateinit var store: FakeFileStore
    private lateinit var repository: RemoteFileRepository
    private lateinit var api: TemplateApi

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        store = FakeFileStore()
        val retrofit = RetrofitFactory.create(
            config = RemoteConfig(baseUrl = server.url("/").toString()),
            networkPort = FakeNetworkPort(ONLINE),
            tokenPort = NoOpAccessTokenPort,
        )
        api = retrofit.api()
        repository = RemoteFileRepository(api = api, fileStore = store)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun health_parsesBodyIgnoringUnknownFields() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"status":"up","version":3}"""),
        )

        val health = api.health().bodyOrThrow()

        assertEquals("up", health.status)
    }

    @Test
    fun upload_sendsMultipartWithFieldsFileAndProgress() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(201)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """{"id":"f1","name":"report.bin","sizeBytes":5,""" +
                        """"mimeType":"text/plain","downloadUrl":"https://example.invalid/files/f1"}""",
                ),
        )
        val progress = mutableListOf<Pair<Long, Long>>()

        val result = repository.upload(
            ref = "/data/user/0/app/files/report.bin",
            mimeType = "text/plain",
            sizeBytes = 5,
            fields = mapOf("owner" to "field-7"),
        ) { sent, total -> progress += sent to total }

        val info = (result as Result.Success).value
        assertEquals("f1", info.id)
        assertEquals("report.bin", info.name)
        assertEquals(5L, info.sizeBytes)
        assertEquals("text/plain", info.mimeType)
        assertEquals("https://example.invalid/files/f1", info.downloadUrl)
        assertEquals("/data/user/0/app/files/report.bin", store.openedRef)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/files", request.path)
        val wire = request.body.readUtf8()
        assertTrue(wire.contains("field-7"))
        assertTrue(wire.contains("hello"))
        assertTrue(wire.contains("report.bin"))
        assertEquals(5L, progress.last().first)
        assertEquals(5L, progress.last().second)
    }

    @Test
    fun upload_openFailure_neverTouchesServer() = runBlocking {
        store.openFailure = Result.Failure(
            AppError.System(
                code = "ERR_FILE_IO_FAILED",
                message = "IllegalStateException",
                subsystem = AppError.Subsystem.FILES,
            ),
        )

        val result = repository.upload(ref = "missing", mimeType = "text/plain", sizeBytes = 5)

        assertTrue(result is Result.Failure)
        assertEquals("ERR_FILE_IO_FAILED", (result as Result.Failure).error.code)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun upload_httpError_surfacesServerCodeWithoutMessageLeak() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(503)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"code":"UPSTREAM_UNAVAILABLE","message":"secret /data/path"}"""),
        )

        val result = repository.upload(
            ref = "/files/report.bin",
            mimeType = "text/plain",
            sizeBytes = 5,
        )

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_HTTP_503", error.code)
        assertTrue(error.isRetryable)
        assertEquals("UPSTREAM_UNAVAILABLE", error.metadata["server_code"])
        assertFalse(error.message.contains("secret"))
        assertFalse(error.message.contains("/data/"))
    }

    @Test
    fun download_successStreamsToTempWithProgress() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/octet-stream")
                .setBody("downloaded"),
        )
        val progress = mutableListOf<Pair<Long, Long?>>()

        val result = repository.download(
            url = server.url("/files/f1").toString(),
        ) { received, total -> progress += received to total }

        val blob = (result as Result.Success).value
        assertEquals(10L, blob.sizeBytes)
        assertEquals("downloaded", store.savedBytes?.decodeToString())
        assertEquals(10L, progress.last().first)
        assertEquals(10L, progress.last().second)
    }

    @Test
    fun download_notFound_mapsServerCode() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(404)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"code":"FILE_NOT_FOUND","message":"gone"}"""),
        )

        val result = repository.download(url = server.url("/files/missing").toString())

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_HTTP_404", error.code)
        assertFalse(error.isRetryable)
        assertEquals("FILE_NOT_FOUND", error.metadata["server_code"])
        assertEquals("/files/missing", error.endpoint)
        assertEquals(null, store.savedBytes)
    }

    @Test
    fun download_overCap_surfacesStoreFailure() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("0123456789"))

        val result = repository.download(
            url = server.url("/files/big").toString(),
            maxBytes = 4,
        )

        assertTrue(result is Result.Failure)
        assertEquals("ERR_FILE_TOO_LARGE", (result as Result.Failure).error.code)
    }

    @Test
    fun download_blankUrl_failsWithoutServerCall() = runBlocking {
        val result = repository.download(url = " ")

        assertTrue(result is Result.Failure)
        assertEquals(
            "ERR_NETWORK_REQUEST",
            ((result as Result.Failure).error as AppError.Network).code,
        )
        assertEquals(0, server.requestCount)
    }
}
