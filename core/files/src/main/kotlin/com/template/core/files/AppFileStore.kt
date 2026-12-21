package com.template.core.files

import android.content.Context
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.foundation.error.AppError
import com.template.core.foundation.error.typeDisplayName
import com.template.core.foundation.log.Logger
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.foundation.result.runCatchingAppErrorAsync
import com.template.core.foundation.time.Clock
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import com.template.domain.remote.port.RemoteFilePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * [FileStorePort] implementation backed exclusively by private internal
 * storage:
 *
 * ```
 * <filesDir>/media/   permanent library files
 * <filesDir>/tmp/     in-progress imports/captures (swept when stale)
 * <filesDir>/survey/  survey attachment photos (never swept as media orphans)
 * ```
 *
 * `filesDir` is mode-restricted to this app's UID by Android: files here are
 * invisible to the system gallery, file managers, USB browsing, and every
 * other app. This class never touches external storage or MediaStore, and
 * there is no FileProvider — bytes cannot leave the sandbox through this API.
 *
 * Refs returned to domain code are absolute paths; they are opaque to domain
 * callers but interpreted as paths by sibling infra implementations
 * (`:core:camera`). All operations therefore re-validate that a ref resolves
 * inside [privateRoot] before touching the filesystem.
 */
class AppFileStore(
    context: Context,
    private val dispatchers: DispatcherProvider = DispatcherProvider.Default,
    private val clock: Clock = Clock.SYSTEM,
    private val logger: Logger? = null,
) : FileStorePort {

    private val appContext = context.applicationContext

    // Deferred to first use (always on the IO dispatcher): constructing this
    // singleton on the main thread (Koin resolution in Application.onCreate)
    // must not touch the filesystem at all.
    private val privateRoot: File by lazy { appContext.filesDir }

    // Created lazily on first use: every public operation already runs on the
    // IO dispatcher, so directory creation never happens on the main thread
    // that typically constructs this singleton (Koin resolution).
    // mkdirs() results are verified: a silently non-created directory would
    // surface later as inexplicable empty listings / failed writes.
    private val mediaDir: File by lazy {
        File(privateRoot, MEDIA_DIR).apply {
            mkdirs()
            check(isDirectory) { "Cannot create media directory" }
        }
    }
    private val tmpDir: File by lazy {
        File(privateRoot, TMP_DIR).apply {
            mkdirs()
            check(isDirectory) { "Cannot create temp directory" }
        }
    }
    // Survey photos: a sibling private area, deliberately NOT under
    // mediaDir, so the media repository's orphan sweep (media rows only)
    // can never delete a survey's attached photo as an "orphan".
    private val surveyDir: File by lazy {
        File(privateRoot, SURVEY_DIR).apply {
            mkdirs()
            check(isDirectory) { "Cannot create survey directory" }
        }
    }

    override suspend fun saveImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> = saveImageStreamTo(input, mimeType, maxBytes) { mediaDir }

    override suspend fun saveSurveyImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> = saveImageStreamTo(input, mimeType, maxBytes) { surveyDir }

    // destDir is a supplier so the lazy directory creation (mkdirs) runs
    // inside the IO block below, never on the caller's thread: callers
    // include the main-thread ViewModel photo-import path.
    private suspend fun saveImageStreamTo(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
        destDir: () -> File,
    ): AppResult<StoredFile> = withContext(dispatchers.io) {
        if (mimeType != null && !mimeType.trim().lowercase(Locale.ROOT).startsWith("image/")) {
            return@withContext Result.Failure(unsupportedType())
        }
        runCatchingAppErrorAsync(errorFactory = ::filesError) {
            val temp = File(tmpDir, "import_${UUID.randomUUID()}.tmp")
            var promoted: File? = null
            try {
                var total = 0L
                // A blocking read() does not observe coroutine cancellation:
                // run the copy inside a cancellable continuation whose hook
                // closes the source, unblocking a wedged read promptly; the
                // loop also re-checks activity between reads. The close runs
                // on its own daemon thread: it can block, and the cancelling
                // thread must not wait for it.
                suspendCancellableCoroutine<Unit> { continuation ->
                    continuation.invokeOnCancellation {
                        Thread { runCatching { input.close() } }
                            .apply { isDaemon = true; name = "ImportStreamClose" }
                            .start()
                    }
                    try {
                        temp.outputStream().use { out ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var consecutiveZeroReads = 0
                            while (true) {
                                continuation.context.ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                if (read == 0) {
                                    // A contract-violating stream returning 0
                                    // forever would spin this IO worker until
                                    // cancellation; a bounded run of transient
                                    // zeros stays tolerated.
                                    if (++consecutiveZeroReads > MAX_CONSECUTIVE_ZERO_READS) {
                                        throw IOException("Stream returned 0 bytes repeatedly")
                                    }
                                    continue
                                }
                                consecutiveZeroReads = 0
                                total += read
                                if (total > maxBytes) {
                                    throw TooLargeException(maxBytes)
                                }
                                out.write(buffer, 0, read)
                            }
                        }
                        if (continuation.isActive) continuation.resume(Unit)
                    } catch (t: Throwable) {
                        if (continuation.isActive) continuation.resumeWithException(t)
                    }
                }

                // Blocking validation does not observe cancellation between
                // steps: re-check before promoting and again after.
                currentCoroutineContext().ensureActive()
                val info = readImageInfo(temp) ?: throw NotAnImageException()
                currentCoroutineContext().ensureActive()
                promoted = promote(temp, info.mimeType, destDir())
                // Cancelled during/after promotion: callers only know the
                // temp ref, so the promoted destination must be removed here.
                currentCoroutineContext().ensureActive()
                val stored = StoredFile(
                    ref = promoted.absolutePath,
                    mimeType = info.mimeType,
                    sizeBytes = promoted.length(),
                    widthPx = info.widthPx,
                    heightPx = info.heightPx,
                )
                // Final activity check immediately before returning the value.
                currentCoroutineContext().ensureActive()
                stored
            } catch (t: Throwable) {
                // Ownership is explicit: delete whichever file exists. A
                // cancellation landing between the copy and validation must
                // not leave the temp file behind until the stale sweep.
                if (promoted != null) promoted.delete() else temp.delete()
                throw t
            }
        }
    }

    override suspend fun createTempFile(): AppResult<String> =
        withContext(dispatchers.io) {
            runCatchingAppErrorAsync(errorFactory = ::filesError) {
                val temp = File(tmpDir, "capture_${UUID.randomUUID()}.tmp")
                check(temp.createNewFile()) { "Cannot create temp capture file" }
                temp.absolutePath
            }
        }

    override suspend fun promoteTempFile(tempRef: String, mimeType: String): AppResult<StoredFile> =
        withContext(dispatchers.io) {
            runCatchingAppErrorAsync(errorFactory = ::filesError) {
                // Only refs inside the temp area may be promoted: resolving
                // against the whole private root would let a stray ref move
                // (and thereby destroy) an unrelated private file.
                val temp = privateFile(tempRef, tmpDir)
                    ?: throw IllegalArgumentException("Temp ref outside private temp storage")
                if (!temp.exists()) throw IllegalStateException("Temp capture missing")
                // Same ceiling as imports (port contract): a capture from a
                // very-high-MP device must not bypass the single-image cap,
                // and an empty temp file is never a valid image.
                if (temp.length() <= 0L) throw NotAnImageException()
                if (temp.length() > FileStorePort.DEFAULT_MAX_BYTES) {
                    throw TooLargeException(FileStorePort.DEFAULT_MAX_BYTES)
                }

                // Same rule as saveImageStream: never promote bytes that do
                // not decode as an image — trusting the caller's mimeType
                // would register a permanently broken library item. The
                // temp file is left for the caller to delete on Failure.
                val info = readImageInfo(temp) ?: throw NotAnImageException()
                // Same cancel-after-promote protocol as saveImageStream: the
                // caller (camera) only knows the temp ref, so a dest promoted
                // into a discarded result must be removed here.
                currentCoroutineContext().ensureActive()
                val promoted = promote(temp, info.mimeType)
                // Any failure after the move — cancellation at either
                // activity check, or StoredFile validation rejecting the
                // sniffed metadata — must remove the promoted file: the
                // caller only knows the temp ref, and an unregistered
                // img_* file would otherwise wait for the orphan grace
                // sweep. (Mirrors promoteTempBlob's single-try protocol;
                // the StoredFile construction previously sat outside the
                // cleanup tries.)
                try {
                    currentCoroutineContext().ensureActive()
                    val stored = StoredFile(
                        ref = promoted.absolutePath,
                        mimeType = info.mimeType,
                        sizeBytes = promoted.length(),
                        widthPx = info.widthPx,
                        heightPx = info.heightPx,
                    )
                    // Final activity check before returning (see saveImageStream).
                    currentCoroutineContext().ensureActive()
                    stored
                } catch (t: Throwable) {
                    promoted.delete()
                    throw t
                }
            }
        }

    override suspend fun openReadStream(ref: String): AppResult<InputStream> =
        withContext(dispatchers.io) {
            runCatchingAppErrorAsync(errorFactory = ::filesError) {
                // Same confinement as delete/promote: media/tmp/survey only,
                // canonical-path checked, so no ref can read another private
                // file (DataStore, DB, logs) through this port.
                val target = privateFile(ref, mediaDir, tmpDir, surveyDir)
                    ?: throw IllegalArgumentException("Ref outside private storage")
                if (!target.isFile) throw IllegalStateException("Private file missing")
                FileInputStream(target)
            }
        }

    override suspend fun saveStreamToTemp(
        input: InputStream,
        maxBytes: Long,
    ): AppResult<StoredBlob> = withContext(dispatchers.io) {
        runCatchingAppErrorAsync(errorFactory = ::filesError) {
            // Same cancellable-copy protocol as saveImageStreamTo (close the
            // source on a daemon thread so a wedged read unblocks; partial
            // temp deleted on every failure) minus image validation: generic
            // bytes are the caller's responsibility, the cap + SHA-256 are
            // the store's.
            val temp = File(tmpDir, "blob_${UUID.randomUUID()}.tmp")
            val digest = MessageDigest.getInstance("SHA-256")
            try {
                var total = 0L
                suspendCancellableCoroutine<Unit> { continuation ->
                    continuation.invokeOnCancellation {
                        Thread { runCatching { input.close() } }
                            .apply { isDaemon = true; name = "BlobStreamClose" }
                            .start()
                    }
                    try {
                        temp.outputStream().use { out ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var consecutiveZeroReads = 0
                            while (true) {
                                continuation.context.ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                if (read == 0) {
                                    // Same zero-read spin guard as
                                    // saveImageStreamTo.
                                    if (++consecutiveZeroReads > MAX_CONSECUTIVE_ZERO_READS) {
                                        throw IOException("Stream returned 0 bytes repeatedly")
                                    }
                                    continue
                                }
                                consecutiveZeroReads = 0
                                total += read
                                if (total > maxBytes) {
                                    throw GenericTooLargeException(maxBytes)
                                }
                                digest.update(buffer, 0, read)
                                out.write(buffer, 0, read)
                            }
                        }
                        if (continuation.isActive) continuation.resume(Unit)
                    } catch (t: Throwable) {
                        if (continuation.isActive) continuation.resumeWithException(t)
                    }
                }
                currentCoroutineContext().ensureActive()
                if (total <= 0L) {
                    throw IllegalStateException("Empty blob stream")
                }
                StoredBlob(
                    ref = temp.absolutePath,
                    mimeType = "application/octet-stream",
                    sizeBytes = total,
                    sha256 = digest.digest().toHex(),
                )
            } catch (t: Throwable) {
                // Covers cancellation at the post-copy activity check and
                // any other failure: the partial temp must never survive.
                temp.delete()
                throw t
            }
        }
    }

    override suspend fun promoteTempBlob(
        tempRef: String,
        mimeType: String,
    ): AppResult<StoredBlob> = withContext(dispatchers.io) {
        runCatchingAppErrorAsync(errorFactory = ::filesError) {
            // Temp-area confinement + size ceiling mirror promoteTempFile;
            // the download ceiling (not the 25 MiB image ceiling) applies
            // because generic blobs are not images. Bytes are NOT decoded:
            // the caller vouches for them, the store only moves them.
            val normalizedMime = mimeType.trim().lowercase(Locale.ROOT)
            if (!normalizedMime.isGenericMimeType()) {
                throw IllegalArgumentException("Malformed MIME type")
            }
            val temp = privateFile(tempRef, tmpDir)
                ?: throw IllegalArgumentException("Temp ref outside private temp storage")
            if (!temp.exists()) throw IllegalStateException("Temp blob missing")
            if (temp.length() <= 0L) throw IllegalStateException("Empty temp blob")
            if (temp.length() > RemoteFilePort.DEFAULT_MAX_BYTES) {
                throw GenericTooLargeException(RemoteFilePort.DEFAULT_MAX_BYTES)
            }
            currentCoroutineContext().ensureActive()
            val promoted = promoteBlob(temp, normalizedMime)
            try {
                currentCoroutineContext().ensureActive()
                val stored = StoredBlob(
                    ref = promoted.absolutePath,
                    mimeType = normalizedMime,
                    sizeBytes = promoted.length(),
                    sha256 = sha256Hex(promoted),
                )
                currentCoroutineContext().ensureActive()
                stored
            } catch (t: Throwable) {
                // Any failure/cancellation after the move (including an I/O
                // error while hashing) must remove the promoted blob: it has
                // no metadata row and blob_* files are exempt from the media
                // orphan sweep.
                promoted.delete()
                throw t
            }
        }
    }

    override suspend fun delete(ref: String): AppResult<Unit> =
        withContext(dispatchers.io) {
            runCatchingAppErrorAsync(errorFactory = ::filesError) {
                // Deletion is confined to the media/temp areas for the same
                // reason: no ref may ever remove another private file
                // (e.g. DataStore) that happens to share the filesDir tree.
                val target = privateFile(ref, mediaDir, tmpDir, surveyDir)
                if (target == null) {
                    // Refused (outside media/tmp, incl. symlink escapes):
                    // the file deliberately survives. Logged without the
                    // path (only the bare file name is safe to record).
                    // Idempotent Success: the refusal is the contract.
                    logger?.warn(TAG, "Refusing delete outside media/tmp/survey: ${File(ref).name}")
                } else if (!target.exists()) {
                    // Already gone: idempotent Success.
                } else if (!target.isFile) {
                    // Inside media/tmp but not a file (a directory ref):
                    // never delete recursively — surface as Failure so the
                    // caller's sweep/retry logic does not read it as healed.
                    throw IllegalStateException("Refusing to delete non-file ref: ${target.name}")
                } else if (!target.delete()) {
                    // A real file we were asked to remove but could not:
                    // Failure, not masked Success — callers (orphan sweep)
                    // retry on Failure instead of consuming their retry flag.
                    logger?.warn(TAG, "Delete returned false for private file: ${target.name}")
                    throw IllegalStateException("Delete failed for private file: ${target.name}")
                }
                Unit
            }
        }

    override suspend fun listMediaRefs(): AppResult<List<String>> =
        withContext(dispatchers.io) {
            runCatchingAppErrorAsync(errorFactory = ::filesError) {
                // Grace period: a just-promoted file whose metadata row has
                // not been inserted yet must never look like an orphan to a
                // concurrent repository sweep.
                val cutoff = clock.now().toEpochMilli() - ORPHAN_GRACE_MS
                // listFiles()==null is an IO failure, not "no orphans":
                // masking it as an empty success would consume the sweep's
                // retry flag while orphans leak process after process.
                val files = mediaDir.listFiles()
                    ?: throw IllegalStateException("Cannot list media directory")
                files
                    .filter { it.isFile && it.lastModified() < cutoff }
                    // Promoted blobs (blob_*) share the media directory per
                    // the port contract but are not media-library files: no
                    // media row ever references them, so the repository's
                    // orphan sweep would delete them as "orphans". Exempt by
                    // the same prefix promoteBlob writes (BLOB_NAME_PREFIX).
                    .filterNot { it.name.startsWith(BLOB_NAME_PREFIX) }
                    .map { it.absolutePath }
            }
        }

    override suspend fun exists(ref: String): Boolean =
        withContext(dispatchers.io) {
            // Age-independent existence (no grace filter), canonical-path
            // confined to the media area: dangling-row reconciliation must
            // not delete a row whose file merely *looks* fresh under a
            // jumped wall clock. Unlike the Result-returning siblings this
            // plain Boolean API must never throw: a storage-init failure
            // (media dir uncreatable) or a canonicalization IOException on
            // a malformed ref degrades to false (the sweep caller treats
            // a false row as dangling and reconciles, which is the safe
            // direction for a broken store).
            try {
                val target = privateFile(ref, mediaDir) ?: return@withContext false
                target.isFile
            } catch (t: CancellationException) {
                throw t
            } catch (t: Exception) {
                logger?.warn(TAG, "exists() failed (${t.typeDisplayName()})")
                false
            }
        }

    override suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit> =
        withContext(dispatchers.io) {
            runCatchingAppErrorAsync(errorFactory = ::filesError) {
                val files = tmpDir.listFiles()
                    ?: throw IllegalStateException("Cannot list temp directory")
                for (file in files) {
                    if (file.lastModified() >= olderThan.toEpochMilli()) continue
                    if (file.isFile && !file.delete()) {
                        // Genuine stale file we could not remove: Failure so
                        // the repository sweep retries on a later collection.
                        logger?.warn(TAG, "Stale temp delete returned false: ${file.name}")
                        throw IllegalStateException("Stale temp delete failed: ${file.name}")
                    }
                }
                Unit
            }
        }

    // -- internals ----------------------------------------------------------

    /** Moves [source] into [destDir] under a fresh deterministic name. */
    private fun promote(source: File, mimeType: String, destDir: File = mediaDir): File {
        val extension = when (mimeType) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/heic" -> "heic"
            "image/heif" -> "heif"
            "image/avif" -> "avif"
            "image/gif" -> "gif"
            "image/bmp" -> "bmp"
            else -> "jpg"
        }
        val dest = File(destDir, "img_${clock.now().toEpochMilli()}_${UUID.randomUUID()}.$extension")
        if (!source.renameTo(dest)) {
            try {
                source.copyTo(dest, overwrite = true)
            } catch (t: Throwable) {
                // Never leave a partial destination behind a failed copy.
                runCatching { dest.delete() }
                throw t
            }
            if (!source.delete()) {
                logger?.warn(TAG, "Temp source delete returned false after copy-promote")
            }
        }
        // Measure the orphan grace from *promotion* time, not from when the
        // temp bytes were written (a slow encode could otherwise make a
        // just-promoted file look sweepable before its row lands). If the
        // timestamp cannot be set, fail the promotion (deleting dest): an
        // old mtime would make this file look sweepable while its row
        // insert is still in flight.
        if (!dest.setLastModified(clock.now().toEpochMilli())) {
            runCatching { dest.delete() }
            throw IllegalStateException("Cannot set promotion timestamp")
        }
        // Durability: flush file data + the media directory entry BEFORE
        // returning, so a row inserted right after this promotion cannot
        // point at bytes a power loss never persisted. Best-effort (logged
        // on failure): some filesystems reject dir fsync, and a failed sync
        // must not fail an otherwise-valid capture/import.
        syncFileDurably(dest)
        syncDirDurably(destDir)
        return dest
    }

    /**
     * Generic-blob twin of [promote]: extension is the sanitised MIME
     * subtype (alphanumerics only, ≤10 chars, else "bin") instead of the
     * image-extension map, and the destination name is `blob_…`. The
     * timestamp + durability protocol (fail on unset mtime, sync file and
     * directory before returning) is identical to the image path.
     */
    private fun promoteBlob(source: File, normalizedMimeType: String): File {
        val subtype = normalizedMimeType.substringAfter('/', "")
        val extension = subtype.filter { it.isLetterOrDigit() }.take(10)
            .ifEmpty { "bin" }
        val dest = File(mediaDir, "${BLOB_NAME_PREFIX}${clock.now().toEpochMilli()}_${UUID.randomUUID()}.$extension")
        if (!source.renameTo(dest)) {
            try {
                source.copyTo(dest, overwrite = true)
            } catch (t: Throwable) {
                runCatching { dest.delete() }
                throw t
            }
            if (!source.delete()) {
                logger?.warn(TAG, "Temp blob source delete returned false after copy-promote")
            }
        }
        if (!dest.setLastModified(clock.now().toEpochMilli())) {
            runCatching { dest.delete() }
            throw IllegalStateException("Cannot set promotion timestamp")
        }
        syncFileDurably(dest)
        syncDirDurably(mediaDir)
        return dest
    }

    /** Streaming SHA-256 hex of [file] (never loads the whole blob). */
    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex(): String =
        joinToString("") { byte -> "%02x".format(byte) }

    private fun String.isGenericMimeType(): Boolean {
        val slash = indexOf('/')
        if (slash <= 0 || slash != lastIndexOf('/') || slash == length - 1) return false
        fun String.isToken(): Boolean =
            isNotEmpty() && all { it.isLetterOrDigit() || it in "!#$%&'*+-.^_`|~" } &&
                any { it.isLetterOrDigit() }
        return substring(0, slash).isToken() && substring(slash + 1).isToken()
    }

    private fun syncFileDurably(file: File) {
        try {
            // Append mode: open without truncating, purely to flush.
            java.io.FileOutputStream(file, true).use { it.fd.sync() }
        } catch (t: Exception) {
            logger?.warn(TAG, "Promoted file sync failed: ${t.typeDisplayName()}")
        }
    }

    private fun syncDirDurably(dir: File) {
        try {
            val fd = android.system.Os.open(
                dir.absolutePath,
                android.system.OsConstants.O_RDONLY,
                0,
            )
            try {
                android.system.Os.fsync(fd)
            } finally {
                android.system.Os.close(fd)
            }
        } catch (t: Exception) {
            logger?.warn(TAG, "Media dir sync failed: ${t.typeDisplayName()}")
        }
    }

    /**
     * Resolves [ref] and verifies it is a proper descendant of one of
     * [roots] (canonical paths, so `..`/symlink tricks cannot escape);
     * null otherwise. The roots themselves (directories) never resolve.
     */
    private fun privateFile(ref: String, vararg roots: File): File? {
        val candidate = File(ref).canonicalFile
        val inside = roots.any { root ->
            val rootPath = root.canonicalFile.path
            candidate.path.startsWith(rootPath + File.separator)
        }
        return if (inside) candidate else null
    }

    private data class ImageInfo(val mimeType: String, val widthPx: Int?, val heightPx: Int?)

    /**
     * Reads dimensions/mime and verifies the bytes actually decode.
     * Dimensions are reported in displayed orientation (EXIF rotation
     * applied) so UI/library math matches what the user sees; pixel data
     * itself is never modified.
     *
     * Bounds-only checks are not enough: a truncated JPEG (valid header,
     * corrupt scan data) or a PNG with a valid IHDR and no IDAT would pass
     * and register as a permanently blank library item. So after the bounds
     * pass we additionally run a *sampled* decode (bounded to ~1024px on the
     * long edge, so validation itself cannot OOM) and reject when no bitmap
     * comes back. Crafted huge-header files (e.g. 50000x50000 in a tiny PNG)
     * are rejected by a pixel cap before any decode is attempted.
     */
    private fun readImageInfo(file: File): ImageInfo? {
        if (file.length() <= 0L) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        if (bounds.outWidth.toLong() * bounds.outHeight.toLong() > MAX_IMAGE_PIXELS) return null

        // JPEG structural completeness: a JPEG truncated near the end of
        // its scan still returns a partial bitmap from decodeFile (verified
        // on SM-A015F: 90%-truncated JPEG accepted pre-fix), which would
        // register a half-written image — the sampled decode below cannot
        // catch that, so the scan structure is validated separately: a
        // complete JPEG's main scan terminates with the EOI marker FF D9.
        if (bounds.outMimeType == "image/jpeg" && !hasCompleteJpegScan(file)) return null

        // Decodability check at a bounded sample size (never full-res).
        var sampleSize = 1
        while (sampleSize < MAX_SAMPLE_SIZE &&
            (bounds.outWidth / sampleSize > MAX_DECODE_DIMENSION_PX ||
                bounds.outHeight / sampleSize > MAX_DECODE_DIMENSION_PX)
        ) {
            sampleSize *= 2
        }
        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOptions) ?: return null
        decoded.recycle()

        val mime = bounds.outMimeType ?: "image/jpeg"
        var width = bounds.outWidth
        var height = bounds.outHeight
        // Exception-only containment: an Error (OOM) parsing crafted EXIF
        // must propagate per the kernel contract, not silently report
        // un-swapped dimensions.
        try {
            val exif = ExifInterface(file)
            val orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
            if (orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
                orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                orientation == ExifInterface.ORIENTATION_TRANSVERSE
            ) {
                val swap = width
                width = height
                height = swap
            }
        } catch (t: Exception) {
            // EXIF unreadable: report un-swapped dimensions (best effort).
        }
        return ImageInfo(mime, width, height)
    }

    /**
     * Structural JPEG completeness check: true when the file's main image
     * scan terminates with the EOI marker (`FF D9`).
     *
     * The marker segments are walked from SOI, skipping segment payloads
     * (APPn/COM/DQT/DHT/…) via their length fields; at each SOS the
     * entropy-coded data is scanned for the next *real* marker (stuffed
     * `FF 00` bytes, `FF D0..D7` restart markers and `FF` fill bytes are
     * data, not structure), and the walk continues until EOI:
     *
     *  - Post-EOI trailers of ANY content and size are accepted: bytes
     *    after the main EOI are never inspected. The previous tail check
     *    rejected valid JPEGs carrying non-zero or >8 KiB trailers.
     *  - A truncated write is rejected: EOF before the EOI means the scan
     *    never terminated (90%-truncation rejection is preserved).
     *  - An EXIF thumbnail is a complete JPEG embedded inside the APP1
     *    segment, so its EOI lies BEFORE the main SOS and is skipped by
     *    the segment walk. A pure backward/tail scan for `FF D9` cannot
     *    distinguish a thumbnail EOI from the main EOI and would
     *    false-accept a truncated file that still contains its thumbnail —
     *    which is why the validation is structure-aware instead.
     *
     * Progressive (multi-scan) JPEGs are handled: each scan hands the walk
     * back at its terminating marker until EOI is reached.
     */
    private fun hasCompleteJpegScan(file: File): Boolean = try {
        RandomAccessFile(file, "r").use { raf ->
            val length = raf.length()
            if (length < 4L) return@use false
            raf.seek(0)
            // SOI (FF D8) — no image without it.
            if (raf.readUnsignedByte() != 0xFF || raf.readUnsignedByte() != 0xD8) return@use false

            var pos = 2L // offset of the next marker's 0xFF prefix
            val chunk = ByteArray(JPEG_SCAN_CHUNK_BYTES)
            while (pos < length) {
                // Marker header: 0xFF prefix, tolerated 0xFF fill bytes, then the code.
                raf.seek(pos)
                if (raf.readUnsignedByte() != 0xFF) return@use false
                var codeOffset = pos + 1
                var code = raf.readUnsignedByte()
                while (code == 0xFF) {
                    codeOffset++
                    if (codeOffset >= length) return@use false
                    code = raf.readUnsignedByte()
                }
                when (code) {
                    0xD9 -> return@use true // EOI — the main image is complete
                    0xD8, 0x01, in 0xD0..0xD7 -> pos = codeOffset + 1 // standalone markers, no length
                    0x00 -> return@use false // stuffed byte outside scan data: malformed
                    0xDA -> {
                        // SOS: length-bearing header, then entropy-coded data.
                        if (codeOffset + 2 >= length) return@use false
                        raf.seek(codeOffset + 1)
                        val headerLength = raf.readUnsignedShort()
                        if (headerLength < 2) return@use false
                        pos = scanEntropyData(raf, codeOffset + 1 + headerLength, length, chunk)
                            ?: return@use false // EOF: the scan never terminated (truncated)
                    }
                    else -> {
                        // Length-bearing segment (APPn, COM, DQT, DHT, SOF…):
                        // skip the payload — an EXIF thumbnail's own EOI lives
                        // inside APP1 and must never read as the main EOI.
                        if (codeOffset + 2 >= length) return@use false
                        raf.seek(codeOffset + 1)
                        val segmentLength = raf.readUnsignedShort()
                        if (segmentLength < 2) return@use false
                        pos = codeOffset + 1 + segmentLength
                    }
                }
            }
            false // EOF before EOI
        }
    } catch (t: Exception) {
        // Unreadable/malformed structure: treat as incomplete (caller rejects).
        false
    }

    /**
     * Scans entropy-coded data from [from] for the next REAL marker,
     * returning the offset of its 0xFF prefix, or null on EOF. Per the
     * JPEG spec a 0xFF in scan data is followed by `00` (stuffed data
     * byte) or a marker code; restart markers (`FF D0..D7`) are standalone
     * and scan data resumes after them, so only any other code terminates
     * the scan.
     */
    private fun scanEntropyData(
        raf: RandomAccessFile,
        from: Long,
        length: Long,
        chunk: ByteArray,
    ): Long? {
        var pos = from
        var prevFF = false
        while (pos < length) {
            raf.seek(pos)
            val read = raf.read(chunk, 0, minOf(chunk.size.toLong(), length - pos).toInt())
            if (read <= 0) return null
            for (i in 0 until read) {
                val b = chunk[i].toInt() and 0xFF
                if (prevFF) {
                    when (b) {
                        0x00 -> prevFF = false // stuffed data byte
                        in 0xD0..0xD7 -> prevFF = false // restart marker (standalone)
                        0xFF -> Unit // fill byte: the marker prefix is still pending
                        else -> return pos + i - 1 // real marker starts at the preceding 0xFF
                    }
                } else if (b == 0xFF) {
                    prevFF = true
                }
            }
            pos += read
        }
        return null
    }

    private class TooLargeException(maxBytes: Long) :
        IllegalStateException("Image exceeds $maxBytes bytes")

    private class GenericTooLargeException(maxBytes: Long) :
        IllegalStateException("File exceeds $maxBytes bytes")

    private class NotAnImageException : IllegalStateException("Bytes are not a decodable image")

    private fun unsupportedType(): AppError = AppError.Business(
        code = "ERR_FILE_UNSUPPORTED_TYPE",
        message = "Only image files can be imported",
        userFacingKey = "media_error_unsupported_type",
    )

    private fun filesError(t: Throwable): AppError {
        if (t is CancellationException) throw t
        return when (t) {
            // Fixed messages only (class name for the generic branch):
            // AppError.message is documented PII-free — raw throwable
            // messages can embed absolute private paths.
            is TooLargeException -> AppError.Business(
                code = "ERR_FILE_TOO_LARGE",
                message = "Image exceeds size cap",
                userFacingKey = "media_error_too_large",
            )
            is NotAnImageException -> AppError.Business(
                code = "ERR_FILE_NOT_AN_IMAGE",
                message = "Bytes are not a decodable image",
                userFacingKey = "media_error_unsupported_type",
            )
            is GenericTooLargeException -> AppError.Business(
                code = "ERR_FILE_TOO_LARGE",
                message = "File exceeds size cap",
                userFacingKey = "media_error_too_large",
            )
            else -> AppError.System(
                code = "ERR_FILE_IO_FAILED",
                message = t.typeDisplayName(),
                subsystem = AppError.Subsystem.FILES,
                cause = t,
            )
        }
    }

    private companion object {
        const val TAG = "AppFileStore"
        const val MEDIA_DIR = "media"
        const val TMP_DIR = "tmp"
        const val SURVEY_DIR = "survey"

        /** Reject crafted huge-header images before decoding (64 MP). */
        const val MAX_IMAGE_PIXELS: Long = 64L * 1024 * 1024

        /** Sampled-validation decode bounds (long edge, px). */
        const val MAX_DECODE_DIMENSION_PX = 1024
        const val MAX_SAMPLE_SIZE = 64

        /** Files younger than this are never reported as sweepable orphans. */
        const val ORPHAN_GRACE_MS = 60_000L

        /**
         * File-name prefix for promoted generic blobs (see promoteBlob).
         * Also the exemption marker for listMediaRefs: blobs share the media
         * directory but must never be listed as media orphans.
         */
        const val BLOB_NAME_PREFIX = "blob_"

        /** Read chunk for the entropy-data scan in hasCompleteJpegScan. */
        const val JPEG_SCAN_CHUNK_BYTES = 64 * 1024

        /**
         * Consecutive zero-length reads tolerated from a caller stream
         * before the copy fails typed: the InputStream contract requires
         * blocking reads for len > 0, so an unbounded run is a wedged or
         * contract-violating stream, not data.
         */
        const val MAX_CONSECUTIVE_ZERO_READS = 1000

    }
}
