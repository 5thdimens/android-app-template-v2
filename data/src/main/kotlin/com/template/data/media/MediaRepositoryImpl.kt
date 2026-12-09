package com.template.data.media

import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.foundation.error.AppError
import com.template.core.foundation.log.Logger
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.foundation.result.runCatchingAppErrorAsync
import com.template.core.foundation.time.Clock
import com.template.core.persistence.media.MediaDao
import com.template.core.persistence.media.MediaEntity
import com.template.domain.media.model.MediaItem
import com.template.domain.media.model.MediaSource
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import com.template.domain.media.port.MediaRepositoryPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * [MediaRepositoryPort] implementation: Room rows (`:core:persistence`) +
 * private files ([FileStorePort], implemented by `:core:files`).
 *
 * Consistency protocol:
 *  - register: file already promoted in private storage → insert row.
 *    If the insert fails, the caller (use case) deletes the orphaned file.
 *  - import: copy picker stream into private storage → insert row; on any
 *    failure the copied file is removed here.
 *  - delete: remove row first (UI consistency), then the private file.
 *  - prune: delete oldest rows+files until caps hold; newest item is sacred.
 */
class MediaRepositoryImpl(
    private val dao: MediaDao,
    private val fileStore: FileStorePort,
    private val dispatchers: DispatcherProvider = DispatcherProvider.Default,
    private val clock: Clock = Clock.SYSTEM,
    private val logger: Logger? = null,
) : MediaRepositoryPort {

    private val tempCleaned = AtomicBoolean(false)

    /**
     * Serializes row/file mutations (register insert, delete, prune) so two
     * concurrent operations (e.g. an import racing a capture-triggered
     * prune) can never snapshot the same library and double-delete.
     * The picked-stream copy in [importPicked] runs outside the lock; only
     * the short insert is serialized (via [register]).
     */
    private val mutationMutex = Mutex()

    override fun observeLibrary(): Flow<AppResult<List<MediaItem>>> = flow {
        cleanupStaleTempFilesOnce()
        emitAll(
            dao.observeAll()
                .map { entities ->
                    // Quarantine corrupt rows instead of failing the whole
                    // library: one bad row (e.g. after a future migration)
                    // must not hide every valid photo.
                    Result.Success<List<MediaItem>>(
                        entities.mapNotNull { entity ->
                            runCatching { entity.toDomain() }
                                .onFailure { t ->
                                    logger?.warn(
                                        TAG,
                                        "Skipping corrupt media row ${entity.id}: ${t.javaClass.simpleName}",
                                    )
                                }
                                .getOrNull()
                        },
                    )
                }
                // A transient DB failure must not permanently terminate
                // collectors: retry a few times before surfacing Failure.
                .retryWhen { cause, attempt ->
                    if (cause is CancellationException) throw cause
                    if (attempt >= MAX_OBSERVE_RETRIES) {
                        false
                    } else {
                        logger?.warn(
                            TAG,
                            "Retrying media library observation (attempt ${attempt + 1}) " +
                                "after ${cause.javaClass.simpleName}",
                        )
                        delay(OBSERVE_RETRY_BASE_DELAY_MS * (1L shl attempt.toInt()))
                        true
                    }
                }
                .catch { t ->
                    if (t is CancellationException) throw t
                    logger?.error(TAG, "Failed to observe media library", t)
                    emit(Result.Failure(mediaError("ERR_MEDIA_OBSERVE_FAILED", t)))
                },
        )
    }.flowOn(dispatchers.io)

    override suspend fun getById(id: String): AppResult<MediaItem> =
        withContext(dispatchers.io) {
            runCatchingAppErrorAsync(errorFactory = ::mediaErrorFrom) {
                dao.getById(id)?.toDomain() ?: throw NoSuchElementException("Media item not found: $id")
            }
        }

    override suspend fun registerCaptured(stored: StoredFile): AppResult<MediaItem> =
        register(stored, MediaSource.CAMERA)

    override suspend fun importPicked(
        openStream: suspend () -> InputStream?,
        mimeType: String?,
    ): AppResult<MediaItem> = withContext(dispatchers.io) {
        val stream = try {
            openStream()
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            logger?.warn(TAG, "Opening picked stream failed", t)
            null
        } ?: return@withContext Result.Failure(
            AppError.Business(
                code = "ERR_MEDIA_UNREADABLE",
                message = "Picked image could not be opened",
                userFacingKey = "media_error_unreadable",
            ),
        )

        val stored = stream.use { input ->
            when (val saved = fileStore.saveImageStream(input, mimeType)) {
                is Result.Success -> saved.value
                is Result.Failure -> return@withContext saved
            }
        }

        val registered = try {
            register(stored, MediaSource.PICKED)
        } catch (t: CancellationException) {
            // Cancelled mid-registration: the promoted file would leak as an
            // orphan the startup sweep may already have passed, so remove
            // it best-effort before propagating (mirrors CapturePhotoUseCase).
            withContext(NonCancellable) { fileStore.delete(stored.ref) }
            throw t
        }
        if (registered is Result.Failure) {
            withContext(NonCancellable) { fileStore.delete(stored.ref) }
        }
        registered
    }

    override suspend fun delete(id: String): AppResult<Unit> = withContext(dispatchers.io) {
        mutationMutex.withLock {
            runCatchingAppErrorAsync(errorFactory = ::mediaErrorFrom) {
                val entity = dao.getById(id)
                    ?: throw NoSuchElementException("Media item not found: $id")
                dao.deleteById(id)
                val deleted = fileStore.delete(entity.ref)
                if (deleted is Result.Failure) {
                    // Row is gone (UI consistent); an orphan private file may
                    // remain — unreachable from the library and removed by the
                    // startup orphan sweep (cleanupStaleTempFilesOnce), so just
                    // log it here.
                    logger?.warn(TAG, "Row deleted but private file cleanup failed for $id")
                }
                Unit
            }
        }
    }

    override suspend fun pruneLibrary(maxBytes: Long, maxCount: Int): AppResult<Unit> =
        withContext(dispatchers.io) {
            mutationMutex.withLock {
                runCatchingAppErrorAsync(errorFactory = ::mediaErrorFrom) {
                    val oldestFirst = dao.selectAllOldestFirst()
                    if (oldestFirst.size <= 1) return@runCatchingAppErrorAsync Unit

                    var remainingCount = oldestFirst.size
                    var remainingBytes = oldestFirst.sumOf { it.sizeBytes }

                    // Oldest first; stop before the newest item (last element).
                    for (entity in oldestFirst.dropLast(1)) {
                        val overCount = remainingCount > maxCount
                        val overBytes = remainingBytes > maxBytes
                        if (!overCount && !overBytes) break

                        dao.deleteById(entity.id)
                        val deleted = fileStore.delete(entity.ref)
                        if (deleted is Result.Failure) {
                            logger?.warn(
                                TAG,
                                "Prune removed row but file cleanup failed: ${deleted.error.code}",
                            )
                        }
                        remainingCount--
                        remainingBytes -= entity.sizeBytes
                    }
                    Unit
                }
            }
        }

    // -- internals ----------------------------------------------------------

    private suspend fun register(stored: StoredFile, source: MediaSource): AppResult<MediaItem> =
        withContext(dispatchers.io) {
            mutationMutex.withLock {
                var insertedId: String? = null
                try {
                    runCatchingAppErrorAsync(errorFactory = ::mediaErrorFrom) {
                        val now = clock.now()
                        val entity = MediaEntity(
                            id = UUID.randomUUID().toString(),
                            ref = stored.ref,
                            mimeType = stored.mimeType,
                            widthPx = stored.widthPx,
                            heightPx = stored.heightPx,
                            sizeBytes = stored.sizeBytes,
                            createdAtEpochMs = now.toEpochMilli(),
                            source = source.name,
                        )
                        // Record the id BEFORE inserting: if cancellation
                        // lands as the (non-cancellable) transaction commits,
                        // the rollback above must still know which row to undo,
                        // otherwise a row is left pointing at a deleted file.
                        insertedId = entity.id
                        dao.insert(entity)
                        entity.toDomain()
                    }
                } catch (t: CancellationException) {
                    // The insert may have committed just before cancellation
                    // landed: roll the row back so no row is left pointing
                    // at a file the caller deletes during its cleanup.
                    insertedId?.let { id ->
                        withContext(NonCancellable) {
                            runCatching { dao.deleteById(id) }
                        }
                    }
                    throw t
                }
            }
        }

    private suspend fun cleanupStaleTempFilesOnce() {
        if (!tempCleaned.compareAndSet(false, true)) return

        try {
            // 1) Stale temp captures from crashes/cancellations.
            val staleBefore = clock.now().minusSeconds(TEMP_MAX_AGE_SECONDS)
            val tempResult = fileStore.cleanupTempFiles(staleBefore)
            if (tempResult is Result.Failure) {
                logger?.warn(TAG, "Temp cleanup failed: ${tempResult.error.code}")
            }

            // 2) Orphan sweep: permanent files with no metadata row (e.g. a
            //    delete that removed the row but failed on the file). Best
            //    effort — failures are logged, never surfaced to the library.
            runCatching {
                val storedRefs = (fileStore.listMediaRefs() as? Result.Success)?.value
                // Re-read the known refs immediately before deleting: a file
                // promoted concurrently whose row insert lands between the two
                // snapshots must survive (listMediaRefs' grace period is the
                // primary guard; this closes the remaining window).
                val knownRefs = dao.selectAllRefs().toSet()
                storedRefs?.forEach { ref ->
                    if (ref !in knownRefs) fileStore.delete(ref)
                }
            }.onFailure { t ->
                if (t is CancellationException) throw t
                // Let a later collection retry the sweep instead of leaking
                // orphans until the next process start.
                tempCleaned.set(false)
                logger?.warn(TAG, "Orphan sweep failed: ${t.message}")
            }
        } catch (t: CancellationException) {
            // The first collector was cancelled mid-sweep: do not consume the
            // once-per-process flag, or the sweep would never run again in
            // this process and orphans would leak until process restart.
            tempCleaned.set(false)
            throw t
        }
    }

    private fun MediaEntity.toDomain(): MediaItem = MediaItem(
        id = id,
        ref = ref,
        mimeType = mimeType,
        widthPx = widthPx,
        heightPx = heightPx,
        sizeBytes = sizeBytes,
        createdAt = Instant.ofEpochMilli(createdAtEpochMs),
        source = runCatching { MediaSource.valueOf(source) }.getOrDefault(MediaSource.PICKED),
    )

    private fun mediaError(code: String, t: Throwable): AppError = AppError.System(
        code = code,
        message = t.message ?: t.javaClass.simpleName,
        subsystem = AppError.Subsystem.MEDIA,
        cause = t,
    )

    private fun mediaErrorFrom(t: Throwable): AppError {
        if (t is CancellationException) throw t
        return if (t is NoSuchElementException) {
            AppError.Business(
                code = "ERR_MEDIA_NOT_FOUND",
                message = t.message ?: "Media item not found",
                userFacingKey = "media_error_not_found",
                cause = t,
            )
        } else {
            mediaError("ERR_MEDIA_DB_FAILED", t)
        }
    }

    private companion object {
        const val TAG = "MediaRepository"
        const val TEMP_MAX_AGE_SECONDS = 60 * 60L
        const val MAX_OBSERVE_RETRIES = 3L
        const val OBSERVE_RETRY_BASE_DELAY_MS = 100L
    }
}
