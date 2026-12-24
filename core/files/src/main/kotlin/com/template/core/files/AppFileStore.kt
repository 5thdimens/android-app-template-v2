package com.template.core.files

import android.content.Context
import android.graphics.BitmapFactory
import android.system.ErrnoException
import android.system.OsConstants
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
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

    // Internal test hook for observing ownership of the stream returned by
    // openReadStream. Production always uses the real FileInputStream opener.
    internal var inputStreamOpener: (File) -> InputStream = ::FileInputStream

    // Internal test seam run on the IO worker after delete's initial target
    // validation and immediately before its confirmation re-resolution.
    // Production leaves this null.
    internal var beforeDeleteRecheck: (() -> Unit)? = null

    // Internal test seam run on the IO worker after delete's final identity
    // confirmation and immediately before unlinking the confined entry.
    // Production leaves this null.
    internal var beforeDeleteUnlink: (() -> Unit)? = null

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
    ): AppResult<StoredFile> = withResourceHandoff<File, StoredFile>(
        cleanup = { file -> file.delete() },
    ) { handoff ->
        if (mimeType != null && !mimeType.trim().lowercase(Locale.ROOT).startsWith("image/")) {
            return@withResourceHandoff Result.Failure(unsupportedType())
        }
        runCatchingAppErrorAsync(errorFactory = ::filesError) {
            val temp = File(tmpDir, "import_${UUID.randomUUID()}.tmp")
            handoff.offer(temp)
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

            // Re-check cancellation between validation steps and promotion
            // (JPEG structural validation itself checks per segment/chunk).
            currentCoroutineContext().ensureActive()
            val info = readImageInfo(temp) ?: throw NotAnImageException()
            currentCoroutineContext().ensureActive()
            // Track both names until the outer caller accepts the result:
            // copy-promote can briefly have a source and destination, and
            // withContext can still discard this Success on cancellation.
            // The callback registers the destination immediately after the
            // move, before timestamp/durability work can fail.
            val promoted = promote(temp, info.mimeType, destDir(), onPromoted = handoff::offer)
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
        }
    }

    override suspend fun createTempFile(): AppResult<String> =
        withResourceHandoff<File, String>(cleanup = { file -> file.delete() }) { handoff ->
            runCatchingAppErrorAsync(errorFactory = ::filesError) {
                val temp = File(tmpDir, "capture_${UUID.randomUUID()}.tmp")
                val created = temp.createNewFile()
                // Offer only a file this call actually created; a collision
                // must not make cleanup delete somebody else's existing file.
                if (created) handoff.offer(temp)
                check(created) { "Cannot create temp capture file" }
                temp.absolutePath
            }
        }

    override suspend fun promoteTempFile(tempRef: String, mimeType: String): AppResult<StoredFile> =
        withResourceHandoff<File, StoredFile>(cleanup = { file -> file.delete() }) { handoff ->
            runCatchingAppErrorAsync(errorFactory = ::filesError) {
                // Only refs inside the temp area may be promoted: resolving
                // against the whole private root would let a stray ref move
                // (and thereby destroy) an unrelated private file.
                val temp = privateFile(tempRef, tmpDir)
                    ?: throw IllegalArgumentException("Temp ref outside private temp storage")
                if (!temp.isFile) throw IllegalStateException("Temp capture missing")
                // Same ceiling as imports (port contract): a capture from a
                // very-high-MP device must not bypass the single-image cap,
                // and an empty temp file is never a valid image.
                if (temp.length() <= 0L) throw NotAnImageException()
                if (temp.length() > FileStorePort.DEFAULT_MAX_BYTES) {
                    throw TooLargeException(FileStorePort.DEFAULT_MAX_BYTES)
                }

                // Same rule as saveImageStream: never promote bytes that do
                // not decode as an image — trusting the caller's mimeType
                // would register a permanently broken library item. Until a
                // promoted file exists, the temp remains caller-owned and is
                // deliberately not offered to the cleanup handoff.
                val info = readImageInfo(temp) ?: throw NotAnImageException()
                currentCoroutineContext().ensureActive()
                // Once the move produces a destination, the store owns it
                // until Success reaches the outer caller. Registering in the
                // move helper also covers Errors before this function returns,
                // and cancellation after the final activity check but before
                // withContext resumes that caller.
                val promoted = promote(temp, info.mimeType, onPromoted = handoff::offer)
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
            }
        }

    override suspend fun openReadStream(ref: String): AppResult<InputStream> =
        withResourceHandoff<InputStream, InputStream>(cleanup = { stream -> stream.close() }) { handoff ->
            runCatchingAppErrorAsync(errorFactory = ::filesError) {
                // Same confinement as delete/promote: media/tmp/survey only,
                // canonical-path checked, so no ref can read another private
                // file (DataStore, DB, logs) through this port.
                val target = privateFile(ref, mediaDir, tmpDir, surveyDir)
                    ?: throw IllegalArgumentException("Ref outside private storage")
                if (!target.isFile) throw IllegalStateException("Private file missing")
                val stream = inputStreamOpener(target)
                // If prompt cancellation discards the Success at the outer
                // withContext boundary, the caller never receives this stream
                // and the handoff closes it exactly once.
                handoff.offer(stream)
                stream
            }
        }

    /**
     * Saves at most [maxBytes] bytes (the boundary is inclusive). The caller
     * must retain this cap and pass it to the three-argument [promoteTempBlob]
     * overload so promotion enforces the same contract.
     */
    override suspend fun saveStreamToTemp(
        input: InputStream,
        maxBytes: Long,
    ): AppResult<StoredBlob> = withResourceHandoff<File, StoredBlob>(
        cleanup = { file -> file.delete() },
    ) { handoff ->
        runCatchingAppErrorAsync(errorFactory = ::filesError) {
            // Same cancellable-copy protocol as saveImageStreamTo (close the
            // source on a daemon thread so a wedged read unblocks; partial
            // temp deleted on every failure) minus image validation: generic
            // bytes are the caller's responsibility, the cap + SHA-256 are
            // the store's.
            val temp = File(tmpDir, "blob_${UUID.randomUUID()}.tmp")
            handoff.offer(temp)
            val digest = MessageDigest.getInstance("SHA-256")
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
        }
    }

    /**
     * Port-compatible blob promotion using [RemoteFilePort.DEFAULT_MAX_BYTES].
     * Callers with a custom download cap should use the three-argument
     * overload and pass the same cap given to [saveStreamToTemp].
     */
    override suspend fun promoteTempBlob(
        tempRef: String,
        mimeType: String,
    ): AppResult<StoredBlob> = promoteTempBlob(
        tempRef = tempRef,
        mimeType = mimeType,
        maxBytes = RemoteFilePort.DEFAULT_MAX_BYTES,
    )

    /**
     * Moves a temp blob into permanent storage, enforcing [maxBytes] as an
     * inclusive ceiling just like [saveStreamToTemp]. The caller must retain
     * and reuse the download/save cap, and must not mutate the writable temp
     * ref during promotion; promotion does not substitute the 100 MiB default
     * for a caller-specific cap. Before the move, Failure
     * leaves the temp caller-owned. After the move, the store cleans the
     * promoted file unless a Success is delivered across the cancellation
     * boundary. Bytes are NOT decoded: the caller vouches for them.
     */
    override suspend fun promoteTempBlob(
        tempRef: String,
        mimeType: String,
        maxBytes: Long,
    ): AppResult<StoredBlob> = withResourceHandoff<File, StoredBlob>(
        cleanup = { file -> file.delete() },
    ) { handoff ->
        runCatchingAppErrorAsync(errorFactory = ::filesError) {
            // Temp-area confinement + the caller's download ceiling (not the
            // 25 MiB image ceiling) apply because generic blobs are not images.
            val normalizedMime = mimeType.trim().lowercase(Locale.ROOT)
            if (!normalizedMime.isGenericMimeType()) {
                throw IllegalArgumentException("Malformed MIME type")
            }
            val temp = privateFile(tempRef, tmpDir)
                ?: throw IllegalArgumentException("Temp ref outside private temp storage")
            if (!temp.isFile) throw IllegalStateException("Temp blob missing")
            if (temp.length() <= 0L) throw IllegalStateException("Empty temp blob")
            if (temp.length() > maxBytes) {
                throw GenericTooLargeException(maxBytes)
            }
            currentCoroutineContext().ensureActive()
            // blob_* files are exempt from the media orphan sweep, so an
            // unclaimed promoted destination must be removed by this handoff.
            // Register immediately after the move, before hashing/sync Errors.
            val promoted = promoteBlob(temp, normalizedMime, onPromoted = handoff::offer)
            currentCoroutineContext().ensureActive()
            // The temp ref is writable by callers. Bound the hash read and
            // recheck the promoted length so growth during/after the move is
            // not accepted merely because the pre-move check passed. The
            // handoff already owns [promoted] and removes it on this Failure.
            val sizeBeforeHash = promoted.length()
            if (sizeBeforeHash <= 0L) throw IllegalStateException("Empty temp blob")
            if (sizeBeforeHash > maxBytes) throw GenericTooLargeException(maxBytes)
            val (sha256, hashedBytes) = sha256Hex(promoted, maxBytes)
            if (hashedBytes != sizeBeforeHash) {
                throw IllegalStateException("Blob changed during promotion")
            }
            val promotedSize = promoted.length()
            if (promotedSize > maxBytes) throw GenericTooLargeException(maxBytes)
            if (promotedSize != sizeBeforeHash) {
                throw IllegalStateException("Blob changed during promotion")
            }
            val stored = StoredBlob(
                ref = promoted.absolutePath,
                mimeType = normalizedMime,
                sizeBytes = promotedSize,
                sha256 = sha256,
            )
            currentCoroutineContext().ensureActive()
            val finalSize = promoted.length()
            if (finalSize > maxBytes) throw GenericTooLargeException(maxBytes)
            if (finalSize != promotedSize) {
                throw IllegalStateException("Blob changed during promotion")
            }
            stored
        }
    }

    override suspend fun delete(ref: String): AppResult<Unit> =
        withContext(dispatchers.io) {
            runCatchingAppErrorAsync(errorFactory = ::filesError) {
                // Deletion is confined to the media/temp areas for the same
                // reason: no ref may ever remove another private file
                // (e.g. DataStore) that happens to share the filesDir tree.
                val requested = File(ref)
                val roots = arrayOf(mediaDir, tmpDir, surveyDir)
                val target = deleteTarget(requested, *roots)
                if (target == null) {
                    // Refused (outside media/tmp, incl. symlink escapes):
                    // the file deliberately survives. Logged without the
                    // path (only the bare file name is safe to record).
                    // Idempotent Success: the refusal is the contract.
                    logger?.warn(TAG, "Refusing delete outside media/tmp/survey: ${File(ref).name}")
                } else {
                    // Inside media/tmp/survey but not a file (a non-symlink
                    // directory ref): never delete recursively — surface as
                    // Failure so the caller's sweep/retry logic does not read
                    // it as healed. A confined symlink alias is unlinked
                    // safely without deleting its target, even when that
                    // target is a directory.
                    requireDeletableTarget(target)
                    beforeDeleteRecheck?.invoke()
                    // Identity preflight and deletion are separate operations.
                    // Re-resolve immediately before touching the directory
                    // entry; an alias retargeted (or an entry replaced by a
                    // directory/file/alias) in between must fail closed, not
                    // delete its new target or a non-file ref.
                    val confirmed = deleteTarget(requested, *roots)
                    if (confirmed == null ||
                        confirmed.resolved.path != target.resolved.path ||
                        confirmed.isSymbolicLink != target.isSymbolicLink
                    ) {
                        logger?.warn(TAG, "Refusing delete after ref identity changed: ${requested.name}")
                        throw IllegalStateException("Ref identity changed during delete")
                    }
                    requireDeletableTarget(confirmed)
                    // Delete the canonical-parent entry derived during
                    // validation, not the raw caller path: a retargeted parent
                    // symlink must not redirect NIO deletion outside the roots.
                    // NIO deletion does not follow a final symlink and is
                    // idempotent for an already-missing regular file, so an
                    // internal or broken confined alias is unlinked without
                    // deleting its target. Ordinary refs returned by this store
                    // are already canonical and behave as before.
                    beforeDeleteUnlink?.invoke()
                    Files.deleteIfExists(confirmed.entry.toPath())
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

    /**
     * Age-independent, media-confined existence with an explicit unknown
     * state. Canonicalization, directory initialization, permission and other
     * storage failures become typed Failure results; only a confirmed missing
     * path or a confirmed non-regular file produces Success(false).
     */
    override suspend fun existsResult(ref: String): AppResult<Boolean> =
        withContext(dispatchers.io) {
            runCatchingAppErrorAsync(errorFactory = ::filesError) {
                val target = privateFile(ref, mediaDir)
                    ?: throw IllegalArgumentException("Ref outside private media storage")
                val attributes = readAttributesIfExists(target)
                attributes != null && attributes.isRegularFile
            }
        }

    /**
     * Source-compatible legacy adapter. Ownership code uses [existsResult];
     * uncertainty fails closed as `true`, never as absence.
     */
    @Deprecated("Use existsResult for ownership and failure-aware existence checks")
    override suspend fun exists(ref: String): Boolean =
        when (val result = existsResult(ref)) {
            is Result.Success -> result.value
            is Result.Failure -> true
        }

    /**
     * Media ownership identity for the repository sweep. Both refs must
     * resolve inside the permanent media area; outside-pointing symlinks and
     * other confinement failures are Failure, never a distinctness proof.
     * Canonical-path equality covers symlink aliases. For different canonical
     * paths, confirmed missing paths are distinct, while two live paths use
     * [Files.isSameFile] to cover hard links as well. Resolution/IO failures
     * propagate as Failure so the repository preserves files and retries.
     */
    override suspend fun sameFile(firstRef: String, secondRef: String): AppResult<Boolean> =
        withContext(dispatchers.io) {
            runCatchingAppErrorAsync(errorFactory = ::filesError) {
                val first = privateFile(firstRef, mediaDir)
                    ?: throw RefOutsideStorageException("First ref outside private media storage")
                val second = privateFile(secondRef, mediaDir)
                    ?: throw RefOutsideStorageException("Second ref outside private media storage")
                // Read attributes even for equal canonical paths: a storage
                // permission failure must not be hidden by a path shortcut.
                val firstAttributes = readAttributesIfExists(first)
                val secondAttributes = readAttributesIfExists(second)
                if (first.path == second.path) {
                    // Canonical identity is sufficient for symlink aliases.
                    // Confirmed absence is not an identity-resolution error;
                    // the subsequent existence/delete phase handles it.
                    true
                } else if (firstAttributes == null || secondAttributes == null) {
                    // A confirmed missing path cannot own the other live
                    // path. This also lets a dangling row coexist with an
                    // unrelated orphan without retrying forever.
                    false
                } else {
                    Files.isSameFile(first.toPath(), second.toPath())
                }
            }
        }

    override suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit> =
        withContext(dispatchers.io) {
            runCatchingAppErrorAsync(errorFactory = ::filesError) {
                val files = tmpDir.listFiles()
                    ?: throw IllegalStateException("Cannot list temp directory")
                for (file in files) {
                    if (file.lastModified() >= olderThan.toEpochMilli()) continue
                    val path = file.toPath()
                    if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue
                    try {
                        Files.deleteIfExists(path)
                    } catch (t: NoSuchFileException) {
                        // Removed concurrently — already gone.
                    } catch (t: Exception) {
                        if (t is CancellationException) throw t
                        // Genuine stale file we could not remove: Failure so
                        // the repository sweep retries on a later collection.
                        logger?.warn(TAG, "Stale temp delete returned false: ${file.name}")
                        throw IllegalStateException("Stale temp delete failed: ${file.name}", t)
                    }
                }
                Unit
            }
        }

    // -- internals ----------------------------------------------------------

    /**
     * Owns resources produced on the IO worker until the outer caller either
     * accepts a Success or the operation ends without delivering one.
     *
     * [withContext] has prompt-cancellation semantics: its block can compute a
     * value, yet cancellation can win before the outer caller resumes and the
     * value is then discarded. Offering only inside the IO block is therefore
     * insufficient. This handoff keeps the resource reachable outside that
     * block. [transfer] is called only after [withContext] returns Success;
     * every other exit atomically claims the pending resources for cleanup.
     *
     * The atomic getAndSet makes terminal ownership transfer/cleanup a
     * one-time claim. Structured concurrency prevents [offer] from racing the
     * outer terminal claim: withContext cannot resume its caller until the
     * producer has exited.
     */
    private class ResourceHandoff<T : Any> {
        private val pending = AtomicReference<List<T>>(emptyList())

        fun offer(resource: T) {
            pending.updateAndGet { current -> current + resource }
        }

        fun transfer() {
            pending.getAndSet(emptyList())
        }

        fun cleanup(cleanup: (T) -> Unit, primary: Throwable? = null) {
            val resources = pending.getAndSet(emptyList())
            for (resource in resources.asReversed()) {
                try {
                    cleanup(resource)
                } catch (cleanupError: Throwable) {
                    // Never replace the operation's Failure/cancellation/Error
                    // with a secondary close/delete failure. There is no
                    // throwable to enrich on a normally returned Failure, so
                    // best-effort cleanup is simply completed there.
                    if (primary != null && cleanupError !== primary) {
                        try {
                            primary.addSuppressed(cleanupError)
                        } catch (_: Throwable) {
                            // Even suppressed-exception bookkeeping must not
                            // mask the primary outcome (for example under OOM).
                        }
                    }
                }
            }
        }
    }

    private suspend fun <T : Any, R> withResourceHandoff(
        cleanup: (T) -> Unit,
        producer: suspend (ResourceHandoff<T>) -> AppResult<R>,
    ): AppResult<R> {
        val handoff = ResourceHandoff<T>()
        try {
            val result = withContext(dispatchers.io) {
                try {
                    val produced = producer(handoff)
                    // Ordinary Failure cleanup stays on the IO worker. The
                    // outer fallback below becomes a no-op via the same atomic
                    // one-time claim if prompt cancellation races this return.
                    if (produced !is Result.Success) handoff.cleanup(cleanup)
                    produced
                } catch (t: Throwable) {
                    // In-block cancellation/Error cleanup also stays on IO.
                    // If cancellation instead wins after a computed Success,
                    // only the outer catch below still owns the pending resource.
                    handoff.cleanup(cleanup, primary = t)
                    throw t
                }
            }
            if (result is Result.Success) {
                // Normal return from withContext is the ownership-transfer
                // linearization point: the caller is about to receive the
                // Success, so none of these resources may be cleaned here.
                handoff.transfer()
            } else {
                // Cleanup is blocking file IO: never on the caller's
                // dispatcher (may be Main) unbounded.
                withContext(NonCancellable + dispatchers.io) { handoff.cleanup(cleanup) }
            }
            return result
        } catch (t: Throwable) {
            // Includes prompt cancellation that discarded an already-computed
            // Success, plus Errors not mapped by runCatchingAppErrorAsync.
            // Same rule: the discarded-Success cleanup runs on IO under
            // NonCancellable, never synchronously on the caller's thread
            // (a stalled delete there would block Main uninterruptibly).
            try {
                withContext(NonCancellable + dispatchers.io) {
                    handoff.cleanup(cleanup, primary = t)
                }
            } catch (_: Throwable) {
                // Dispatch itself failed; the primary outcome must not be
                // masked by a secondary cleanup-dispatch failure.
            }
            throw t
        }
    }

    /**
     * Moves [source] into [destDir] under a fresh deterministic name. [onPromoted]
     * runs immediately after the move so the caller's ownership handoff covers
     * every subsequent timestamp/durability failure as well as outer cancellation.
     */
    private fun promote(
        source: File,
        mimeType: String,
        destDir: File = mediaDir,
        onPromoted: (File) -> Unit,
    ): File {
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
        if (source.renameTo(dest)) {
            onPromoted(dest)
        } else {
            try {
                source.copyTo(dest, overwrite = true)
            } catch (t: Throwable) {
                // Never leave a partial destination behind a failed copy.
                runCatching { dest.delete() }
                throw t
            }
            onPromoted(dest)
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
            // The destination is already in the caller's handoff, which
            // deletes it without replacing this primary failure.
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
    private fun promoteBlob(
        source: File,
        normalizedMimeType: String,
        onPromoted: (File) -> Unit,
    ): File {
        val subtype = normalizedMimeType.substringAfter('/', "")
        val extension = subtype.filter { it.isLetterOrDigit() }.take(10)
            .ifEmpty { "bin" }
        val dest = File(mediaDir, "${BLOB_NAME_PREFIX}${clock.now().toEpochMilli()}_${UUID.randomUUID()}.$extension")
        if (source.renameTo(dest)) {
            onPromoted(dest)
        } else {
            try {
                source.copyTo(dest, overwrite = true)
            } catch (t: Throwable) {
                runCatching { dest.delete() }
                throw t
            }
            onPromoted(dest)
            if (!source.delete()) {
                logger?.warn(TAG, "Temp blob source delete returned false after copy-promote")
            }
        }
        if (!dest.setLastModified(clock.now().toEpochMilli())) {
            // The destination is already in the caller's handoff, which
            // deletes it without replacing this primary failure.
            throw IllegalStateException("Cannot set promotion timestamp")
        }
        syncFileDurably(dest)
        syncDirDurably(mediaDir)
        return dest
    }

    /**
     * Streaming SHA-256 hex of [file] (never loads the whole blob). When
     * [maxBytes] is supplied, reading stops with the same typed cap failure
     * as soon as the stream exceeds that inclusive boundary.
     */
    private fun sha256Hex(file: File, maxBytes: Long? = null): Pair<String, Long> {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        FileInputStream(file).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) {
                    total += read
                    if (maxBytes != null && total > maxBytes) {
                        throw GenericTooLargeException(maxBytes)
                    }
                    digest.update(buffer, 0, read)
                }
            }
        }
        return digest.digest().toHex() to total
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
     * Reads attributes only when absence is confirmed. `null` means the path
     * is known not to exist; permission, loop, and other IO failures throw and
     * are converted to Failure by the calling port method. The notExists
     * precheck also handles providers that report absence without throwing.
     */
    private fun readAttributesIfExists(file: File): BasicFileAttributes? {
        val path = file.toPath()
        if (Files.notExists(path)) return null
        return try {
            Files.readAttributes(path, BasicFileAttributes::class.java)
        } catch (_: NoSuchFileException) {
            null
        }
    }

    /** Returns the final link target, or null for a non-link directory entry. */
    private fun readSymbolicLinkOrNull(path: java.nio.file.Path): String? {
        if (!Files.isSymbolicLink(path)) return null
        // Resolution/permission/loop failures propagate as uncertainty; they
        // must never be reinterpreted as a regular-file proof.
        return Files.readSymbolicLink(path).toString()
    }

    private data class DeleteTarget(
        /** Canonical-parent directory entry that can be unlinked safely. */
        val entry: File,
        /** Final symlink target (or the canonical entry itself), confined to roots. */
        val resolved: File,
        /** True when [entry] itself is a final symlink alias. */
        val isSymbolicLink: Boolean,
    )

    /**
     * Rejects a non-symlink directory target before deletion; confined
     * symlink aliases (even to directories) are unlinked without touching
     * their targets. Already-missing entries remain idempotent.
     */
    private fun requireDeletableTarget(target: DeleteTarget) {
        if (!target.isSymbolicLink &&
            readAttributesIfExists(target.resolved)?.isRegularFile == false
        ) {
            throw IllegalStateException("Refusing to delete non-file ref: ${target.resolved.name}")
        }
    }

    /**
     * Delete-specific confinement that explicitly resolves a FINAL symlink.
     * File.canonicalFile behavior is not sufficient as a no-follow deletion
     * boundary on every runtime: read the link itself, resolve its target
     * relative to the link's parent, and confine that target. The returned
     * [DeleteTarget.entry] keeps the canonical parent directory so a later
     * parent-symlink retarget cannot redirect unlinking outside the roots,
     * while [DeleteTarget.resolved] carries the target identity used by the
     * pre-delete recheck.
     */
    private fun deleteTarget(requested: File, vararg roots: File): DeleteTarget? {
        val parent = requested.absoluteFile.parentFile?.canonicalFile ?: return null
        val entry = File(parent, requested.name)
        val entryInside = roots.any { root ->
            entry.path.startsWith(root.canonicalFile.path + File.separator)
        }
        if (!entryInside) return null
        val entryPath = entry.toPath()
        val linkTarget = readSymbolicLinkOrNull(entryPath)
        val resolved = if (linkTarget != null) {
            val link = File(linkTarget).toPath()
            val target = if (link.isAbsolute) {
                link
            } else {
                entryPath.parent?.resolve(link) ?: link
            }
            target.toFile().canonicalFile
        } else {
            entry.canonicalFile
        }
        val inside = roots.any { root ->
            val rootPath = root.canonicalFile.path
            resolved.path.startsWith(rootPath + File.separator)
        }
        return if (inside) DeleteTarget(entry, resolved, isSymbolicLink = linkTarget != null) else null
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
    private suspend fun readImageInfo(file: File): ImageInfo? {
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
        currentCoroutineContext().ensureActive()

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
    private suspend fun hasCompleteJpegScan(file: File): Boolean = RandomAccessFile(file, "r").use { raf ->
        val length = raf.length()
        if (length < 4L) return@use false
        // Page-cached reader: header/marker byte reads come from a 64 KiB page
        // instead of per-byte lseek+read syscalls on unbuffered RandomAccessFile.
        // I/O exceptions intentionally propagate to filesError (real read/fd
        // failures are I/O errors, not malformed image bytes), and cancellation
        // is checked periodically and rethrown via ensureActive().
        val reader = BufferedJpegReader(raf, length)
        if (reader.readByte() != 0xFF || reader.readByte() != 0xD8) return@use false

        var pos = 2L // offset of the next marker's 0xFF prefix
        val chunk = ByteArray(JPEG_SCAN_CHUNK_BYTES)
        var segments = 0
        while (pos < length) {
            if (segments++ and 0x3F == 0) currentCoroutineContext().ensureActive()
            // Marker header: 0xFF prefix, tolerated 0xFF fill bytes, then the code.
            reader.position = pos
            if (reader.readByte() != 0xFF) return@use false
            var codeOffset = pos + 1
            var code = reader.readByte()
            while (code == 0xFF) {
                codeOffset++
                if (codeOffset >= length) return@use false
                code = reader.readByte()
            }
            when (code) {
                -1 -> return@use false // EOF before marker code
                0xD9 -> return@use true // EOI — the main image is complete
                0xD8, 0x01, in 0xD0..0xD7 -> pos = codeOffset + 1 // standalone markers, no length
                0x00 -> return@use false // stuffed byte outside scan data: malformed
                0xDA -> {
                    // SOS: length-bearing header, then entropy-coded data.
                    if (codeOffset + 2 >= length) return@use false
                    reader.position = codeOffset + 1
                    val headerLength = reader.readUnsignedShort()
                    if (headerLength < 2) return@use false
                    pos = scanEntropyData(reader, codeOffset + 1 + headerLength, length, chunk)
                        ?: return@use false // EOF: the scan never terminated (truncated)
                }
                else -> {
                    // Length-bearing segment (APPn, COM, DQT, DHT, SOF…):
                    // skip the payload — an EXIF thumbnail's own EOI lives
                    // inside APP1 and must never read as the main EOI.
                    if (codeOffset + 2 >= length) return@use false
                    reader.position = codeOffset + 1
                    val segmentLength = reader.readUnsignedShort()
                    if (segmentLength < 2) return@use false
                    pos = codeOffset + 1 + segmentLength
                }
            }
        }
        false // EOF before EOI
    }

    /**
     * Scans entropy-coded data from [from] for the next REAL marker,
     * returning the offset of its 0xFF prefix, or null on EOF. Per the
     * JPEG spec a 0xFF in scan data is followed by `00` (stuffed data
     * byte) or a marker code; restart markers (`FF D0..D7`) are standalone
     * and scan data resumes after them, so only any other code terminates
     * the scan.
     */
    private suspend fun scanEntropyData(
        reader: BufferedJpegReader,
        from: Long,
        length: Long,
        chunk: ByteArray,
    ): Long? {
        var pos = from
        var prevFF = false
        while (pos < length) {
            currentCoroutineContext().ensureActive()
            val read = reader.readInto(pos, chunk)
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

    /**
     * Logical cursor over a [RandomAccessFile] backed by one 64 KiB page
     * buffer. Moving [position] to another offset inside the already-cached
     * page costs zero syscalls (entropy scan returns a marker offset inside
     * its current chunk); only crossing pages performs seek+bulk-read.
     */
    private class BufferedJpegReader(
        private val raf: RandomAccessFile,
        private val length: Long,
    ) {
        private val page = ByteArray(JPEG_SCAN_CHUNK_BYTES)
        private var pageStart: Long = -1L
        private var pageSize: Int = 0
        var position: Long = 0L

        fun readByte(): Int {
            if (!ensurePage(position)) return -1
            val value = page[(position - pageStart).toInt()].toInt() and 0xFF
            position++
            return value
        }

        fun readUnsignedShort(): Int {
            val hi = readByte()
            if (hi < 0) return -1
            val lo = readByte()
            if (lo < 0) return -1
            return (hi shl 8) or lo
        }

        fun readInto(targetPos: Long, out: ByteArray): Int {
            position = targetPos
            if (!ensurePage(targetPos)) return -1
            val offset = (targetPos - pageStart).toInt()
            val count = minOf(out.size, pageSize - offset)
            if (count <= 0) return -1
            System.arraycopy(page, offset, out, 0, count)
            position = targetPos + count
            return count
        }

        private fun ensurePage(targetPos: Long): Boolean {
            if (targetPos < 0L || targetPos >= length) return false
            if (targetPos >= pageStart && targetPos < pageStart + pageSize) return true
            raf.seek(targetPos)
            val count = raf.read(page, 0, minOf(page.size.toLong(), length - targetPos).toInt())
            if (count <= 0) return false
            pageStart = targetPos
            pageSize = count
            return true
        }
    }

    private class TooLargeException(maxBytes: Long) :
        IllegalStateException("Image exceeds $maxBytes bytes")

    private class GenericTooLargeException(maxBytes: Long) :
        IllegalStateException("File exceeds $maxBytes bytes")

    private class NotAnImageException : IllegalStateException("Bytes are not a decodable image")

    private class RefOutsideStorageException(message: String) : IllegalArgumentException(message)

    private fun unsupportedType(): AppError = AppError.Business(
        code = "ERR_FILE_UNSUPPORTED_TYPE",
        message = "Only image files can be imported",
        userFacingKey = "media_error_unsupported_type",
    )

    private fun filesError(t: Throwable): AppError {
        if (t is CancellationException) throw t
        if (t.isNoSpaceLeft()) {
            return AppError.System(
                code = FileStorePort.ERR_STORAGE_FULL,
                message = "No space left on device",
                subsystem = AppError.Subsystem.FILES,
                cause = t,
            )
        }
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
            is RefOutsideStorageException -> AppError.System(
                code = FileStorePort.ERR_REF_OUTSIDE_STORAGE,
                message = "Ref outside private storage",
                subsystem = AppError.Subsystem.FILES,
                cause = t,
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

/**
 * True when [this] or one of its causes is an ENOSPC write failure. Java's
 * FileOutputStream reports it as an IOException with the platform message
 * ("No space left on device"); the Android ErrnoException form is checked too.
 * The cause walk is bounded so a cyclic chain cannot loop.
 */
internal fun Throwable.isNoSpaceLeft(): Boolean =
    generateSequence(this) { it.cause }.take(MAX_CAUSE_DEPTH).any { t ->
        (t is ErrnoException && t.errno == OsConstants.ENOSPC) ||
            (t is IOException && t.message?.contains(NO_SPACE_MESSAGE, ignoreCase = true) == true)
    }

private const val MAX_CAUSE_DEPTH = 8
private const val NO_SPACE_MESSAGE = "No space left on device"

