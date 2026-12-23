package com.template.data.remote

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.remote.RemoteJson
import com.template.core.remote.errors.NetworkErrorMapper
import com.template.core.remote.files.filePart
import com.template.core.remote.files.saveToTemp
import com.template.core.remote.files.textPart
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.port.FileStorePort
import com.template.domain.remote.model.RemoteFileInfo
import com.template.domain.remote.port.RemoteFilePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import retrofit2.Response
import java.util.concurrent.atomic.AtomicReference

/**
 * [RemoteFilePort] implementation: private-store bytes ↔ backend via
 * [TemplateApi] (downloads) and [TemplateUploadApi] (uploads). Orchestration
 * (like `MediaRepositoryImpl`): the store owns bytes, this class owns
 * transfer + DTO mapping, `:core:remote` owns the client. Uploads go through
 * [TemplateUploadApi], which the composition root binds to the no-redirect
 * client — a 3xx during upload surfaces as a typed failure instead of being
 * followed. Cancellation always propagates and never leaves a partial temp
 * file (the store deletes it — see `saveStreamToTemp`).
 */
class RemoteFileRepository(
    private val api: TemplateApi,
    private val uploadApi: TemplateUploadApi,
    private val fileStore: FileStorePort,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : RemoteFilePort {

    override suspend fun upload(
        ref: String,
        mimeType: String,
        sizeBytes: Long,
        fields: Map<String, String>,
        onProgress: (bytesSent: Long, totalBytes: Long) -> Unit,
    ): AppResult<RemoteFileInfo> {
        val opened = fileStore.openReadStream(ref)
        val input = (opened as? Result.Success)?.value
            ?: return Result.Failure((opened as Result.Failure).error)

        // openReadStream's contract: caller owns (and closes) the stream.
        // Keep closure inside apiCall so a close IOException is contained,
        // while remembering a completed Result before close() runs: the
        // upload outcome must remain the primary Success/Failure.
        return apiCall(endpoint = UPLOAD_ENDPOINT) {
            var primaryResult: AppResult<RemoteFileInfo>? = null
            try {
                input.use { stream ->
                    val result = uploadStream(
                        stream = stream,
                        ref = ref,
                        mimeType = mimeType,
                        sizeBytes = sizeBytes,
                        fields = fields,
                        onProgress = onProgress,
                    )
                    primaryResult = result
                    result
                }
            } catch (t: CancellationException) {
                // Real job cancellation remains primary, including when
                // close throws. A CE from close() while the job is still
                // ACTIVE is a stream defect: the completed upload result
                // (a server-side file may already exist) stays primary.
                if (primaryResult == null || !currentCoroutineContext().isActive) throw t
                primaryResult!!
            } catch (t: Error) {
                // close() Error after a completed upload: keep the primary
                // result; with none recorded, Errors still propagate.
                primaryResult ?: throw t
            } catch (t: Exception) {
                // If the upload block threw, `use` has already preserved that
                // throwable (with any close failure suppressed), so map it.
                // If it returned a Result, only close() can have thrown here;
                // return the original Result instead of masking it.
                primaryResult ?: throw t
            }
        }
    }

    /** Runs the request while [upload] owns the stream and its closure. */
    private suspend fun uploadStream(
        stream: java.io.InputStream,
        ref: String,
        mimeType: String,
        sizeBytes: Long,
        fields: Map<String, String>,
        onProgress: (bytesSent: Long, totalBytes: Long) -> Unit,
    ): AppResult<RemoteFileInfo> {
        val parts = fields.mapValues { (_, value) -> textPart(value) }
        val response = uploadApi.uploadFile(
            file = filePart(
                name = FILE_PART_NAME,
                filename = ref,
                input = stream,
                mimeType = mimeType,
                sizeBytes = sizeBytes,
                onProgress = onProgress,
            ),
            fields = parts,
        )
        if (!response.isSuccessful) {
            return Result.Failure(response.failure(UPLOAD_ENDPOINT))
        }
        val dto = response.body() ?: return Result.Failure(
            NetworkErrorMapper.fromThrowable(
                java.io.IOException("Empty upload response body"),
                UPLOAD_ENDPOINT,
            ),
        )
        val info = try {
            dto.toDomain()
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            // A syntactically valid 2xx payload whose fields violate the
            // domain contract is a malformed server response, not an invalid
            // client request.
            return Result.Failure(
                NetworkErrorMapper.fromThrowable(
                    kotlinx.serialization.SerializationException(
                        "Invalid upload response",
                        t,
                    ),
                    UPLOAD_ENDPOINT,
                ),
            )
        }
        return Result.Success(info)
    }

    override suspend fun download(
        url: String,
        maxBytes: Long,
        onProgress: (bytesReceived: Long, totalBytes: Long?) -> Unit,
    ): AppResult<StoredBlob> {
        // The store transfers ownership when saveStreamToTemp returns Success;
        // keep the ref outside the IO withContext so prompt cancellation at
        // that boundary cannot discard the only handle and leak the temp file.
        val produced = AtomicReference<StoredBlob?>(null)
        return try {
            val result = withContext(ioDispatcher) {
                // IO-confined: @Streaming error bodies are network-backed and
                // failure() performs a bounded blocking fill on them; running
                // on the caller's dispatcher (main, per the README pattern)
                // against a trickling error body would ANR.
                if (url.isBlank()) {
                    return@withContext Result.Failure(
                        NetworkErrorMapper.fromThrowable(
                            IllegalArgumentException("Blank download URL"),
                            endpoint = null,
                        ),
                    )
                }
                val endpoint = NetworkErrorMapper.sanitizeEndpoint(url)
                apiCall(endpoint = endpoint) {
                    val response = api.downloadFile(url)
                    if (!response.isSuccessful) {
                        return@apiCall Result.Failure(response.failure(endpoint))
                    }
                    response.saveToTemp(
                        fileStore = fileStore,
                        maxBytes = maxBytes,
                        endpoint = endpoint,
                        onProgress = onProgress,
                    ).also { saved ->
                        if (saved is Result.Success) produced.set(saved.value)
                    }
                }
            }
            if (result is Result.Success) {
                produced.set(null)
                result
            } else {
                result
            }
        } catch (t: Throwable) {
            produced.getAndSet(null)?.let { deleteTempBlobQuietly(it.ref) }
            throw t
        }
    }

    /** Best-effort cleanup for a temp blob whose caller was cancelled. */
    private suspend fun deleteTempBlobQuietly(ref: String) {
        try {
            withContext(NonCancellable) { fileStore.delete(ref) }
        } catch (_: Throwable) {
            // Preserve the primary cancellation/error outcome.
        }
    }

    /**
     * Typed failure for a non-2xx [response], enriched with the server's
     * error `code` (metadata only, strictly shape-checked) when the body
     * parses as [ApiErrorDto]. At most [MAX_ERROR_BODY_BYTES] are ever
     * parsed — a body declaring a larger [okhttp3.ResponseBody.contentLength]
     * is not parsed at all, and an unknown-length (chunked) body is read
     * through a bounded fill + bounded buffer read — and the body is always
     * closed. Retrofit's own up-front whole-body buffering
     * (`retrofit2 Utils.buffer`) is bounded at the client layer by
     * `:core:remote`'s `ErrorBodyCapInterceptor` (same 8 KiB cap), so the
     * total error-body memory is capped end to end.
     */
    private fun Response<*>.failure(endpoint: String?): AppError.Network {
        val base = NetworkErrorMapper.fromResponse(this, endpoint)
        val serverCode = errorBody()?.let { body ->
            try {
                if (body.contentLength() > MAX_ERROR_BODY_BYTES) {
                    // Declared over the cap: skip parsing entirely.
                    null
                } else {
                    val source = body.source()
                    // Bounded fill: request(MAX) blocks until the cap is
                    // buffered or EOF — a trickling chunked error body
                    // (bytes arriving just under the socket timeout) would
                    // otherwise pin this IO thread indefinitely and shrug
                    // off cancellation. Fill a byte at a time against a
                    // wall-clock deadline instead (each socket read chunk
                    // typically buffers the whole body in one pass); on
                    // deadline we parse whatever arrived (usually nothing
                    // usable -> no server_code, typed HTTP failure stands).
                    val deadlineNs = System.nanoTime() +
                        ERROR_BODY_FILL_TIMEOUT_MS * 1_000_000L
                    while (source.buffer.size < MAX_ERROR_BODY_BYTES &&
                        System.nanoTime() < deadlineNs
                    ) {
                        if (!source.request(1)) break
                    }
                    val byteCount = minOf(source.buffer.size, MAX_ERROR_BODY_BYTES.toLong())
                    val text = source.buffer.readString(
                        byteCount,
                        body.contentType()?.charset() ?: Charsets.UTF_8,
                    )
                    val code = RemoteJson.json
                        .decodeFromString<ApiErrorDto>(text)
                        .code
                        ?.trim()
                    code?.takeIf { SERVER_CODE_REGEX.matches(it) }
                }
            } catch (t: Exception) {
                if (t is CancellationException) throw t
                null
            } finally {
                // A close failure (reset while closing a trickling body)
                // must never mask the typed HTTP failure computed above.
                runCatching { body.close() }
            }
        }
        return if (serverCode != null) {
            base.copy(metadata = base.metadata + ("server_code" to serverCode))
        } else {
            base
        }
    }

    /** `remoteCall` twin for blocks that already return [AppResult]. */
    private suspend fun <T> apiCall(
        endpoint: String?,
        block: suspend () -> AppResult<T>,
    ): AppResult<T> = try {
        block()
    } catch (t: CancellationException) {
        throw t
    } catch (t: Exception) {
        Result.Failure(NetworkErrorMapper.fromThrowable(t, endpoint))
    }

    private companion object {
        const val UPLOAD_ENDPOINT = "files"
        const val FILE_PART_NAME = "file"
        const val MAX_ERROR_BODY_BYTES = 8 * 1024
        const val ERROR_BODY_FILL_TIMEOUT_MS = 5_000L
        val SERVER_CODE_REGEX = Regex("[A-Za-z0-9_-]{1,64}")
    }
}
