package com.template.domain.media.port

import com.template.domain.media.model.StoredBlob
import com.template.domain.media.model.StoredFile
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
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
 * [ref] tokens returned here are opaque to domain/feature callers — never
 * parse, construct, or assume a URI scheme for them. Implementations MUST
 * nevertheless return refs that are **writable absolute paths** inside
 * private storage: sibling infrastructure implementations (notably
 * `:core:camera`) resolve a temp ref as a `java.io.File` path to write the
 * capture into, so a non-path ref (e.g. a `private://` URI) would break
 * them. Domain code still never interprets refs as paths.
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
     * The returned ref MUST be a writable absolute path: the camera
     * implementation writes the capture into it through `java.io.File`.
     */
    suspend fun createTempFile(): AppResult<String>

    /**
     * Atomically moves a temp capture into the permanent private media area.
     * Fails (leaving the temp file for the caller to delete) if the temp
     * bytes do not decode as an image; [mimeType] is only a fallback label
     * and never overrides the sniffed type.
     */
    suspend fun promoteTempFile(tempRef: String, mimeType: String = "image/jpeg"): AppResult<StoredFile>

    /**
     * Opens the private file behind [ref] for reading (e.g. to upload it).
     * The caller owns the returned stream and must close it. Refs outside
     * the media/temp/survey areas (or missing files) fail typed, never throw.
     */
    suspend fun openReadStream(ref: String): AppResult<InputStream>

    /**
     * Copies [input] into a new private TEMP file with NO content validation
     * (generic bytes: downloads, attachments), aborting — without leaving a
     * partial file — once more than [maxBytes] are read. The returned blob
     * carries the temp ref, `application/octet-stream`, and the SHA-256 of
     * the contents. The caller owns [input] and must close it; call
     * [promoteTempBlob] (or [delete]) when done with the temp file.
     */
    suspend fun saveStreamToTemp(
        input: InputStream,
        maxBytes: Long,
    ): AppResult<StoredBlob>

    /**
     * Atomically moves a temp blob (from [saveStreamToTemp]) into the
     * permanent media area under [mimeType] (any well-formed media type).
     * Unlike [promoteTempFile] the bytes are NOT decoded/validated — the
     * caller vouches for them (e.g. a downloaded file whose SHA-256 it
     * verified). The temp ref must resolve inside the temp area.
     */
    suspend fun promoteTempBlob(
        tempRef: String,
        mimeType: String,
    ): AppResult<StoredBlob>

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

    /**
     * True iff a regular file currently exists behind [ref] (any age —
     * unlike [listMediaRefs], no grace filter). Used by dangling-row
     * reconciliation, where mtime-based listing alone can misjudge under
     * wall-clock jumps. Default derives from [listMediaRefs] (correct
     * for in-memory fakes whose listings are unfiltered); the real file
     * store overrides with an actual filesystem check.
     */
    suspend fun exists(ref: String): Boolean =
        (listMediaRefs() as? Result.Success)?.value?.contains(ref) == true

    companion object {
        /** Hard ceiling for a single imported/captured image (25 MiB). */
        const val DEFAULT_MAX_BYTES: Long = 25L * 1024 * 1024
    }
}
