package com.template.domain.remote.port

import com.template.core.foundation.result.AppResult
import com.template.domain.media.model.StoredBlob
import com.template.domain.remote.model.RemoteFileInfo

/**
 * Server file transfer behind a domain port: implementations (`:data`,
 * using the Retrofit client from `:core:remote`) move bytes between the
 * private file store and the backend. Features/ViewModels never see HTTP,
 * Retrofit, or OkHttp types — only refs, MIME types, and progress callbacks.
 *
 * Both operations are caller-driven (explicit user/backend actions only);
 * nothing here runs in the background, and downloads land in the private
 * temp area (see `FileStorePort.saveStreamToTemp`) for the caller to
 * promote/register once the bytes are verified.
 */
interface RemoteFilePort {

    /**
     * Uploads the private file behind [ref] as multipart form data.
     *
     * [mimeType] and [sizeBytes] describe the stored file (callers hold both
     * from `StoredFile`/`StoredBlob` values produced by the file store) and MUST be
     * accurate: [sizeBytes] is sent as the part length. [fields] carries
     * small scalar form fields alongside the file part. [onProgress]
     * reports `(bytesSent, totalBytes)`; it may be invoked from a
     * background thread and must be cheap/non-blocking.
     *
     * The stored file is never mutated or deleted by an upload.
     */
    suspend fun upload(
        ref: String,
        mimeType: String,
        sizeBytes: Long,
        fields: Map<String, String> = emptyMap(),
        onProgress: (bytesSent: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): AppResult<RemoteFileInfo>

    /**
     * Downloads [url] into private temp storage, aborting (and deleting the
     * partial temp file) once more than [maxBytes] arrive. On success the
     * returned [StoredBlob] has a temp ref plus the SHA-256 of the contents;
     * [onProgress] reports `(bytesReceived, totalBytes?)` where the total is
     * null when the server sent no content length. Cancellation deletes the
     * partial temp file before propagating.
     */
    suspend fun download(
        url: String,
        maxBytes: Long = DEFAULT_MAX_BYTES,
        onProgress: (bytesReceived: Long, totalBytes: Long?) -> Unit = { _, _ -> },
    ): AppResult<StoredBlob>

    companion object {
        /** Default ceiling for a single download (100 MiB). */
        const val DEFAULT_MAX_BYTES: Long = 100L * 1024 * 1024
    }
}
