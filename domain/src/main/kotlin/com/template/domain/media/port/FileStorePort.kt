package com.template.domain.media.port

import com.template.domain.media.model.StoredFile
import com.template.core.foundation.result.AppResult
import java.io.InputStream
import java.time.Instant

/**
 * App-owned file storage port (privacy-critical, blueprint §3.5 "File / Blob cache").
 *
 * Implementations MUST store files exclusively in **private internal storage**
 * (`context.filesDir`): never app-specific external storage, never the public
 * MediaStore gallery, never a user-browsable location. Files are reachable
 * only by this app.
 *
 * [ref] tokens returned here are opaque to callers.
 */
interface FileStorePort {

    /**
     * Copies [input] into a new private media file, validating the image type
     * and aborting (without leaving a partial file) if more than [maxBytes]
     * are read. The caller owns [input] and must close it.
     */
    suspend fun saveImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long = DEFAULT_MAX_BYTES,
    ): AppResult<StoredFile>

    /**
     * Copies [input] into the private survey-photo area (a sibling of the
     * media area under `filesDir`), with the same validation/caps as
     * [saveImageStream]. Survey photos live apart from the media library
     * so the media orphan sweep (which lists only [listMediaRefs]) can
     * never mistake them for orphaned library files. [delete] removes
     * them. The caller owns [input] and must close it.
     */
    suspend fun saveSurveyImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long = DEFAULT_MAX_BYTES,
    ): AppResult<StoredFile>

    /**
     * Creates an empty private temp file for an in-progress camera capture.
     * On success the capture is moved into the media area with [promoteTempFile];
     * on failure/cancel it is removed with [delete] (or swept by [cleanupTempFiles]).
     */
    suspend fun createTempFile(): AppResult<String>

    /**
     * Atomically moves a temp capture into the permanent private media area.
     * Fails (leaving the temp file for the caller to delete) if the temp
     * bytes do not decode as an image; [mimeType] is only a fallback label
     * and never overrides the sniffed type.
     */
    suspend fun promoteTempFile(tempRef: String, mimeType: String = "image/jpeg"): AppResult<StoredFile>

    /** Deletes the file behind [ref]; succeeds even if it is already gone. */
    suspend fun delete(ref: String): AppResult<Unit>

    /** Removes temp files abandoned by crashed/cancelled captures older than [olderThan]. */
    suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit>

    /**
     * Lists refs of permanent media files currently in the store, excluding
     * files modified within the last minute. The grace period protects a file
     * that has been promoted but whose metadata row has not been inserted yet
     * from being mistaken for an orphan by a concurrent sweep.
     * Used by the repository's startup sweep to delete orphaned files whose
     * metadata row no longer exists (e.g. delete crashed between row and
     * file removal).
     */
    suspend fun listMediaRefs(): AppResult<List<String>>

    companion object {
        /** Hard ceiling for a single imported/captured image (25 MiB). */
        const val DEFAULT_MAX_BYTES: Long = 25L * 1024 * 1024
    }
}
