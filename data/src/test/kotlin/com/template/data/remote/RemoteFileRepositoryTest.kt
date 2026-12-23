package com.template.data.remote

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.remote.RemoteConfig
import com.template.core.remote.http.RetrofitFactory
import com.template.core.remote.http.api
import com.template.core.remote.http.bodyOrThrow
import com.template.core.remote.http.withRedirectsDisabled
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import com.template.domain.network.model.NetworkState
import com.template.domain.network.model.NetworkTransport
import com.template.domain.network.port.NetworkPort
import com.template.domain.remote.port.NoOpAccessTokenPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response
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
    var uploadStream: InputStream? = null
    var onSaved: (() -> Unit)? = null
    val deletedRefs = mutableListOf<String>()

    override suspend fun openReadStream(ref: String): AppResult<InputStream> {
        openedRef = ref
        openFailure?.let { return it }
        return Result.Success(uploadStream ?: ByteArrayInputStream(uploadBytes))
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
        val blob = StoredBlob(
            ref = "private://tmp/blob_${bytes.size}.bin",
            mimeType = "application/octet-stream",
            sizeBytes = bytes.size.toLong(),
        )
        onSaved?.invoke()
        return Result.Success(blob)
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

    override suspend fun delete(ref: String): AppResult<Unit> {
        deletedRefs += ref
        return Result.Success(Unit)
    }
    override suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit> = Result.Success(Unit)
    override suspend fun listMediaRefs(): AppResult<List<String>> = Result.Success(emptyList())
}

private class CloseThrowingInputStream(
    bytes: ByteArray = "hello".toByteArray(),
    private val failure: Throwable = java.io.IOException("input close failed"),
) : ByteArrayInputStream(bytes) {
    var closed: Boolean = false
        private set

    override fun close() {
        closed = true
        throw failure
    }
}

private val ONLINE = NetworkState(
    isConnected = true,
    hasInternet = true,
    isMetered = false,
    transport = NetworkTransport.WIFI,
)

/**
 * Error body that records how many bytes were pulled through [source] and
 * whether it was closed, so the cap tests measure the real read bound
 * instead of trusting it. [declaredLength] simulates the Content-Length
 * header (-1 = chunked/unknown length).
 */
private class TrackingErrorBody(
    private val content: ByteArray,
    private val declaredLength: Long,
    private val closeThrows: Boolean = false,
) : ResponseBody() {

    override fun close() {
        closed = true
        if (closeThrows) throw java.io.IOException("connection reset on close")
    }
    var closed: Boolean = false
        private set
    var bytesRead: Long = 0
        private set

    override fun contentType(): MediaType = "application/json".toMediaType()

    override fun contentLength(): Long = declaredLength

    // ResponseBody.close() re-invokes source(), so the same instance must be
    // returned every time (like real bodies) for close to reach the stream.
    private val countingSource: BufferedSource by lazy {
        val raw = object : Source {
            private var offset = 0

            override fun read(sink: Buffer, byteCount: Long): Long {
                if (offset >= content.size) return -1L
                val count = minOf(byteCount, (content.size - offset).toLong())
                sink.write(content, offset, count.toInt())
                offset += count.toInt()
                bytesRead += count
                return count
            }

            override fun timeout(): Timeout = Timeout.NONE

            override fun close() {
                closed = true
            }
        }
        raw.buffer()
    }

    override fun source(): BufferedSource = countingSource
}

/** [TemplateApi]/[TemplateUploadApi] fake returning a prebuilt upload response (no Retrofit). */
private class FakeApi(
    private val uploadResponse: Response<FileDto>,
    private val downloadResponse: Response<ResponseBody>? = null,
) : TemplateApi, TemplateUploadApi {
    override suspend fun health(): Response<HealthDto> = throw UnsupportedOperationException()

    override suspend fun uploadFile(
        file: MultipartBody.Part,
        fields: Map<String, RequestBody>,
    ): Response<FileDto> = uploadResponse

    override suspend fun downloadFile(url: String): Response<ResponseBody> =
        downloadResponse ?: throw UnsupportedOperationException()
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class RemoteFileRepositoryTest {

    private lateinit var server: MockWebServer
    private lateinit var store: FakeFileStore
    private lateinit var repository: RemoteFileRepository
    private lateinit var api: TemplateApi
    private lateinit var uploadApi: TemplateUploadApi

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        store = FakeFileStore()
        val config = RemoteConfig(baseUrl = server.url("/").toString())
        val client = RetrofitFactory.createOkHttpClient(
            config = config,
            networkPort = FakeNetworkPort(ONLINE),
            tokenPort = NoOpAccessTokenPort,
        )
        // Same wiring as :app — downloads/health follow redirects, uploads
        // run on the no-redirect view of the shared client.
        api = RetrofitFactory.create(config = config, client = client).api()
        uploadApi = RetrofitFactory.create(config = config, client = client.withRedirectsDisabled()).api()
        repository = RemoteFileRepository(api = api, uploadApi = uploadApi, fileStore = store)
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
    fun upload_inputCloseThrows_successIsNotMasked() = runBlocking {
        val stream = CloseThrowingInputStream()
        store.uploadStream = stream
        val fake = FakeApi(
            Response.success(
                FileDto(
                    id = "f1",
                    name = "report.bin",
                    sizeBytes = 5,
                    mimeType = "text/plain",
                    downloadUrl = "https://example.invalid/files/f1",
                ),
            ),
        )
        val repo = RemoteFileRepository(api = fake, uploadApi = fake, fileStore = store)

        val result = repo.upload(ref = "/files/report.bin", mimeType = "text/plain", sizeBytes = 5)

        assertTrue(result is Result.Success)
        assertEquals("f1", (result as Result.Success).value.id)
        assertTrue("the stream must still be closed", stream.closed)
    }

    @Test
    fun upload_inputCloseThrowsError_successIsNotMasked() = runBlocking {
        // Pass-63 S2: an Error from close() after a completed upload must
        // not discard the result (the server-side file already exists).
        val stream = CloseThrowingInputStream(failure = AssertionError("close boom"))
        store.uploadStream = stream
        val fake = FakeApi(
            Response.success(
                FileDto(
                    id = "f1",
                    name = "report.bin",
                    sizeBytes = 5,
                    mimeType = "text/plain",
                    downloadUrl = "https://example.invalid/files/f1",
                ),
            ),
        )
        val repo = RemoteFileRepository(api = fake, uploadApi = fake, fileStore = store)

        val result = repo.upload(ref = "/files/report.bin", mimeType = "text/plain", sizeBytes = 5)

        assertTrue(result is Result.Success)
        assertEquals("f1", (result as Result.Success).value.id)
        assertTrue("the stream must still be closed", stream.closed)
    }

    @Test
    fun upload_inputCloseThrows_httpFailureIsNotMasked() = runBlocking {
        val stream = CloseThrowingInputStream()
        store.uploadStream = stream
        val body = TrackingErrorBody(
            """{"code":"FILE_NOT_FOUND"}""".toByteArray(),
            declaredLength = -1L,
        )
        val fake = FakeApi(Response.error(404, body))
        val repo = RemoteFileRepository(api = fake, uploadApi = fake, fileStore = store)

        val result = repo.upload(ref = "/files/report.bin", mimeType = "text/plain", sizeBytes = 5)

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_HTTP_404", error.code)
        assertEquals("FILE_NOT_FOUND", error.metadata["server_code"])
        assertTrue("the stream must still be closed", stream.closed)
        assertTrue(body.closed)
    }

    @Test
    fun upload_invalidSuccessDto_isMalformedResponseNotInvalidRequest() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"id":"","sizeBytes":5}"""),
        )

        val result = repository.upload(ref = "/files/report.bin", mimeType = "text/plain", sizeBytes = 5)

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_NETWORK_SERIALIZATION", error.code)
        assertFalse(error.isRetryable)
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

    @Test
    fun upload_errorBodyWithCodeBeyondCap_ignoresServerCode() = runBlocking {
        // Content-Length lands over the 8192 cap: the server code past the
        // cap must be ignored, not parsed out of the full body.
        val padding = "x".repeat(9_000)
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"message":"$padding","code":"TOO_LATE"}"""),
        )

        val result = repository.upload(ref = "/files/report.bin", mimeType = "text/plain", sizeBytes = 5)

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_HTTP_400", error.code)
        assertFalse(error.metadata.containsKey("server_code"))
    }

    @Test
    fun upload_chunkedErrorBodyWithCodeBeyondCap_ignoresServerCode() = runBlocking {
        // Unknown (chunked) length: the bounded read must stop at the cap, so
        // a code living past it is never parsed.
        val padding = "x".repeat(9_000)
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setHeader("Content-Type", "application/json")
                .setChunkedBody("""{"message":"$padding","code":"TOO_LATE"}""", 1024),
        )

        val result = repository.upload(ref = "/files/report.bin", mimeType = "text/plain", sizeBytes = 5)

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_HTTP_400", error.code)
        assertFalse(error.metadata.containsKey("server_code"))
    }

    @Test
    fun download_largeErrorBody_stillMapsTypedFailure() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("x".repeat(64 * 1024)))

        val result = repository.download(url = server.url("/files/big").toString())

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_HTTP_500", error.code)
        assertTrue(error.isRetryable)
        assertFalse(error.metadata.containsKey("server_code"))
    }

    @Test
    fun upload_unknownLengthErrorBody_readsAtMostCapAndClosesBody() = runBlocking {
        val padding = "x".repeat(9_000)
        val body = TrackingErrorBody(
            """{"message":"$padding","code":"TOO_LATE"}""".toByteArray(),
            declaredLength = -1L,
        )
        val fake = FakeApi(Response.error(400, body))
        val repo = RemoteFileRepository(api = fake, uploadApi = fake, fileStore = store)

        val result = repo.upload(ref = "/files/report.bin", mimeType = "text/plain", sizeBytes = 5)

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_HTTP_400", error.code)
        assertFalse(error.metadata.containsKey("server_code"))
        assertTrue("error body must always be closed", body.closed)
        assertTrue("reads must be capped at 8192 bytes, was ${body.bytesRead}", body.bytesRead <= 8192L)
    }

    @Test
    fun upload_unknownLengthSmallErrorBody_stillParsesServerCode() = runBlocking {
        val body = TrackingErrorBody(
            """{"code":"FILE_NOT_FOUND"}""".toByteArray(),
            declaredLength = -1L,
        )
        val fake = FakeApi(Response.error(404, body))
        val repo = RemoteFileRepository(api = fake, uploadApi = fake, fileStore = store)

        val result = repo.upload(ref = "/files/report.bin", mimeType = "text/plain", sizeBytes = 5)

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_HTTP_404", error.code)
        assertEquals("FILE_NOT_FOUND", error.metadata["server_code"])
        assertTrue(body.closed)
        assertTrue(body.bytesRead <= 8192L)
    }

    @Test
    fun upload_errorBodyCloseThrows_typedFailureNotMasked() = runBlocking {
        // A close failure in failure()'s finally must not replace the
        // typed HTTP failure (and its parsed server_code) with a generic
        // IO mapping from apiCall's catch.
        val body = TrackingErrorBody(
            """{"code":"FILE_NOT_FOUND"}""".toByteArray(),
            declaredLength = -1L,
            closeThrows = true,
        )
        val fake = FakeApi(Response.error(404, body))
        val repo = RemoteFileRepository(api = fake, uploadApi = fake, fileStore = store)

        val result = repo.upload(ref = "/files/report.bin", mimeType = "text/plain", sizeBytes = 5)

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_HTTP_404", error.code)
        assertEquals("FILE_NOT_FOUND", error.metadata["server_code"])
        assertTrue(body.closed)
    }

    @Test
    fun upload_declaredLengthBeyondCap_neverReadsBodyButClosesIt() = runBlocking {
        val body = TrackingErrorBody(
            """{"code":"TOO_LATE"}""".toByteArray(),
            declaredLength = 100_000L,
        )
        val fake = FakeApi(Response.error(400, body))
        val repo = RemoteFileRepository(api = fake, uploadApi = fake, fileStore = store)

        val result = repo.upload(ref = "/files/report.bin", mimeType = "text/plain", sizeBytes = 5)

        val error = (result as Result.Failure).error as AppError.Network
        assertEquals("ERR_HTTP_400", error.code)
        assertFalse(error.metadata.containsKey("server_code"))
        assertEquals("declared-over-cap body must not be read at all", 0L, body.bytesRead)
        assertTrue(body.closed)
    }

    @Test
    fun upload_redirect3xx_surfacesTypedFailureWithoutFollowing() = runBlocking {
        // Production wiring: uploads use the no-redirect client, so every
        // 3xx surfaces as a typed failure after exactly one request —
        // 301/302/303 must not convert the POST into a GET follow-up, and
        // 307/308 must not replay the consumed stream.
        for (code in listOf(301, 302, 303, 307, 308)) {
            server.enqueue(
                MockResponse().setResponseCode(code)
                    .addHeader("Location", server.url("/followed").toString()),
            )
            val before = server.requestCount

            val result = repository.upload(ref = "/files/report.bin", mimeType = "text/plain", sizeBytes = 5)

            val error = (result as Result.Failure).error as AppError.Network
            assertEquals("ERR_HTTP_$code", error.code)
            assertEquals(code, error.httpStatus)
            assertEquals("redirect $code must not be followed", before + 1, server.requestCount)
        }
    }

    @Test
    fun download_cancellationAtTempBoundary_deletesProducedBlob() = runTest {
        val fake = FakeApi(
            uploadResponse = Response.success(
                FileDto(
                    id = "f1",
                    name = "report.bin",
                    sizeBytes = 5,
                    mimeType = "text/plain",
                    downloadUrl = "https://example.invalid/files/f1",
                ),
            ),
            downloadResponse = Response.success(
                "downloaded".toResponseBody("application/octet-stream".toMediaType()),
            ),
        )
        val repo = RemoteFileRepository(
            api = fake,
            uploadApi = fake,
            fileStore = store,
            ioDispatcher = Dispatchers.Unconfined,
        )
        var propagated = false
        lateinit var job: Job
        store.onSaved = { job.cancel() }
        job = launch {
            try {
                repo.download(url = "https://example.invalid/files/f1") { _, _ -> }
            } catch (t: CancellationException) {
                propagated = true
                throw t
            }
        }
        job.join()
        runCurrent()

        assertTrue("cancellation must propagate", propagated)
        assertEquals(
            "a temp blob produced at the cancelled boundary must be deleted",
            listOf("private://tmp/blob_10.bin"),
            store.deletedRefs,
        )
    }

    @Test
    fun download_redirect_isFollowed() = runBlocking {
        // Ordinary GET/download calls keep the redirect-following client.
        server.enqueue(
            MockResponse().setResponseCode(302)
                .addHeader("Location", server.url("/files/f1").toString()),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("downloaded"))

        val result = repository.download(url = server.url("/old").toString())

        val blob = (result as Result.Success).value
        assertEquals(10L, blob.sizeBytes)
        assertEquals("downloaded", store.savedBytes?.decodeToString())
        assertEquals("ordinary download redirects still work", 2, server.requestCount)
    }
}
