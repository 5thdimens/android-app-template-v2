package com.template.core.files

import android.content.Context
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.foundation.error.AppError
import com.template.core.foundation.log.Logger
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.foundation.result.runCatchingAppErrorAsync
import com.template.core.foundation.time.Clock
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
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

    override suspend fun saveImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> = withContext(dispatchers.io) {
        if (mimeType != null && !mimeType.trim().lowercase(Locale.ROOT).startsWith("image/")) {
            return@withContext Result.Failure(unsupportedType())
        }
        runCatchingAppErrorAsync(errorFactory = ::filesError) {
            val temp = File(tmpDir, "import_${UUID.randomUUID()}.tmp")
            var total = 0L
            try {
                // A blocking read() does not observe coroutine cancellation:
                // run the copy inside a cancellable continuation whose hook
                // closes the source, unblocking a wedged read promptly; the
                // loop also re-checks activity between reads. The partial
                // temp file is removed on every failure path below. The
                // close runs on its own daemon thread: it can block, and
                // the cancelling thread must not wait for it.
                suspendCancellableCoroutine<Unit> { continuation ->
                    continuation.invokeOnCancellation {
                        Thread { runCatching { input.close() } }
                            .apply { isDaemon = true; name = "ImportStreamClose" }
                            .start()
                    }
                    try {
                        temp.outputStream().use { out ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                continuation.context.ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                if (read == 0) continue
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
            } catch (t: Throwable) {
                temp.delete()
                throw t
            }

            // Blocking validation does not observe cancellation between
            // steps: re-check before promoting (a cancel here discards the
            // temp via the caller's sweep) and again right after (below).
            currentCoroutineContext().ensureActive()
            val info = readImageInfo(temp)
                ?: run {
                    temp.delete()
                    throw NotAnImageException()
                }
            val promoted = try {
                promote(temp, info.mimeType)
            } catch (t: Throwable) {
                temp.delete()
                throw t
            }
            // Cancelled during decode/promote: execution reached completion
            // anyway, but the result is discarded — remove the promoted dest
            // (callers only know the temp ref, which no longer exists).
            try {
                currentCoroutineContext().ensureActive()
            } catch (t: CancellationException) {
                promoted.delete()
                throw t
            }
            StoredFile(
                ref = promoted.absolutePath,
                mimeType = info.mimeType,
                sizeBytes = promoted.length(),
                widthPx = info.widthPx,
                heightPx = info.heightPx,
            )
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
                try {
                    currentCoroutineContext().ensureActive()
                } catch (t: CancellationException) {
                    promoted.delete()
                    throw t
                }
                StoredFile(
                    ref = promoted.absolutePath,
                    mimeType = info.mimeType,
                    sizeBytes = promoted.length(),
                    widthPx = info.widthPx,
                    heightPx = info.heightPx,
                )
            }
        }

    override suspend fun delete(ref: String): AppResult<Unit> =
        withContext(dispatchers.io) {
            runCatchingAppErrorAsync(errorFactory = ::filesError) {
                // Deletion is confined to the media/temp areas for the same
                // reason: no ref may ever remove another private file
                // (e.g. DataStore) that happens to share the filesDir tree.
                val target = privateFile(ref, mediaDir, tmpDir)
                if (target == null) {
                    // Refused (outside media/tmp, incl. symlink escapes):
                    // the file deliberately survives. Logged without the
                    // path (only the bare file name is safe to record).
                    // Idempotent Success: the refusal is the contract.
                    logger?.warn(TAG, "Refusing delete outside media/tmp: ${File(ref).name}")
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
                    logger?.warn(TAG, "Delete returned false for media/tmp file: ${target.name}")
                    throw IllegalStateException("Delete failed for media/tmp file: ${target.name}")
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
                    .map { it.absolutePath }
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

    /** Moves [source] into the media area under a fresh deterministic name. */
    private fun promote(source: File, mimeType: String): File {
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
        val dest = File(mediaDir, "img_${clock.now().toEpochMilli()}_${UUID.randomUUID()}.$extension")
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
        return dest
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

    private class TooLargeException(maxBytes: Long) :
        IllegalStateException("Image exceeds $maxBytes bytes")

    private class NotAnImageException : IllegalStateException("Bytes are not a decodable image")

    private fun unsupportedType(): AppError = AppError.Business(
        code = "ERR_FILE_UNSUPPORTED_TYPE",
        message = "Only image files can be imported",
        userFacingKey = "media_error_unsupported_type",
    )

    private fun filesError(t: Throwable): AppError {
        if (t is CancellationException) throw t
        return when (t) {
            is TooLargeException -> AppError.Business(
                code = "ERR_FILE_TOO_LARGE",
                message = t.message ?: "Image too large",
                userFacingKey = "media_error_too_large",
            )
            is NotAnImageException -> AppError.Business(
                code = "ERR_FILE_NOT_AN_IMAGE",
                message = t.message ?: "Not an image",
                userFacingKey = "media_error_unsupported_type",
            )
            else -> AppError.System(
                code = "ERR_FILE_IO_FAILED",
                message = t.message ?: t.javaClass.simpleName,
                subsystem = AppError.Subsystem.FILES,
                cause = t,
            )
        }
    }

    private companion object {
        const val TAG = "AppFileStore"
        const val MEDIA_DIR = "media"
        const val TMP_DIR = "tmp"

        /** Reject crafted huge-header images before decoding (64 MP). */
        const val MAX_IMAGE_PIXELS: Long = 64L * 1024 * 1024

        /** Sampled-validation decode bounds (long edge, px). */
        const val MAX_DECODE_DIMENSION_PX = 1024
        const val MAX_SAMPLE_SIZE = 64

        /** Files younger than this are never reported as sweepable orphans. */
        const val ORPHAN_GRACE_MS = 60_000L

    }
}
