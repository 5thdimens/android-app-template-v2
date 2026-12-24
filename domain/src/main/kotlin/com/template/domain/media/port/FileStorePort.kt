package com.template.domain.media.port

import com.template.domain.media.model.StoredBlob
import com.template.domain.media.model.StoredFile
import com.template.domain.remote.port.RemoteFilePort
import com.template.core.foundation.error.AppError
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
     *
     * This compatibility overload retains [RemoteFilePort.DEFAULT_MAX_BYTES].
     * A caller that used a custom save/download cap MUST use the three-arg
     * overload and pass that originating cap, not this default.
     */
    suspend fun promoteTempBlob(
        tempRef: String,
        mimeType: String,
    ): AppResult<StoredBlob>

    /**
     * Cap-aware variant of [promoteTempBlob]. [maxBytes] is an inclusive
     * ceiling: exactly [maxBytes] is accepted and larger content fails.
     * Callers MUST pass the same cap used for the originating
     * [saveStreamToTemp] or `RemoteFilePort.download` call, and MUST NOT
     * mutate the writable temp ref while promotion is in progress.
     *
     * The compatibility default delegates to the legacy two-arg overload only
     * for [RemoteFilePort.DEFAULT_MAX_BYTES], which that overload retains.
     * For any other cap it returns `ERR_FILE_CAP_UNSUPPORTED`: a legacy
     * implementation cannot enforce the caller's cap and must not silently
     * ignore it. Existing implementers remain source-compatible and MUST
     * override this method to support custom caps; `:core:files`' AppFileStore
     * does so and enforces the inclusive boundary for every cap.
     */
    suspend fun promoteTempBlob(
        tempRef: String,
        mimeType: String,
        maxBytes: Long,
    ): AppResult<StoredBlob> =
        if (maxBytes == RemoteFilePort.DEFAULT_MAX_BYTES) {
            promoteTempBlob(tempRef, mimeType)
        } else {
            Result.Failure(
                AppError.System(
                    code = "ERR_FILE_CAP_UNSUPPORTED",
                    message = "Caller-specific blob caps require a cap-aware file store",
                    subsystem = AppError.Subsystem.FILES,
                ),
            )
        }

    /**
     * Deletes the private directory entry behind [ref]; succeeds if a regular
     * file is already gone. Implementations MUST NOT follow a final symlink to
     * delete its target: a confined internal alias is unlinked while its target
     * survives, and outside-pointing links/targets must remain untouched. An
     * identity change detected before deletion MUST return Failure so an
     * ownership sweep preserves the new target and retries.
     */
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
     * Tri-state existence check for a regular file behind [ref], independent
     * of the [listMediaRefs] grace filter. `Success(true)` and
     * `Success(false)` are proven presence/absence; `Failure` means existence
     * is unknown (for example canonicalization or storage IO failed) and must
     * never be interpreted as permission to delete a row or file.
     *
     * The default propagates listing failures and can prove presence when the
     * ref is listed. An unlisted ref is `Failure`, not `Success(false)`, because
     * [listMediaRefs] is allowed to be grace-filtered. Implementations with an
     * explicitly unfiltered listing may override to prove absence; all
     * filesystem implementations MUST provide an age-free check (the real file
     * store does). This conservative default keeps legacy implementers from
     * turning an incomplete listing into row deletion.
     */
    suspend fun existsResult(ref: String): AppResult<Boolean> =
        when (val listed = listMediaRefs()) {
            is Result.Success -> if (listed.value.contains(ref)) {
                Result.Success(true)
            } else {
                Result.Failure(
                    AppError.System(
                        code = "ERR_FILE_EXISTENCE_UNKNOWN",
                        message = "File existence could not be resolved",
                        subsystem = AppError.Subsystem.FILES,
                    ),
                )
            }
            is Result.Failure -> listed
        }

    /**
     * Legacy Boolean compatibility adapter. New ownership code MUST use
     * [existsResult]. The default preserves the old listing-based answer on a
     * successful listing, but maps listing Failure to `true` (not proven
     * absent) instead of silently converting it to `false`. A Boolean cannot
     * represent all uncertainty, so destructive ownership decisions must not
     * use this adapter. Existing implementations that overrode this method
     * remain source-compatible, but the new repository path calls
     * [existsResult], not their legacy override. They MUST move filesystem
     * logic to [existsResult] to retain custom behavior and represent failures.
     */
    @Deprecated("Use existsResult for ownership and failure-aware existence checks")
    suspend fun exists(ref: String): Boolean =
        when (val listed = listMediaRefs()) {
            is Result.Success -> listed.value.contains(ref)
            is Result.Failure -> true
        }

    /**
     * Returns whether two media refs identify the same underlying file.
     * `Success(false)` is a proven-distinct answer; `Failure` means identity
     * resolution was uncertain and the caller MUST preserve the file and retry
     * later. This is used by the repository orphan sweep so an internal
     * symlink alias and its target have one ownership identity.
     *
     * The safe default proves only identical tokens. Different tokens are
     * unknown, preserving compatibility with existing implementers without
     * inventing a distinctness proof. Filesystem implementations and fakes
     * with canonical, unique refs should override this method; AppFileStore
     * resolves confined canonical paths and uses NIO same-file semantics.
     */
    suspend fun sameFile(firstRef: String, secondRef: String): AppResult<Boolean> =
        if (firstRef == secondRef) {
            Result.Success(true)
        } else {
            Result.Failure(
                AppError.System(
                    code = "ERR_FILE_IDENTITY_UNKNOWN",
                    message = "File identity could not be resolved",
                    subsystem = AppError.Subsystem.FILES,
                ),
            )
        }

    companion object {
        /** Hard ceiling for a single imported/captured image (25 MiB). */
        const val DEFAULT_MAX_BYTES: Long = 25L * 1024 * 1024

        /**
         * Failure code for a ref that resolves outside the store's confined
         * storage roots. Ownership sweeps may skip such a known ref as
         * unable to participate in media identity comparisons, while still
         * treating it as an uncertainty if it appears in a live listing.
         */
        const val ERR_REF_OUTSIDE_STORAGE = "ERR_FILE_REF_OUTSIDE_STORAGE"

        /** The device has no free space left for the write (ENOSPC). */
        const val ERR_STORAGE_FULL = "ERR_FILE_STORAGE_FULL"
    }
}
