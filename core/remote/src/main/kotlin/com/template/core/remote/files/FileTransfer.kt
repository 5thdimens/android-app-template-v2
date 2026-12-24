package com.template.core.remote.files

import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.remote.errors.NetworkErrorMapper
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.port.FileStorePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import okio.BufferedSink
import okio.source
import retrofit2.Response
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/**
 * Byte-counting stream wrapper: [onBytes] fires after every read with the
 * running total. Used on both legs of a transfer (upload source, download
 * body) so progress reporting costs no extra pass over the bytes.
 */
class CountingInputStream(
    input: InputStream,
    private val onBytes: (totalBytes: Long) -> Unit,
) : FilterInputStream(input) {

    private var totalBytes: Long = 0

    override fun read(): Int {
        val result = super.read()
        if (result >= 0) {
            totalBytes += 1
            onBytes(totalBytes)
        }
        return result
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val read = super.read(buffer, offset, length)
        if (read > 0) {
            totalBytes += read
            onBytes(totalBytes)
        }
        return read
    }
}

/** Remembers a failed read, so a dropped connection is not reported as a disk error. */
private class ReadFailureRecorder(input: InputStream) : FilterInputStream(input) {

    var failure: IOException? = null
        private set

    override fun read(): Int = recording { super.read() }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        recording { super.read(buffer, offset, length) }

    private inline fun recording(read: () -> Int): Int = try {
        read()
    } catch (e: IOException) {
        failure = e
        throw e
    }
}

/**
 * One-shot [RequestBody] over a stream (upload source). Takes ownership of
 * [input]: it is closed when the body has been written. One-shot means
 * OkHttp cannot replay it (no redirect/auth retry of the same body) — the
 * file bytes come from a private-store stream that cannot be rewound; call
 * [filePart] again with a fresh stream to retry an upload.
 *
 * [onProgress] reports `(bytesSent, totalBytes)`; [contentLength] must
 * match the stream length or OkHttp aborts the call (mapped to a typed
 * network failure by the caller).
 */
fun countingRequestBody(
    input: InputStream,
    mediaType: String,
    contentLength: Long,
    onProgress: (bytesSent: Long, totalBytes: Long) -> Unit = { _, _ -> },
): RequestBody = object : RequestBody() {
    override fun contentType() = mediaType.toMediaType()

    override fun contentLength(): Long = contentLength

    // The source stream is consumed (and closed) by writeTo: OkHttp must
    // never replay this body (auth refresh / redirect), it would resend
    // zero bytes. Callers retry uploads with a fresh stream.
    override fun isOneShot(): Boolean = true

    override fun writeTo(sink: BufferedSink) {
        val counting = CountingInputStream(input) { sent -> onProgress(sent, contentLength) }
        counting.use { stream ->
            sink.writeAll(stream.source())
        }
    }
}

/**
 * Multipart file part with a sanitised filename (no paths, quotes or
 * newlines can reach the `Content-Disposition` header) and progress
 * reporting. See [countingRequestBody] for ownership/one-shot semantics.
 */
fun filePart(
    name: String,
    filename: String,
    input: InputStream,
    mimeType: String,
    sizeBytes: Long,
    onProgress: (bytesSent: Long, totalBytes: Long) -> Unit = { _, _ -> },
): MultipartBody.Part = MultipartBody.Part.createFormData(
    name,
    sanitizeFileName(filename),
    countingRequestBody(input, mimeType, sizeBytes, onProgress),
)

/** Scalar multipart field (`text/plain` part — the form-data convention). */
fun textPart(value: String): RequestBody =
    value.toRequestBody("text/plain".toMediaType())

/**
 * Reduces a server/user-supplied name to a header-safe file name.
 * OkHttp header values must be printable ASCII, so anything else
 * (quotes, C0/DEL controls, non-ASCII letters — `café.pdf` made
 * `MultipartBody.Part.createFormData` throw) maps to `_`, one
 * underscore per code point.
 */
fun sanitizeFileName(raw: String): String {
    val base = raw.substringAfterLast('/').substringAfterLast('\\')
    val cleaned = StringBuilder(base.length)
    var index = 0
    while (index < base.length) {
        val codePoint = base.codePointAt(index)
        if (codePoint in 0x20..0x7E && codePoint != '"'.code) {
            cleaned.appendCodePoint(codePoint)
        } else {
            cleaned.append('_')
        }
        index += Character.charCount(codePoint)
    }
    // All-ASCII now, so the cap can never split a surrogate pair.
    val capped = cleaned.trim().toString().take(MAX_FILENAME_LENGTH)
    return capped.ifBlank { "upload.bin" }
}

private const val MAX_FILENAME_LENGTH = 128

/**
 * Streams a successful download response into private temp storage via
 * [FileStorePort.saveStreamToTemp] (size-capped, partial temp deleted on
 * any failure/cancellation by the store). HTTP failures surface as typed
 * [com.template.core.foundation.error.AppError.Network] failures without
 * reading the error body (callers that need the server error code should
 * read `errorBody()` before calling this — it is single-use).
 *
 * [onProgress] reports `(bytesReceived, totalBytes?)`; the total is null
 * when the server sent no `Content-Length`.
 */
suspend fun Response<ResponseBody>.saveToTemp(
    fileStore: FileStorePort,
    maxBytes: Long,
    endpoint: String? = null,
    onProgress: (bytesReceived: Long, totalBytes: Long?) -> Unit = { _, _ -> },
): AppResult<StoredBlob> {
    if (!isSuccessful) {
        errorBody()?.close()
        return Result.Failure(NetworkErrorMapper.fromResponse(this, endpoint))
    }
    val body = body()
        ?: return Result.Failure(
            NetworkErrorMapper.fromThrowable(IOException("Empty response body"), endpoint),
        )
    val total = body.contentLength().takeIf { it > 0 }
    var network: ReadFailureRecorder? = null
    val counting = try {
        val source = ReadFailureRecorder(body.byteStream()).also { network = it }
        CountingInputStream(source) { received ->
            onProgress(received, total)
        }
    } catch (t: Exception) {
        body.close()
        return Result.Failure(NetworkErrorMapper.fromThrowable(t, endpoint))
    }
    // saveStreamToTemp deletes its partial temp on throw (incl. cancel);
    // the `use` only closes the network stream afterwards. Keep the store
    // result as primary when close() throws, so a completed temp blob is
    // still handed to the caller instead of being masked into a failure
    // that loses its ref.
    var primaryResult: AppResult<StoredBlob>? = null
    return try {
        counting.use { stream ->
            val saved = fileStore.saveStreamToTemp(stream, maxBytes)
            val readFailure = network?.failure
            val result = if (saved is Result.Failure && readFailure != null) {
                Result.Failure(NetworkErrorMapper.fromThrowable(readFailure, endpoint))
            } else {
                saved
            }
            primaryResult = result
            result
        }
    } catch (t: CancellationException) {
        // Real job cancellation always wins. A CE from close() while the
        // job is still ACTIVE is a stream defect: the completed temp blob
        // result stays primary instead of losing its ref.
        if (primaryResult == null || !currentCoroutineContext().isActive) throw t
        primaryResult!!
    } catch (t: Error) {
        // close() Error after a completed save: keep the primary result;
        // with none recorded, Errors still propagate.
        primaryResult ?: throw t
    } catch (t: Exception) {
        primaryResult ?: throw t
    }
}
