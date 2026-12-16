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
 * [TemplateApi]. Orchestration (like `MediaRepositoryImpl`): the store owns
 * bytes, this class owns transfer + DTO mapping, `:core:remote` owns the
 * client. Cancellation always propagates and never leaves a partial temp
 * file (the store deletes it — see `saveStreamToTemp`).
 */
class RemoteFileRepository(
    private val api: TemplateApi,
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
                val response = api.uploadFile(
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
                Result.Success(dto.toDomain())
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
     * parses as [ApiErrorDto]. The body read is capped and single-use.
     */
    private fun Response<*>.failure(endpoint: String?): AppError.Network {
        val base = NetworkErrorMapper.fromResponse(this, endpoint)
        val serverCode = errorBody()?.let { body ->
            try {
                val source = body.source()
                source.request(MAX_ERROR_BODY_BYTES.toLong())
                val text = source.readString(body.contentType()?.charset() ?: Charsets.UTF_8)
                val code = RemoteJson.json
                    .decodeFromString<ApiErrorDto>(text)
                    .code
                    ?.trim()
                code?.takeIf { SERVER_CODE_REGEX.matches(it) }
            } catch (t: Exception) {
                if (t is CancellationException) throw t
                null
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
