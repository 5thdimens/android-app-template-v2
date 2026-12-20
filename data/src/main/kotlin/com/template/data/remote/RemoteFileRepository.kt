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
import retrofit2.Response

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
        // `use` closes it on every path incl. cancellation.
        return input.use { stream ->
            apiCall(endpoint = UPLOAD_ENDPOINT) {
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
                    return@apiCall Result.Failure(response.failure(UPLOAD_ENDPOINT))
                }
                val dto = response.body() ?: return@apiCall Result.Failure(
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
                    // A syntactically valid 2xx payload whose fields violate
                    // the domain contract is a malformed server response, not
                    // an invalid client request.
                    return@apiCall Result.Failure(
                        NetworkErrorMapper.fromThrowable(
                            kotlinx.serialization.SerializationException(
                                "Invalid upload response",
                                t,
                            ),
                            UPLOAD_ENDPOINT,
                        ),
                    )
                }
                Result.Success(info)
            }
        }
    }

    override suspend fun download(
        url: String,
        maxBytes: Long,
        onProgress: (bytesReceived: Long, totalBytes: Long?) -> Unit,
    ): AppResult<StoredBlob> {
        if (url.isBlank()) {
            return Result.Failure(
                NetworkErrorMapper.fromThrowable(
                    IllegalArgumentException("Blank download URL"),
                    endpoint = null,
                ),
            )
        }
        val endpoint = NetworkErrorMapper.sanitizeEndpoint(url)
        return apiCall(endpoint = endpoint) {
            val response = api.downloadFile(url)
            if (!response.isSuccessful) {
                return@apiCall Result.Failure(response.failure(endpoint))
            }
            response.saveToTemp(
                fileStore = fileStore,
                maxBytes = maxBytes,
                endpoint = endpoint,
                onProgress = onProgress,
            )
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
                    source.request(MAX_ERROR_BODY_BYTES.toLong())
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
                body.close()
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
        val SERVER_CODE_REGEX = Regex("[A-Za-z0-9_-]{1,64}")
    }
}
