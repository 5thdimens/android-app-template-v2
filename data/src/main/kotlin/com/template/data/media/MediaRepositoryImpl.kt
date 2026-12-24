package com.template.data.media

import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.foundation.error.typeDisplayName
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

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
    /**
     * True when the database was recreated after corruption
     * (`MediaDatabase.recreatedAfterCorruption`): the row set is
     * empty-by-accident, so orphan deletion is refused outright
     * (see the mass-orphan guard in the sweep).
     */
    private val databaseWasRecreated: () -> Boolean = { false },
    /** Persists a detected loss so later processes keep refusing deletion. */
    private val rememberDatabaseLoss: () -> Unit = {},
) : MediaRepositoryPort {

    /**
     * Once-per-process sweep state, serialized on [sweepMutex]: concurrent
     * collectors await the in-flight sweep instead of skipping it (the old
     * CAS-and-reset flag let a second collector sail past a cancelled sweep,
     * and unconditional resets could clobber a concurrent winner). A waiter
     * that acquires the mutex after a failed/cancelled sweep re-runs it.
     */
    private val sweepMutex = Mutex()

    @Volatile
    private var sweepCompleted = false

    /**
     * Latched under [sweepMutex] so a refused sweep (mass-orphan guard)
     * logs its ERROR once per process instead of on every collection if
     * a later phase failure forces a re-run.
     */
    private var sweepRefusalLogged = false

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
        // Per-collection retry budget, reset on every successful emission:
        // retryWhen's own attempt counter never resets, so a long-lived
        // collector would surface a terminal Failure after its 3rd lifetime
        // transient error however far apart they were.
        val retryAttempts = AtomicLong(0)
        emitAll(
            dao.observeAll()
                .map { entities ->
                    // Quarantine corrupt rows instead of failing the whole
                    // library: one bad row (e.g. after a future migration)
                    // must not hide every valid photo.
                    Result.Success<List<MediaItem>>(entities.mapNotNull { it.toDomainOrNull() })
                }
                .onEach { retryAttempts.set(0) }
                // A transient DB failure must not permanently terminate
                // collectors: retry a few times before surfacing Failure.
                .retryWhen { cause, _ ->
                    if (cause is CancellationException || cause is Error) throw cause
                    val attempt = retryAttempts.get()
                    if (attempt >= MAX_OBSERVE_RETRIES) {
                        false
                    } else {
                        retryAttempts.incrementAndGet()
                        logger?.warn(
                            TAG,
                            "Retrying media library observation (attempt ${attempt + 1}) " +
                                "after ${cause.typeDisplayName()}",
                        )
                        delay(OBSERVE_RETRY_BASE_DELAY_MS * (1L shl attempt.toInt()) + attempt * 13)
                        true
                    }
                }
                .catch { t ->
                    if (t is CancellationException || t is Error) throw t
                    logger?.error(TAG, "Failed to observe media library", t)
                    emit(Result.Failure(mediaError("ERR_MEDIA_OBSERVE_FAILED", t)))
                },
        )
    }.flowOn(dispatchers.io)

    override fun observeById(id: String): Flow<AppResult<MediaItem?>> = flow {
        // Same once-per-process sweep trigger as observeLibrary (a restored
        // detail entry can be the first collector after process death).
        cleanupStaleTempFilesOnce()
        val retryAttempts = AtomicLong(0)
        emitAll(
            dao.observeById(id)
                .map { entity ->
                    // Corrupt row for this id: quarantine to "gone" exactly
                    // like observeLibrary skips corrupt rows, with a log.
                    Result.Success<MediaItem?>(entity?.toDomainOrNull())
                }
                .onEach { retryAttempts.set(0) }
                .retryWhen { cause, _ ->
                    if (cause is CancellationException || cause is Error) throw cause
                    val attempt = retryAttempts.get()
                    if (attempt >= MAX_OBSERVE_RETRIES) {
                        false
                    } else {
                        retryAttempts.incrementAndGet()
                        logger?.warn(
                            TAG,
                            "Retrying media item observation (attempt ${attempt + 1}) " +
                                "after ${cause.typeDisplayName()}",
                        )
                        delay(OBSERVE_RETRY_BASE_DELAY_MS * (1L shl attempt.toInt()) + attempt * 13)
                        true
                    }
                }
                .catch { t ->
                    if (t is CancellationException || t is Error) throw t
                    logger?.error(TAG, "Failed to observe media item", t)
                    emit(Result.Failure(mediaError("ERR_MEDIA_OBSERVE_FAILED", t)))
                },
        )
    }.flowOn(dispatchers.io)

    override suspend fun getById(id: String): AppResult<MediaItem> =
        withContext(dispatchers.io) {
            runCatchingAppErrorAsync(errorFactory = ::mediaErrorFrom) {
                val entity = dao.getById(id)
                    ?: throw NoSuchElementException("Media item not found: $id")
                // Corrupt row: quarantine exactly like the observe paths
                // (mapNotNull/toDomainOrNull) — the item reads as typed
                // ERR_MEDIA_NOT_FOUND, not as a DB failure.
                entity.toDomainOrNull()
                    ?: throw NoSuchElementException("Media item not found: $id")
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
        } catch (t: CancellationException) {
            throw t
        } catch (t: Error) {
            throw t
        } catch (t: Exception) {
            logger?.warn(TAG, "Opening picked stream failed", t)
            null
        } ?: return@withContext Result.Failure(
            AppError.Business(
                code = "ERR_MEDIA_UNREADABLE",
                message = "Picked image could not be opened",
                userFacingKey = "media_error_unreadable",
            ),
        )

        // Cancellation of the blocking copy is handled inside the file
        // store (it closes the stream from a cancellable-continuation hook).

        // Keep the store outcome primary when close() throws: a completed
        // save has already promoted a private file, so masking it into an
        // exception would lose the only handle and leak an unregistered file
        // (a typed Failure must likewise not escape as an exception).
        var saved: AppResult<StoredFile>? = null
        try {
            stream.use { input ->
                saved = fileStore.saveImageStream(input, mimeType)
            }
        } catch (t: CancellationException) {
            // Real job cancellation always wins. A CE thrown by close()
            // while the job is still ACTIVE is a stream defect, not
            // cancellation: the completed save stays primary.
            if (saved == null || !currentCoroutineContext().isActive) throw t
        } catch (t: Error) {
            // An Error from close() after a completed save must not discard
            // the only handle to the promoted file; with no primary result
            // the Error propagates per the kernel contract.
            if (saved == null) throw t
        } catch (t: Exception) {
            saved ?: throw t
        }
        val stored = when (val result = saved ?: error("Import stream was not processed")) {
            is Result.Success -> result.value
            is Result.Failure -> return@withContext result
        }

        val registered = try {
            register(stored, MediaSource.PICKED)
        } catch (t: CancellationException) {
            // Cancelled mid-registration: the promoted file would leak as an
            // orphan the startup sweep may already have passed, so remove
            // it best-effort before propagating (mirrors CapturePhotoUseCase).
            deletePromotedFileQuietly(stored.ref)
            throw t
        } catch (t: Error) {
            // Errors propagate per the kernel contract, after cleanup.
            deletePromotedFileQuietly(stored.ref)
            throw t
        } catch (t: Exception) {
            deletePromotedFileQuietly(stored.ref)
            return@withContext Result.Failure(mediaError("ERR_MEDIA_REGISTER_FAILED", t))
        }
        if (registered is Result.Failure) {
            deletePromotedFileQuietly(stored.ref)
        }
        registered
    }

    override suspend fun delete(id: String): AppResult<Unit> = withContext(dispatchers.io) {
        mutationMutex.withLock {
            runCatchingAppErrorAsync(errorFactory = ::mediaErrorFrom) {
                val entity = dao.getById(id)
                    ?: throw NoSuchElementException("Media item not found: $id")
                try {
                    dao.deleteById(id)
                } catch (t: Throwable) {
                    // Any throwable can land AFTER Room committed the row
                    // deletion (not just cancellation). Re-check under
                    // NonCancellable before touching the file: if the row is
                    // still present, deleting its file would create a
                    // dangling row. Rethrow unchanged so ordinary failures
                    // retain their typed Result and cancellation/Errors
                    // retain their propagation contract.
                    if (!rowExistsAfterFailedDelete(id)) {
                        cleanupAfterFailedDelete(entity.ref, "Delete", t)
                    }
                    throw t
                }
                // Cancellation landing here (e.g. the detail entry popped
                // mid-delete) must not skip the file removal: the helper
                // runs under NonCancellable and is best-effort/logged. Any
                // residue is unreachable and swept at next process start.
                deleteFileAfterRowRemoval(entity.ref, "Delete")
                Unit
            }
        }
    }

    override suspend fun pruneLibrary(
        maxBytes: Long,
        maxCount: Int,
        sacredId: String?,
    ): AppResult<Unit> =
        withContext(dispatchers.io) {
            mutationMutex.withLock {
                runCatchingAppErrorAsync(errorFactory = ::mediaErrorFrom) {
                    val oldestFirst = dao.selectAllOldestFirst()
                    if (oldestFirst.size <= 1) return@runCatchingAppErrorAsync Unit

                    // The newest row (last element) is always sacred; the
                    // just-added [sacredId] is sacred too — a backward clock
                    // jump could otherwise make it look like the oldest row.
                    val newestId = oldestFirst.last().id
                    var remainingCount = oldestFirst.size
                    var remainingBytes = oldestFirst.sumOf { it.sizeBytes.coerceAtLeast(0) }

                    for (entity in oldestFirst) {
                        val overCount = remainingCount > maxCount
                        val overBytes = remainingBytes > maxBytes
                        if (!overCount && !overBytes) break
                        if (entity.id == newestId || entity.id == sacredId) continue

                        try {
                            dao.deleteById(entity.id)
                        } catch (t: Throwable) {
                            // Same commit-then-throw hazard as delete():
                            // ordinary exceptions and Errors can also follow
                            // a committed row deletion. Re-check before file
                            // cleanup, then preserve the original outcome.
                            if (!rowExistsAfterFailedDelete(entity.id)) {
                                cleanupAfterFailedDelete(entity.ref, "Prune", t)
                            }
                            throw t
                        }
                        deleteFileAfterRowRemoval(entity.ref, "Prune")
                        remainingCount--
                        remainingBytes -= entity.sizeBytes.coerceAtLeast(0)
                    }
                    Unit
                }
            }
        }

    // -- internals ----------------------------------------------------------

    private suspend fun register(stored: StoredFile, source: MediaSource): AppResult<MediaItem> {
        // The id is recorded before the insert and kept outside the outer
        // withContext: cancellation can win after the io block computes Success
        // but before the outer caller resumes, discarding the result. In that
        // case the caller deletes the promoted file, so the committed row must
        // also be rolled back.
        val insertedId = AtomicReference<String?>(null)
        return try {
            val result = withContext(dispatchers.io) {
                mutationMutex.withLock {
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
                        // Map/validate BEFORE inserting: a corrupt stored
                        // file must fail without leaving a row behind (the
                        // caller deletes the file on Failure — a row inserted
                        // first would dangle).
                        val item = entity.toDomain()
                        // Record the id BEFORE inserting: any failure can
                        // land as the (non-cancellable) transaction commits,
                        // so the rollback below must know which row to undo.
                        insertedId.set(entity.id)
                        dao.insert(entity)
                        item
                    }
                }
            }
            if (result is Result.Success) {
                insertedId.set(null)
                result
            } else {
                // Ordinary insert failures are converted to Failure inside
                // runCatchingAppErrorAsync; cancellation and Error escape the
                // outer withContext to the catch below.
                rollbackRegisteredRow(insertedId.getAndSet(null))
                result
            }
        } catch (t: Throwable) {
            rollbackRegisteredRow(insertedId.getAndSet(null))
            throw t
        }
    }

    /**
     * Best-effort rollback for an insert whose outcome is unknown. The
     * bounded retries and [NonCancellable] context are deliberately shared
     * by ordinary failures, cancellation, and Errors. Rollback failures are
     * logged and retried without ever replacing the primary insert outcome.
     */
    private suspend fun rollbackRegisteredRow(insertedId: String?) {
        insertedId?.let { id ->
            withContext(NonCancellable) {
                var rolledBack = false
                var rollbackAttempt = 0
                while (!rolledBack && rollbackAttempt < MAX_ROLLBACK_ATTEMPTS) {
                    try {
                        dao.deleteById(id)
                        rolledBack = true
                    } catch (t: Throwable) {
                        // Rollback is best-effort: a secondary cleanup failure
                        // must never replace the primary insert outcome.
                        rollbackAttempt++
                        logger?.warn(
                            TAG,
                            "Register rollback delete failed " +
                                "(attempt $rollbackAttempt): ${t.typeDisplayName()}",
                        )
                        if (rollbackAttempt < MAX_ROLLBACK_ATTEMPTS) {
                            delay(ROLLBACK_BASE_DELAY_MS * (1L shl rollbackAttempt))
                        }
                    }
                }
                if (!rolledBack) {
                    logger?.error(
                        TAG,
                        "Register rollback exhausted; row $id may dangle " +
                            "until the next startup sweep",
                    )
                }
            }
        }
    }

    private suspend fun cleanupStaleTempFilesOnce() {
        if (sweepCompleted) return
        // Serialize sweeps: concurrent collectors await the in-flight one
        // (Mutex lock suspends) and only the lock holder decides completion.
        // A cancelled/failed sweep leaves sweepCompleted=false, so the next
        // collector to acquire the mutex re-runs it — no lost orphans, no
        // unconditional-reset clobbering of a concurrent winner.
        sweepMutex.lock()
        try {
            if (sweepCompleted) return
            if (runSweep()) sweepCompleted = true
        } finally {
            sweepMutex.unlock()
        }
    }

    /**
     * One startup sweep. Returns true only when every phase fully succeeded
     * (the once-flag may then be consumed); false means a later collection
     * must retry. Cancellation propagates (completed=false); Errors too.
     */
    private suspend fun runSweep(): Boolean {
        var success = true

        // 1) Stale temp captures from crashes/cancellations. A Failure
        //    RESULT (not just a thrown exception) also fails the sweep.
        try {
            val staleBefore = clock.now().minusSeconds(TEMP_MAX_AGE_SECONDS)
            val tempResult = fileStore.cleanupTempFiles(staleBefore)
            if (tempResult is Result.Failure) {
                logger?.warn(TAG, "Temp cleanup failed: ${tempResult.error.code}")
                success = false
            }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            logger?.warn(TAG, "Temp cleanup threw: ${t.typeDisplayName()}")
            success = false
        }

        // 2) Orphan sweep + dangling-row reconciliation. Best effort —
        //    failures are logged, never surfaced to the library.
        //
        //    The whole snapshot+delete runs under [mutationMutex]:
        //    register() inserts under the same mutex, so no new row can
        //    land between the refs snapshot and the deletes (the old
        //    re-read-before-delete still had that TOCTOU window). The
        //    file store's 60 s grace period remains as a second guard.
        mutationMutex.withLock {
            val listed = try {
                fileStore.listMediaRefs()
            } catch (t: CancellationException) {
                throw t
            } catch (t: Exception) {
                logger?.warn(TAG, "Orphan sweep listing threw: ${t.typeDisplayName()}")
                success = false
                null
            }
            when (listed) {
                null -> Unit // already logged + marked failed above
                is Result.Failure -> {
                    logger?.warn(TAG, "Orphan sweep listing failed: ${listed.error.code}")
                    success = false
                }
                is Result.Success -> {
                    val entities = try {
                        dao.selectAllOldestFirst()
                    } catch (t: CancellationException) {
                        throw t
                    } catch (t: Exception) {
                        logger?.warn(TAG, "Orphan sweep row snapshot threw: ${t.typeDisplayName()}")
                        success = false
                        null
                    }
                    if (entities != null) {
                        val valid = entities.mapNotNull { entity ->
                            entity.toDomainOrNull()?.let { entity to it }
                        }
                        // Refs from ALL rows count as known — including
                        // corrupt ones: a corrupt row still owns its file,
                        // and deleting that file as an "orphan" while the
                        // row remains would destroy data and leave a
                        // dangling row (the observe paths quarantine the
                        // row from the library; they never delete it).
                        val knownRefs = entities.map { it.ref }.toSet()
                        val listedRefs = listed.value.toSet()
                        // Mass-orphan guard (pass 36 corruption policy):
                        // refuse orphan deletions when the database was
                        // recreated after corruption (the header guard
                        // in MediaDatabase.create flags it), or — as a
                        // backstop for DB loss without a bad header —
                        // when an empty row set faces multiple live
                        // files (never a legitimate steady state:
                        // delete/prune remove files WITH their rows).
                        // A single stray against a healthy empty DB
                        // still sweeps normally and self-heals.
                        val massOrphanGuardTripped =
                            databaseWasRecreated() ||
                                (entities.isEmpty() && listed.value.size > 1)
                        if (massOrphanGuardTripped) {
                            rememberDatabaseLoss()
                            // Refusal is a COMPLETED sweep for this process,
                            // not a failure: the guard condition (recreated
                            // DB / empty rows) cannot change by re-running,
                            // and marking failure made every later collection
                            // re-run both sweep phases (listing IO + ERROR
                            // log) before its first emission for the life of
                            // the process. Healing is restart-based, as
                            // before: the next process re-evaluates with a
                            // valid header / (possibly) restored rows.
                            if (!sweepRefusalLogged) {
                                sweepRefusalLogged = true
                                logger?.error(
                                    TAG,
                                    "Orphan sweep refused: ${listed.value.size} media files " +
                                        "with no database rows (possible DB loss); files preserved",
                                )
                            }
                        }
                        // Resolve ownership identity PER REF (pass 63): the
                        // self-check validates even an exact known ref and
                        // catches an outside-pointing symlink when there are
                        // no rows to compare against. A Failure/null is
                        // uncertainty for THAT ref only — it skips the ref and
                        // marks the sweep incomplete for a later retry, but
                        // must not block deletion of every other ref proven
                        // orphaned (one unresolvable link previously wedged
                        // the whole sweep for the process lifetime).
                        if (!massOrphanGuardTripped) {
                            for (ref in listed.value) {
                                var refUncertain = false
                                when (val self = sameFileResult(ref, ref)) {
                                    is Result.Success -> {
                                        if (!self.value) {
                                            // Reflexivity is required for a
                                            // live listed ref; a false self-match
                                            // is a broken/uncertain contract.
                                            logger?.warn(TAG, "File identity self-check was false")
                                            success = false
                                            refUncertain = true
                                        }
                                    }
                                    is Result.Failure -> {
                                        logger?.warn(
                                            TAG,
                                            "File identity resolution failed: ${self.error.code}",
                                        )
                                        success = false
                                        refUncertain = true
                                    }
                                    null -> {
                                        success = false
                                        refUncertain = true
                                    }
                                }
                                if (refUncertain) continue
                                if (ref in knownRefs) continue

                                var owned = false
                                var comparisonUncertain = false
                                knownLoop@ for (knownRef in knownRefs) {
                                    when (val same = sameFileResult(ref, knownRef)) {
                                        is Result.Success -> {
                                            if (same.value) {
                                                owned = true
                                                break@knownLoop
                                            }
                                        }
                                        is Result.Failure -> {
                                            if (same.error.code ==
                                                FileStorePort.ERR_REF_OUTSIDE_STORAGE
                                            ) {
                                                // A corrupt row ref that resolves
                                                // outside media cannot own a listed
                                                // media file; skip it instead of
                                                // permanently blocking every sweep.
                                                logger?.warn(
                                                    TAG,
                                                    "Ignoring non-media row ref during orphan sweep",
                                                )
                                                continue@knownLoop
                                            }
                                            logger?.warn(
                                                TAG,
                                                "File ownership comparison failed: ${same.error.code}",
                                            )
                                            success = false
                                            comparisonUncertain = true
                                            break@knownLoop
                                        }
                                        null -> {
                                            success = false
                                            comparisonUncertain = true
                                            break@knownLoop
                                        }
                                    }
                                }
                                // Delete only refs whose OWN resolution fully
                                // succeeded and proved no row owns them. An
                                // uncertain ref is preserved and retried next
                                // collection (success=false), without blocking
                                // the proven orphans around it.
                                if (comparisonUncertain || owned) continue
                                try {
                                    val deleted = withContext(NonCancellable) { fileStore.delete(ref) }
                                    if (deleted is Result.Failure) {
                                        success = false
                                        logger?.warn(
                                            TAG,
                                            "Orphan sweep delete failed: ${deleted.error.code}",
                                        )
                                    }
                                } catch (t: CancellationException) {
                                    throw t
                                } catch (t: Exception) {
                                    success = false
                                    logger?.warn(
                                        TAG,
                                        "Orphan sweep delete threw: ${t.typeDisplayName()}",
                                    )
                                }
                            }
                        }

                        // Reconcile the mirror image PER ROW (pass 63): each
                        // row is deleted only on its own age-free existence
                        // proof. An uncertain check preserves THAT row and
                        // marks the sweep incomplete for retry, without
                        // blocking rows already proven dangling.
                        val graceCutoff = clock.now().toEpochMilli() - ORPHAN_GRACE_MS
                        for ((entity, item) in valid) {
                            if (entity.createdAtEpochMs >= graceCutoff) continue
                            if (item.ref in listedRefs) continue
                            // Absence from the grace-filtered listing is not
                            // proof of absence: a backward wall-clock jump
                            // between promote (file mtime) and register (row
                            // time) makes a live file look grace-fresh while
                            // its row looks old. Confirm with an age-free,
                            // failure-aware existence check before deleting.
                            val existence = try {
                                fileStore.existsResult(item.ref)
                            } catch (t: CancellationException) {
                                throw t
                            } catch (t: Exception) {
                                logger?.warn(
                                    TAG,
                                    "Dangling-row existence check threw: ${t.typeDisplayName()}",
                                )
                                null
                            }
                            when (existence) {
                                is Result.Success -> {
                                    if (!existence.value) {
                                        try {
                                            dao.deleteById(entity.id)
                                            logger?.warn(
                                                TAG,
                                                "Removed dangling media row ${entity.id} (file missing)",
                                            )
                                        } catch (t: CancellationException) {
                                            throw t
                                        } catch (t: Exception) {
                                            success = false
                                            logger?.warn(
                                                TAG,
                                                "Dangling-row reconcile failed: ${t.typeDisplayName()}",
                                            )
                                        }
                                    }
                                }
                                is Result.Failure -> {
                                    logger?.warn(
                                        TAG,
                                        "Dangling-row existence check failed: ${existence.error.code}",
                                    )
                                    success = false
                                }
                                null -> {
                                    success = false
                                }
                            }
                        }
                    }
                }
            }
        }
        return success
    }

    /**
     * Contains ordinary identity-resolution failures as an uncertain result.
     * Cancellation and Errors retain the kernel propagation contract.
     */
    private suspend fun sameFileResult(firstRef: String, secondRef: String): AppResult<Boolean>? =
        try {
            fileStore.sameFile(firstRef, secondRef)
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            logger?.warn(TAG, "File identity check threw: ${t.typeDisplayName()}")
            null
        }

    /** Runs secondary cleanup without replacing the primary DAO throwable. */
    private suspend fun cleanupAfterFailedDelete(
        ref: String,
        operation: String,
        primary: Throwable,
    ) {
        try {
            deleteFileAfterRowRemoval(ref, operation)
        } catch (cleanup: Throwable) {
            if (cleanup !== primary) primary.addSuppressed(cleanup)
        }
    }

    /**
     * Whether [id]'s row still exists after a failed delete. Defaults to
     * true (conservative: keep the file) when the re-check itself fails —
     * a leftover file is swept at startup, a dangling row is user-visible.
     */
    private suspend fun rowExistsAfterFailedDelete(id: String): Boolean =
        withContext(NonCancellable) {
            try {
                dao.getById(id) != null
            } catch (t: Throwable) {
                // Conservative even for an Error: never delete the file when
                // ownership cannot be established, and never mask the primary
                // DAO failure that brought us here.
                true
            }
        }

    /**
     * Removes the private file behind an already-deleted row, under
     * [NonCancellable] so a racing cancellation cannot skip it. Best-effort:
     * failures are logged (the row is gone; any residue is unreachable and
     * removed by the startup orphan sweep), never thrown.
     */
    private suspend fun deleteFileAfterRowRemoval(ref: String, operation: String) {
        try {
            val deleted = withContext(NonCancellable) { fileStore.delete(ref) }
            if (deleted is Result.Failure) {
                logger?.warn(
                    TAG,
                    "$operation removed row but file cleanup failed: ${deleted.error.code}",
                )
            }
        } catch (t: Error) {
            // Errors propagate per the kernel contract (logged first).
            logger?.error(TAG, "$operation file cleanup threw Error: ${t.typeDisplayName()}", t)
            throw t
        } catch (t: Exception) {
            logger?.warn(TAG, "$operation file cleanup threw: ${t.typeDisplayName()}")
        }
    }

    /** Like [deleteFileAfterRowRemoval], for a promoted file with no row. */
    private suspend fun deletePromotedFileQuietly(ref: String) {
        try {
            val deleted = withContext(NonCancellable) { fileStore.delete(ref) }
            if (deleted is Result.Failure) {
                logger?.warn(TAG, "Promoted-file cleanup failed: ${deleted.error.code}")
            }
        } catch (t: Error) {
            logger?.error(TAG, "Promoted-file cleanup threw Error: ${t.typeDisplayName()}", t)
            throw t
        } catch (t: Exception) {
            logger?.warn(TAG, "Promoted-file cleanup threw: ${t.typeDisplayName()}")
        }
    }

    /**
     * Maps a row or returns null (quarantine) for corrupt rows. Only
     * [Exception]s quarantine — an [Error] (OOM etc.) propagates instead of
     * being misread as a corrupt row.
     */
    private fun MediaEntity.toDomainOrNull(): MediaItem? = try {
        toDomain()
    } catch (t: Exception) {
        logger?.warn(TAG, "Skipping corrupt media row $id: ${t.typeDisplayName()}")
        null
    }

    private fun MediaEntity.toDomain(): MediaItem = MediaItem(
        id = id,
        ref = ref,
        mimeType = mimeType,
        widthPx = widthPx,
        heightPx = heightPx,
        sizeBytes = sizeBytes,
        createdAt = Instant.ofEpochMilli(createdAtEpochMs),
        // Unknown persisted source = corrupt row: valueOf throws and the
        // observe-path quarantine (mapNotNull/runCatching) skips the row,
        // instead of silently mislabelling it as PICKED.
        source = MediaSource.valueOf(source),
    )

    private fun mediaError(code: String, t: Throwable): AppError = AppError.System(
        code = code,
        // Class name only (mirrors AppError.fromThrowable): Room/SQLite
        // throwable messages can embed paths/SQL and AppError.message is
        // documented PII-free.
        message = t.typeDisplayName(),
        subsystem = AppError.Subsystem.MEDIA,
        cause = t,
    )

    private fun mediaErrorFrom(t: Throwable): AppError {
        if (t is CancellationException) throw t
        return when {
            t is NoSuchElementException -> AppError.Business(
                code = "ERR_MEDIA_NOT_FOUND",
                // Fixed string (the internal NoSuchElementException message
                // carries the id; it stays in `cause` for diagnostics).
                message = "Media item not found",
                userFacingKey = "media_error_not_found",
                cause = t,
            )
            t.isStorageFull() -> mediaError(FileStorePort.ERR_STORAGE_FULL, t)
            else -> mediaError("ERR_MEDIA_DB_FAILED", t)
        }
    }

    /**
     * True for SQLiteFullException or ENOSPC in a bounded cause chain (walk
     * capped at 8 so a cyclic cause chain terminates). Messages are never
     * propagated raw by callers — `mediaError` records class name only.
     */
    private fun Throwable.isStorageFull(): Boolean =
        generateSequence(this) { it.cause }.take(8).any { cause ->
            cause is android.database.sqlite.SQLiteFullException ||
                (cause is android.system.ErrnoException && cause.errno == android.system.OsConstants.ENOSPC) ||
                (cause is java.io.IOException &&
                    cause.message?.contains("No space left on device", ignoreCase = true) == true)
        }

    private companion object {
        const val TAG = "MediaRepository"
        const val TEMP_MAX_AGE_SECONDS = 60 * 60L
        const val MAX_OBSERVE_RETRIES = 3L
        const val OBSERVE_RETRY_BASE_DELAY_MS = 100L
        const val MAX_ROLLBACK_ATTEMPTS = 3
        const val ROLLBACK_BASE_DELAY_MS = 100L

        /** Mirrors AppFileStore's orphan grace: rows younger than this are
         *  never reconciled as dangling (their file may be unlisted). */
        const val ORPHAN_GRACE_MS = 60_000L
    }
}
