package com.template.core.remote.files

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.Response
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.time.Instant

private class TrackingInputStream(bytes: ByteArray) : ByteArrayInputStream(bytes) {
    var closed: Boolean = false
        private set

    override fun close() {
        closed = true
        super.close()
    }
}

private class CloseThrowingSource(
    private val bytes: ByteArray,
    private val failure: Throwable = IOException("body close failed"),
) : Source {
    private var offset = 0

    override fun read(sink: Buffer, byteCount: Long): Long {
        if (offset >= bytes.size) return -1L
        val count = minOf(byteCount, (bytes.size - offset).toLong()).toInt()
        sink.write(bytes, offset, count)
        offset += count
        return count.toLong()
    }

    override fun timeout(): Timeout = Timeout.NONE

    override fun close() {
        throw failure
    }
}

private class FakeFileStore(
    var saveThrowable: Throwable? = null,
    var saveResult: AppResult<StoredBlob>? = null,
) : FileStorePort {
    var savedBytes: ByteArray? = null
    var saveCalls: Int = 0

    override suspend fun saveStreamToTemp(input: InputStream, maxBytes: Long): AppResult<StoredBlob> {
        saveCalls++
        saveThrowable?.let { throw it }
        val bytes = input.readBytes()
        savedBytes = bytes
        return saveResult ?: Result.Success(
            StoredBlob(
                ref = "private://tmp/blob_${bytes.size}.bin",
                mimeType = "application/octet-stream",
                sizeBytes = bytes.size.toLong().coerceAtLeast(1),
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

    override suspend fun openReadStream(ref: String): AppResult<InputStream> =
        throw UnsupportedOperationException()

    override suspend fun promoteTempBlob(tempRef: String, mimeType: String): AppResult<StoredBlob> =
        throw UnsupportedOperationException()

    override suspend fun delete(ref: String): AppResult<Unit> = Result.Success(Unit)
    override suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit> = Result.Success(Unit)
    override suspend fun listMediaRefs(): AppResult<List<String>> = Result.Success(emptyList())
}

class FileTransferTest {

    @Test
    fun countingStream_reportsMonotonicTotalsAndStopsAtEof() {
        val totals = mutableListOf<Long>()
        val stream = CountingInputStream(ByteArrayInputStream("hello".toByteArray())) { totals += it }

        val bytes = stream.readBytes()

        assertEquals("hello", bytes.decodeToString())
        assertTrue(totals.isNotEmpty())
        assertTrue(totals.zipWithNext().all { (a, b) -> b >= a })
        assertEquals(5L, totals.last())
    }

    @Test
    fun countingStream_emptyInputNeverReports() {
        var calls = 0
        val bytes = CountingInputStream(ByteArrayInputStream(ByteArray(0))) { calls++ }.readBytes()
        assertEquals(0, bytes.size)
        assertEquals(0, calls)
    }

    @Test
    fun countingRequestBody_writesBytesReportsProgressAndClosesSource() {
        val source = TrackingInputStream("hello".toByteArray())
        val progress = mutableListOf<Pair<Long, Long>>()
        val body = countingRequestBody(source, "text/plain", 5) { sent, total ->
            progress += sent to total
        }
        val sink = Buffer()
        body.writeTo(sink)

        assertEquals("hello", sink.readUtf8())
        assertEquals("text/plain", body.contentType().toString())
        assertEquals(5L, body.contentLength())
        assertEquals(5L, progress.last().first)
        assertEquals(5L, progress.last().second)
        assertTrue(source.closed)
        assertTrue(body.isOneShot())
    }

    @Test
    fun filePart_sanitizesFilenameInMultipartBody() {
        val part = filePart(
            name = "file",
            filename = "/data/user/0/app/files/evil\"\r\nname.txt",
            input = ByteArrayInputStream("payload".toByteArray()),
            mimeType = "text/plain",
            sizeBytes = 7,
        )
        val multipart = MultipartBody.Builder().setType(MultipartBody.FORM) .addPart(part).build()
        val sink = Buffer()
        multipart.writeTo(sink)
        val wire = sink.readUtf8()

        assertTrue(wire.contains("payload"))
        assertFalse(wire.contains("evil\""))
        assertFalse(wire.contains("evil\"\r"))
        assertTrue(wire.contains("name.txt"))
    }

    @Test
    fun textPart_writesPlainValue() {
        val sink = Buffer()
        textPart("field-7").writeTo(sink)
        assertEquals("field-7", sink.readUtf8())
        assertTrue(textPart("x").contentType().toString().startsWith("text/plain"))
    }

    @Test
    fun sanitizeFileName_stripsPathsQuotesAndCapsLength() {
        assertEquals("report.pdf", sanitizeFileName("/a/b/report.pdf"))
        assertEquals("c.txt", sanitizeFileName("a\\b\\c.txt"))
        assertEquals("upload.bin", sanitizeFileName("  "))
        assertEquals("upload.bin", sanitizeFileName("/only/path/"))
        assertEquals(128, sanitizeFileName("x".repeat(200)).length)
        // Non-ASCII code points map to a single '_' (headers are printable
        // ASCII only), so the cap lands exactly at 128 with no surrogate
        // hazard.
        val emojiAtCap = sanitizeFileName("x".repeat(127) + "😀" + "y".repeat(10))
        assertEquals(128, emojiAtCap.length)
        assertEquals('_', emojiAtCap.last())
        assertFalse(emojiAtCap.last().isHighSurrogate())
        assertFalse(sanitizeFileName("a\"b\nc.txt").contains('"'))
        assertFalse(sanitizeFileName("a\"b\nc.txt").contains('\n'))
    }

    @Test
    fun sanitizeFileNameAndFilePart_unicodeAndControlNamesAreHeaderSafe() {
        // OkHttp header values must be printable ASCII: a unicode or
        // control-char filename made MultipartBody.Part.createFormData
        // throw IllegalArgumentException, failing every such upload.
        val name = sanitizeFileName("café \u0001\u007freport.pdf")
        assertTrue("expected printable ASCII only, was: $name", name.all { it.code in 0x20..0x7E })
        assertFalse(name.contains('"'))

        val part = filePart(
            name = "file",
            filename = "café \u0001report.pdf",
            input = java.io.ByteArrayInputStream(byteArrayOf(1, 2, 3)),
            mimeType = "application/pdf",
            sizeBytes = 3,
        )
        val disposition = part.headers?.get("Content-Disposition").orEmpty()
        assertTrue(disposition.all { it.code in 0x20..0x7E })
    }

    @Test
    fun saveToTemp_successStreamsIntoStoreWithProgress() = runBlocking {
        val store = FakeFileStore()
        val progress = mutableListOf<Pair<Long, Long?>>()
        val response = Response.success("hello".toResponseBody("text/plain".toMediaType()))

        val result = response.saveToTemp(store, maxBytes = 1024) { received, total ->
            progress += received to total
        }

        val blob = (result as Result.Success).value
        assertEquals(5L, blob.sizeBytes)
        assertEquals("hello", store.savedBytes?.decodeToString())
        assertEquals(5L, progress.last().first)
        assertEquals(5L, progress.last().second)
    }

    @Test
    fun saveToTemp_httpErrorNeverCallsStore() = runBlocking {
        val store = FakeFileStore()
        val response = Response.error<okhttp3.ResponseBody>(
            503,
            "down".toResponseBody("text/plain".toMediaType()),
        )

        val result = response.saveToTemp(store, maxBytes = 1024)

        val error = (result as Result.Failure).error
        assertEquals("ERR_HTTP_503", error.code)
        assertEquals(0, store.saveCalls)
    }

    @Test
    fun saveToTemp_bodyCloseThrows_returnsStoreSuccessWithoutMaskingBlob() = runBlocking {
        val store = FakeFileStore()
        val body = object : okhttp3.ResponseBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength(): Long = 5L
            override fun source(): BufferedSource =
                CloseThrowingSource("hello".toByteArray()).buffer()
        }
        val response: Response<okhttp3.ResponseBody> = Response.success(body)

        val result = response.saveToTemp(store, maxBytes = 1024)

        assertTrue("close failure must not discard a stored temp blob, was $result", result is Result.Success)
        assertEquals("hello", store.savedBytes?.decodeToString())
        assertEquals("private://tmp/blob_5.bin", (result as Result.Success).value.ref)
    }

    @Test
    fun saveToTemp_bodyCloseThrowsError_returnsStoreSuccessWithoutMaskingBlob() = runBlocking {
        // Pass-63 S2: an Error (not just Exception) from close() after a
        // completed save must not discard the stored temp blob's ref.
        val store = FakeFileStore()
        val body = object : okhttp3.ResponseBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength(): Long = 5L
            override fun source(): BufferedSource =
                CloseThrowingSource(
                    "hello".toByteArray(),
                    failure = AssertionError("close boom"),
                ).buffer()
        }
        val response: Response<okhttp3.ResponseBody> = Response.success(body)

        val result = response.saveToTemp(store, maxBytes = 1024)

        assertTrue("close Error must not discard a stored temp blob, was $result", result is Result.Success)
        assertEquals("private://tmp/blob_5.bin", (result as Result.Success).value.ref)
    }

    @Test
    fun saveToTemp_droppedConnectionIsARetryableNetworkError() = runBlocking {
        val store = object : FileStorePort by FakeFileStore() {
            // Mirrors AppFileStore: a read failure comes back as a file error.
            override suspend fun saveStreamToTemp(input: InputStream, maxBytes: Long): AppResult<StoredBlob> =
                try {
                    input.readBytes()
                    throw AssertionError("read should have failed")
                } catch (e: IOException) {
                    Result.Failure(
                        AppError.System(
                            code = "ERR_FILE_IO_FAILED",
                            message = "IOException",
                            subsystem = AppError.Subsystem.FILES,
                            cause = e,
                        ),
                    )
                }
        }
        val body = object : okhttp3.ResponseBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength(): Long = 5L
            override fun source(): BufferedSource = object : Source {
                override fun read(sink: Buffer, byteCount: Long): Long = throw IOException("connection reset")
                override fun timeout(): Timeout = Timeout.NONE
                override fun close() = Unit
            }.buffer()
        }

        val result = Response.success<okhttp3.ResponseBody>(body).saveToTemp(store, maxBytes = 1024)

        val error = (result as Result.Failure).error
        assertTrue("expected a network error, was $error", error is AppError.Network)
        assertTrue((error as AppError.Network).isRetryable)
    }

    @Test
    fun saveToTemp_cancellationFromStorePropagates() = runBlocking {
        val store = FakeFileStore(saveThrowable = CancellationException("stop"))
        val response = Response.success("hello".toResponseBody("text/plain".toMediaType()))
        try {
            response.saveToTemp(store, maxBytes = 1024)
            fail("CancellationException must propagate")
        } catch (expected: CancellationException) {
            // expected
        }
    }
}
