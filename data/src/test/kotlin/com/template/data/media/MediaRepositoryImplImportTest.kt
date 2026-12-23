package com.template.data.media

import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.foundation.time.Clock
import com.template.core.persistence.media.MediaDao
import com.template.core.persistence.media.MediaEntity
import com.template.domain.media.model.StoredFile
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.port.FileStorePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.time.Instant

/**
 * Rows backed by a [MutableStateFlow] so ONE collection of [observeAll] /
 * [observeById] reacts to later inserts/deletes (the previous fake handed
 * out a fresh snapshot flow per call, which could never emit twice).
 * Mutate through [addRow]/[removeRow]/[clearRows] (or [insert]/[deleteById])
 * so the flow stays in sync; read [rows] for assertions.
 */
private class FakeDao : MediaDao {
    private val rowsFlow = MutableStateFlow<List<MediaEntity>>(emptyList())

    /** Read-only snapshot of the current rows. */
    val rows: List<MediaEntity> get() = rowsFlow.value

    fun addRow(entity: MediaEntity) {
        rowsFlow.value = rowsFlow.value + entity
    }

    fun removeRow(id: String) {
        rowsFlow.value = rowsFlow.value.filterNot { it.id == id }
    }

    fun clearRows() {
        rowsFlow.value = emptyList()
    }

    var insertThrowable: Throwable? = null

    /** When set, runs after a successful insert commit (cancellation races). */
    var afterInsert: (() -> Unit)? = null

    /** When set, the insert commits the row and then throws this throwable. */
    var postCommitInsertThrowable: Throwable? = null

    /** When set, [deleteById] throws this once (then clears) — failure injection. */
    var deleteThrowable: Throwable? = null

    /** When set, [deleteById] removes the row and then throws this throwable. */
    var postCommitDeleteThrowable: Throwable? = null

    /** When set, [observeAll] returns this flow instead (failure injection). */
    var observeAllOverride: Flow<List<MediaEntity>>? = null

    override fun observeAll(): Flow<List<MediaEntity>> = observeAllOverride ?: rowsFlow

    override fun observeById(id: String): Flow<MediaEntity?> =
        rowsFlow.map { list -> list.firstOrNull { it.id == id } }

    override suspend fun selectAllOldestFirst(): List<MediaEntity> =
        rows.sortedBy { it.createdAtEpochMs } // stable: ties keep insertion (rowid) order

    override suspend fun getById(id: String): MediaEntity? = rows.firstOrNull { it.id == id }

    override suspend fun selectAllRefs(): List<String> = rows.map { it.ref }

    override suspend fun insert(entity: MediaEntity) {
        insertThrowable?.let { throw it }
        addRow(entity)
        afterInsert?.invoke()
        postCommitInsertThrowable?.let { throw it }
    }

    override suspend fun deleteById(id: String) {
        deleteThrowable?.let { t ->
            deleteThrowable = null
            throw t
        }
        removeRow(id)
        postCommitDeleteThrowable?.let { throw it }
    }
}

private class FakeFileStore : FileStorePort {
    val deletedRefs = mutableListOf<String>()
    private var saveCount = 0
    private var lastStored = StoredFile("private://media/imported.jpg", "image/jpeg", 100, 4, 3)

    /** Most recently handed-out file; single-save tests assert against it. */
    val stored: StoredFile get() = lastStored

    /** Distinct ref per save, so cleanup assertions identify the exact file. */
    private fun nextStored(): StoredFile {
        saveCount++
        return StoredFile("private://media/imported_$saveCount.jpg", "image/jpeg", 100, 4, 3)
            .also { lastStored = it }
    }

    override suspend fun saveImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> {
        input.readBytes()
        return Result.Success(nextStored())
    }

    override suspend fun saveSurveyImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> = saveImageStream(input, mimeType, maxBytes)

    override suspend fun createTempFile(): AppResult<String> = Result.Success("private://tmp/x")

    override suspend fun promoteTempFile(tempRef: String, mimeType: String): AppResult<StoredFile> =
        Result.Success(nextStored())

    /** When set, [delete] records the attempt and then throws this. */
    var deleteThrowable: Throwable? = null

    override suspend fun delete(ref: String): AppResult<Unit> {
        deletedRefs += ref
        deleteThrowable?.let { throw it }
        return Result.Success(Unit)
    }

    var cleanupCalls = 0
    var cleanupThrowable: Throwable? = null

    /** When set, [cleanupTempFiles] returns this instead of Success. */
    var cleanupResult: AppResult<Unit>? = null

    override suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit> {
        cleanupCalls++
        cleanupThrowable?.let { t ->
            cleanupThrowable = null
            throw t
        }
        cleanupResult?.let { return it }
        return Result.Success(Unit)
    }

    /** When set, [listMediaRefs] returns this instead of an empty success. */
    var listResult: AppResult<List<String>>? = null

    /** Hook invoked inside [listMediaRefs] (race simulation). */
    var onListMediaRefs: (() -> Unit)? = null

    var existenceCalls = 0
    var existenceResult: AppResult<Boolean>? = null
    var existenceThrowable: Throwable? = null

    var sameFileResult: AppResult<Boolean>? = null
    var sameFileThrowable: Throwable? = null
    val sameFileCalls = mutableListOf<Pair<String, String>>()

    override suspend fun existsResult(ref: String): AppResult<Boolean> {
        existenceCalls++
        existenceThrowable?.let { t ->
            existenceThrowable = null
            throw t
        }
        existenceResult?.let { return it }
        // Unlike the conservative port default, this fake's listing is
        // deliberately unfiltered, so absence from it is a proven absence.
        return when (val listed = listMediaRefs()) {
            is Result.Success -> Result.Success(listed.value.contains(ref))
            is Result.Failure -> listed
        }
    }

    /** This fake's distinct refs are canonical identities; real aliases are covered by AppFileStore tests. */
    override suspend fun sameFile(firstRef: String, secondRef: String): AppResult<Boolean> {
        sameFileCalls += firstRef to secondRef
        sameFileThrowable?.let { t ->
            sameFileThrowable = null
            throw t
        }
        if (firstRef == secondRef) return Result.Success(true)
        return sameFileResult ?: Result.Success(false)
    }

    // Remote blob APIs are unused by this fake's suites; fail loudly if hit.
    override suspend fun openReadStream(ref: String): AppResult<InputStream> =
        throw UnsupportedOperationException("openReadStream not in this fake")

    override suspend fun saveStreamToTemp(input: InputStream, maxBytes: Long): AppResult<StoredBlob> =
        throw UnsupportedOperationException("saveStreamToTemp not in this fake")

    override suspend fun promoteTempBlob(tempRef: String, mimeType: String): AppResult<StoredBlob> =
        throw UnsupportedOperationException("promoteTempBlob not in this fake")

    override suspend fun listMediaRefs(): AppResult<List<String>> {
        onListMediaRefs?.invoke()
        listResult?.let { return it }
        return Result.Success(emptyList())
    }
}

private object UnconfinedProvider : DispatcherProvider {
    override val main: CoroutineDispatcher = Dispatchers.Unconfined
    override val io: CoroutineDispatcher = Dispatchers.Unconfined
    override val default: CoroutineDispatcher = Dispatchers.Unconfined
    override val unconfined: CoroutineDispatcher = Dispatchers.Unconfined
}

/** Mutable test clock; defaults to the epoch so age-based sweep logic stays inert unless a test advances it. */
private class FakeClock(var nowMs: Long = 0L) : Clock {
    override fun now(): Instant = Instant.ofEpochMilli(nowMs)
}

@OptIn(ExperimentalCoroutinesApi::class)
class MediaRepositoryImplImportTest {

    private fun repository(
        dao: FakeDao,
        files: FakeFileStore,
        clock: FakeClock = FakeClock(),
    ) = MediaRepositoryImpl(
        dao = dao,
        fileStore = files,
        dispatchers = UnconfinedProvider,
        clock = clock,
    )

    private fun entity(
        id: String,
        ref: String = "private://media/$id.jpg",
        mimeType: String = "image/jpeg",
        createdAtEpochMs: Long = 1,
        source: String = "CAMERA",
    ) = MediaEntity(
        id = id,
        ref = ref,
        mimeType = mimeType,
        widthPx = 1,
        heightPx = 1,
        sizeBytes = 1,
        createdAtEpochMs = createdAtEpochMs,
        source = source,
    )

    @Test
    fun import_success_registers_row_and_keeps_file() = runTest {
        val dao = FakeDao()
        val files = FakeFileStore()
        val repository = repository(dao, files)

        val result = repository.importPicked(
            openStream = { ByteArrayInputStream(byteArrayOf(1, 2, 3)) },
            mimeType = "image/jpeg",
        )

        assertTrue(result is Result.Success)
        assertEquals(1, dao.rows.size)
        assertEquals(files.stored.ref, dao.rows.single().ref)
        assertTrue(files.deletedRefs.isEmpty())
        // getById round-trips the registered row.
        val fetched = repository.getById(dao.rows.single().id)
        assertTrue(fetched is Result.Success)
        assertEquals(files.stored.ref, (fetched as Result.Success).value.ref)
    }

    @Test
    fun import_closeThrowsAfterSave_successIsNotMaskedAndRowIsRegistered() = runTest {
        val dao = FakeDao()
        val files = FakeFileStore()
        val repository = repository(dao, files)

        val result = repository.importPicked(
            openStream = {
                object : ByteArrayInputStream(byteArrayOf(1, 2, 3)) {
                    override fun close() {
                        throw IOException("provider close failed")
                    }
                }
            },
            mimeType = "image/jpeg",
        )

        assertTrue("a close failure after a successful save must not lose the result", result is Result.Success)
        assertEquals(1, dao.rows.size)
        assertEquals(files.stored.ref, dao.rows.single().ref)
        assertTrue(files.deletedRefs.isEmpty())
    }

    @Test
    fun import_closeThrowsErrorAfterSave_successIsNotMaskedAndRowIsRegistered() = runTest {
        // Pass-63 S2: an Error from close() after a completed save must not
        // discard the promoted file's only handle (orphan leak + lost row).
        val dao = FakeDao()
        val files = FakeFileStore()
        val repository = repository(dao, files)

        val result = repository.importPicked(
            openStream = {
                object : ByteArrayInputStream(byteArrayOf(1, 2, 3)) {
                    override fun close() {
                        throw AssertionError("provider close boom")
                    }
                }
            },
            mimeType = "image/jpeg",
        )

        assertTrue("a close Error after a successful save must not lose the result", result is Result.Success)
        assertEquals(1, dao.rows.size)
        assertEquals(files.stored.ref, dao.rows.single().ref)
        assertTrue(files.deletedRefs.isEmpty())
    }

    @Test
    fun import_register_failure_deletes_promoted_file() = runTest {
        val dao = FakeDao().apply { insertThrowable = IOException("db down") }
        val files = FakeFileStore()
        val repository = repository(dao, files)

        val result = repository.importPicked(
            openStream = { ByteArrayInputStream(byteArrayOf(1)) },
            mimeType = "image/jpeg",
        )

        assertTrue(result is Result.Failure)
        assertEquals("ERR_MEDIA_DB_FAILED", (result as Result.Failure).error.code)
        assertEquals(listOf(files.stored.ref), files.deletedRefs)
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun import_cancellation_during_register_deletes_promoted_file_and_propagates() = runTest {
        val dao = FakeDao().apply { insertThrowable = CancellationException("cancelled") }
        val files = FakeFileStore()
        val repository = repository(dao, files)

        var propagated = false
        try {
            repository.importPicked(
                openStream = { ByteArrayInputStream(byteArrayOf(1)) },
                mimeType = "image/jpeg",
            )
        } catch (t: CancellationException) {
            propagated = true
        }

        assertTrue(propagated)
        assertEquals(listOf(files.stored.ref), files.deletedRefs)
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun import_unreadable_stream_is_business_failure_without_touching_store() = runTest {
        val dao = FakeDao()
        val files = FakeFileStore()
        val repository = repository(dao, files)

        val result = repository.importPicked(
            openStream = { throw IOException("grant expired") },
            mimeType = "image/jpeg",
        )

        assertTrue(result is Result.Failure)
        assertEquals("ERR_MEDIA_UNREADABLE", (result as Result.Failure).error.code)
        assertTrue(files.deletedRefs.isEmpty())
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun import_cancellation_after_insert_commits_rolls_back_row_and_deletes_file() = runTest {
        // Regression: insertedId must be recorded before dao.insert, otherwise
        // a cancellation landing as the transaction commits leaves a row
        // pointing at the file the caller deletes during cleanup.
        val dao = FakeDao().apply {
            postCommitInsertThrowable = CancellationException("cancelled after commit")
        }
        val files = FakeFileStore()
        val repository = repository(dao, files)

        var propagated = false
        try {
            repository.importPicked(
                openStream = { ByteArrayInputStream(byteArrayOf(1)) },
                mimeType = "image/jpeg",
            )
        } catch (t: CancellationException) {
            propagated = true
        }

        assertTrue(propagated)
        assertTrue("committed row must be rolled back", dao.rows.isEmpty())
        assertEquals(listOf(files.stored.ref), files.deletedRefs)
    }

    @Test
    fun registerCaptured_cancellationAtIoBoundary_rollsBackCommittedRow() = runTest {
        val dao = FakeDao()
        val files = FakeFileStore()
        val repository = repository(dao, files)
        val stored = StoredFile("private://media/camera.jpg", "image/jpeg", 10, 2, 2)
        var propagated = false
        lateinit var job: Job
        dao.afterInsert = { job.cancel() }

        job = launch {
            try {
                repository.registerCaptured(stored)
            } catch (t: CancellationException) {
                propagated = true
                throw t
            }
        }
        job.join()
        runCurrent()

        assertTrue("cancellation must propagate", propagated)
        assertTrue("a row committed before boundary cancellation must be rolled back", dao.rows.isEmpty())
    }

    @Test
    fun importPicked_cancellationAtIoBoundary_rollsBackRowAndDeletesFile() = runTest {
        val dao = FakeDao()
        val files = FakeFileStore()
        val repository = repository(dao, files)
        var propagated = false
        lateinit var job: Job
        dao.afterInsert = { job.cancel() }

        job = launch {
            try {
                repository.importPicked(
                    openStream = { ByteArrayInputStream(byteArrayOf(1)) },
                    mimeType = "image/jpeg",
                )
            } catch (t: CancellationException) {
                propagated = true
                throw t
            }
        }
        job.join()
        runCurrent()

        assertTrue("cancellation must propagate", propagated)
        assertTrue("a row committed before boundary cancellation must be rolled back", dao.rows.isEmpty())
        assertEquals(
            "the promoted file must be cleaned up on boundary cancellation",
            listOf(files.stored.ref),
            files.deletedRefs,
        )
    }

    @Test
    fun import_postCommitInsertException_rollsBackRowAndPreservesTypedFailure() = runTest {
        val failure = IOException("insert committed then failed")
        val dao = FakeDao().apply { postCommitInsertThrowable = failure }
        val files = FakeFileStore()
        val repository = repository(dao, files)

        val result = repository.importPicked(
            openStream = { ByteArrayInputStream(byteArrayOf(1)) },
            mimeType = "image/jpeg",
        )

        assertTrue(result is Result.Failure)
        val typedFailure = result as Result.Failure
        assertEquals("ERR_MEDIA_DB_FAILED", typedFailure.error.code)
        assertTrue("the original insert failure must remain the cause", typedFailure.error.cause === failure)
        assertTrue("a committed row must be rolled back before caller cleanup", dao.rows.isEmpty())
        assertEquals(listOf(files.stored.ref), files.deletedRefs)
    }

    @Test
    fun import_postCommitInsertError_rollsBackRowAndPropagatesOriginalError() = runTest {
        val failure = AssertionError("insert committed then failed")
        val dao = FakeDao().apply { postCommitInsertThrowable = failure }
        val files = FakeFileStore()
        val repository = repository(dao, files)

        var propagated: Throwable? = null
        try {
            repository.importPicked(
                openStream = { ByteArrayInputStream(byteArrayOf(1)) },
                mimeType = "image/jpeg",
            )
        } catch (t: Throwable) {
            propagated = t
        }

        assertTrue("the original Error type must propagate", propagated is AssertionError)
        assertEquals("insert committed then failed", propagated?.message)
        assertTrue("a committed row must be rolled back before caller cleanup", dao.rows.isEmpty())
        assertEquals(listOf(files.stored.ref), files.deletedRefs)
    }

    @Test
    fun delete_cancellation_after_row_commit_still_cleans_up_file() = runTest {
        // Regression: CancellationException from dao.deleteById propagated
        // out of runCatchingAppErrorAsync and skipped the file cleanup when
        // the row deletion had already committed (row gone, file orphaned).
        val dao = FakeDao()
        val files = FakeFileStore()
        val repository = repository(dao, files)
        val item = (repository.importPicked(
            openStream = { ByteArrayInputStream(byteArrayOf(1)) },
            mimeType = "image/jpeg",
        ) as Result.Success).value
        check(dao.rows.size == 1)
        dao.postCommitDeleteThrowable = CancellationException("cancelled after commit")

        var propagated = false
        try {
            repository.delete(item.id)
        } catch (t: CancellationException) {
            propagated = true
        }

        assertTrue("cancellation must propagate to the caller", propagated)
        assertTrue("committed row deletion stays", dao.rows.isEmpty())
        assertEquals("file cleanup must not be skipped", listOf(item.ref), files.deletedRefs)
    }

    @Test
    fun delete_postCommitException_cleansUpFileAndPreservesTypedFailure() = runTest {
        val failure = IOException("delete committed then failed")
        val dao = FakeDao()
        val files = FakeFileStore()
        val repository = repository(dao, files)
        val item = (repository.importPicked(
            openStream = { ByteArrayInputStream(byteArrayOf(1)) },
            mimeType = "image/jpeg",
        ) as Result.Success).value
        dao.postCommitDeleteThrowable = failure

        val result = repository.delete(item.id)

        assertTrue(result is Result.Failure)
        val typedFailure = result as Result.Failure
        assertEquals("ERR_MEDIA_DB_FAILED", typedFailure.error.code)
        assertTrue(typedFailure.error.cause === failure)
        assertTrue(dao.rows.isEmpty())
        assertEquals("a committed row deletion must still clean up its file", listOf(item.ref), files.deletedRefs)
    }

    @Test
    fun delete_postCommitError_cleansUpFileAndPropagatesOriginalError() = runTest {
        val failure = AssertionError("delete committed then failed")
        val dao = FakeDao()
        val files = FakeFileStore()
        val repository = repository(dao, files)
        val item = (repository.importPicked(
            openStream = { ByteArrayInputStream(byteArrayOf(1)) },
            mimeType = "image/jpeg",
        ) as Result.Success).value
        dao.postCommitDeleteThrowable = failure

        var propagated: Throwable? = null
        try {
            repository.delete(item.id)
        } catch (t: Throwable) {
            propagated = t
        }

        assertTrue(propagated === failure)
        assertTrue(dao.rows.isEmpty())
        assertEquals(listOf(item.ref), files.deletedRefs)
    }

    @Test
    fun prune_cancellation_after_row_commit_still_cleans_up_file() = runTest {
        // Same commit-then-cancel hazard as delete(), on the prune path.
        val dao = FakeDao()
        val files = FakeFileStore()
        val repository = repository(dao, files)
        val first = (repository.importPicked(
            openStream = { ByteArrayInputStream(byteArrayOf(1)) },
            mimeType = "image/jpeg",
        ) as Result.Success).value
        val second = (repository.importPicked(
            openStream = { ByteArrayInputStream(byteArrayOf(2)) },
            mimeType = "image/jpeg",
        ) as Result.Success).value
        check(dao.rows.size == 2)
        // Distinct refs per save: the cleanup assertion below identifies the
        // EXACT file (the oldest), not just "some import".
        assertTrue("fake hands out distinct refs per save", first.ref != second.ref)
        dao.postCommitDeleteThrowable = CancellationException("cancelled after commit")

        var propagated = false
        try {
            repository.pruneLibrary(maxBytes = Long.MAX_VALUE, maxCount = 1)
        } catch (t: CancellationException) {
            propagated = true
        }

        assertTrue("cancellation must propagate to the caller", propagated)
        // The oldest row's delete committed before cancellation landed: the
        // row is gone and its file cleanup ran before the rethrow.
        assertEquals(listOf(second.id), dao.rows.map { it.id })
        assertEquals("the OLDEST file's cleanup must not be skipped", listOf(first.ref), files.deletedRefs)
    }

    @Test
    fun prune_postCommitException_cleansUpFileAndPreservesTypedFailure() = runTest {
        val failure = IOException("prune committed then failed")
        val dao = FakeDao()
        val files = FakeFileStore()
        val repository = repository(dao, files)
        val first = (repository.importPicked(
            openStream = { ByteArrayInputStream(byteArrayOf(1)) },
            mimeType = "image/jpeg",
        ) as Result.Success).value
        val second = (repository.importPicked(
            openStream = { ByteArrayInputStream(byteArrayOf(2)) },
            mimeType = "image/jpeg",
        ) as Result.Success).value
        dao.postCommitDeleteThrowable = failure

        val result = repository.pruneLibrary(maxBytes = Long.MAX_VALUE, maxCount = 1)

        assertTrue(result is Result.Failure)
        val typedFailure = result as Result.Failure
        assertEquals("ERR_MEDIA_DB_FAILED", typedFailure.error.code)
        assertTrue(typedFailure.error.cause === failure)
        assertEquals(listOf(second.id), dao.rows.map { it.id })
        assertEquals(listOf(first.ref), files.deletedRefs)
    }

    @Test
    fun prune_postCommitError_cleansUpFileAndPropagatesOriginalError() = runTest {
        val failure = AssertionError("prune committed then failed")
        val dao = FakeDao()
        val files = FakeFileStore()
        val repository = repository(dao, files)
        val first = (repository.importPicked(
            openStream = { ByteArrayInputStream(byteArrayOf(1)) },
            mimeType = "image/jpeg",
        ) as Result.Success).value
        val second = (repository.importPicked(
            openStream = { ByteArrayInputStream(byteArrayOf(2)) },
            mimeType = "image/jpeg",
        ) as Result.Success).value
        dao.postCommitDeleteThrowable = failure

        var propagated: Throwable? = null
        try {
            repository.pruneLibrary(maxBytes = Long.MAX_VALUE, maxCount = 1)
        } catch (t: Throwable) {
            propagated = t
        }

        assertTrue(propagated === failure)
        assertEquals(listOf(second.id), dao.rows.map { it.id })
        assertEquals(listOf(first.ref), files.deletedRefs)
    }

    @Test
    fun getById_corrupt_row_is_typed_not_found_like_observe_quarantine() = runTest {
        // Regression: a corrupt row used to surface as ERR_MEDIA_DB_FAILED
        // (toDomain threw) while the observe paths quarantine it — getById
        // must align with the quarantine as typed ERR_MEDIA_NOT_FOUND.
        val dao = FakeDao()
        dao.addRow(entity(id = "bad", mimeType = "video/mp4", createdAtEpochMs = 2, source = "PICKED"))
        val repository = repository(dao, FakeFileStore())

        val result = repository.getById("bad")

        assertTrue(result is Result.Failure)
        assertEquals("ERR_MEDIA_NOT_FOUND", (result as Result.Failure).error.code)
    }

    @Test
    fun observeLibrary_sweep_cancelled_first_time_retries_on_next_collection() = runTest {
        // Regression: the once-per-process sweep flag must not be consumed by
        // a collection cancelled mid-sweep.
        val dao = FakeDao()
        val files = FakeFileStore().apply {
            cleanupThrowable = CancellationException("cancelled during sweep")
        }
        val repository = repository(dao, files)

        var propagated = false
        try {
            repository.observeLibrary().first()
        } catch (t: CancellationException) {
            propagated = true
        }
        assertTrue(propagated)
        assertEquals(1, files.cleanupCalls)

        val result = repository.observeLibrary().first()
        assertTrue(result is Result.Success)
        assertEquals(2, files.cleanupCalls)
    }

    private fun ioFailure(code: String) = Result.Failure(
        AppError.System(code = code, message = "io boom", subsystem = AppError.Subsystem.FILES),
    )

    @Test
    fun observeLibrary_sweep_temp_failure_result_retries_on_next_collection() = runTest {
        // A Failure RESULT (not a thrown exception) must not consume the
        // once-per-process sweep flag either.
        val dao = FakeDao()
        val files = FakeFileStore().apply { cleanupResult = ioFailure("ERR_FILE_IO_FAILED") }
        val repository = repository(dao, files)

        repository.observeLibrary().first()
        assertEquals(1, files.cleanupCalls)

        files.cleanupResult = null
        repository.observeLibrary().first()
        assertEquals(2, files.cleanupCalls)
    }

    @Test
    fun observeLibrary_sweep_list_failure_retries_on_next_collection() = runTest {
        val dao = FakeDao()
        val files = FakeFileStore().apply { listResult = ioFailure("ERR_FILE_IO_FAILED") }
        val repository = repository(dao, files)

        repository.observeLibrary().first()
        assertEquals(1, files.cleanupCalls)

        files.listResult = Result.Success(emptyList())
        repository.observeLibrary().first()
        assertEquals(2, files.cleanupCalls)
    }

    @Test
    fun observeLibrary_sweep_never_deletes_ref_registered_during_listing() = runTest {
        // Simulates a registration landing between listing and deleting:
        // under the sweep mutex the snapshot (taken after listing) must
        // include the new row, so its file survives.
        val dao = FakeDao()
        val files = FakeFileStore().apply {
            listResult = Result.Success(listOf("private://media/new.jpg", "private://media/orphan.jpg"))
            onListMediaRefs = {
                dao.addRow(entity(id = "new", ref = "private://media/new.jpg"))
            }
        }
        val repository = repository(dao, files)

        repository.observeLibrary().first()

        assertEquals(listOf("private://media/orphan.jpg"), files.deletedRefs)
    }

    @Test
    fun observeLibrary_sweep_never_deletes_file_of_corrupt_row() = runTest {
        // Regression: knownRefs was built only from VALID mapped rows, so a
        // corrupt row's file was deleted as an orphan while the row remained.
        // Refs from ALL rows must count as known.
        val dao = FakeDao()
        dao.addRow(entity(id = "bad", mimeType = "video/mp4", createdAtEpochMs = 2, source = "PICKED"))
        val files = FakeFileStore().apply {
            listResult = Result.Success(listOf("private://media/bad.jpg", "private://media/orphan.jpg"))
        }
        val repository = repository(dao, files)

        val result = repository.observeLibrary().first()

        assertTrue(result is Result.Success)
        assertEquals(listOf("private://media/orphan.jpg"), files.deletedRefs)
        assertEquals("corrupt row is quarantined from the library, not swept", 1, dao.rows.size)
    }

    @Test
    fun observeLibrary_sweep_removes_old_dangling_row() = runTest {
        // A valid row older than the orphan grace whose file is absent from
        // the (grace-filtered) listing is dangling — the sweep removes it.
        val clock = FakeClock(nowMs = 1_000_000L)
        val dao = FakeDao()
        dao.addRow(entity(id = "old", createdAtEpochMs = 1_000_000L - 120_000L))
        val files = FakeFileStore() // listMediaRefs → Success(emptyList()): the file is missing
        val repository = repository(dao, files, clock)

        repository.observeLibrary().first()

        assertTrue("dangling row past the grace period must be reconciled", dao.rows.isEmpty())
    }

    @Test
    fun observeLibrary_sweep_keeps_young_row_with_unlisted_file() = runTest {
        // Within the grace period a row is never reconciled: its file may
        // simply be unlisted yet (promotion/insert still in flight).
        val clock = FakeClock(nowMs = 1_000_000L)
        val dao = FakeDao()
        dao.addRow(entity(id = "young", createdAtEpochMs = 1_000_000L - 30_000L))
        val repository = repository(dao, FakeFileStore(), clock)

        val result = repository.observeLibrary().first()

        assertTrue(result is Result.Success)
        assertEquals(listOf("young"), (result as Result.Success).value.map { it.id })
        assertEquals(1, dao.rows.size)
    }

    @Test
    fun observeLibrary_sweep_reconcile_failure_retries_on_next_collection() = runTest {
        // A failed dangling-row reconcile must not consume the once-flag:
        // the next collection re-runs the sweep and succeeds.
        val clock = FakeClock(nowMs = 1_000_000L)
        val dao = FakeDao().apply { deleteThrowable = IOException("db locked") }
        dao.addRow(entity(id = "old", createdAtEpochMs = 1_000_000L - 120_000L))
        val files = FakeFileStore()
        val repository = repository(dao, files, clock)

        repository.observeLibrary().first()
        assertEquals(1, files.cleanupCalls)
        assertEquals("failed reconcile leaves the row in place", 1, dao.rows.size)

        repository.observeLibrary().first()
        assertEquals(2, files.cleanupCalls)
        assertTrue("retried sweep reconciles the dangling row", dao.rows.isEmpty())
    }

    @Test
    fun observeLibrary_sweep_existence_failure_preserves_row_and_retries() = runTest {
        val clock = FakeClock(nowMs = 1_000_000L)
        val dao = FakeDao()
        dao.addRow(entity(id = "old", createdAtEpochMs = 1_000_000L - 120_000L))
        val files = FakeFileStore().apply {
            existenceResult = ioFailure("ERR_FILE_IO_FAILED")
        }
        val repository = repository(dao, files, clock)

        repository.observeLibrary().first()

        assertEquals("uncertain existence must retain the row", 1, dao.rows.size)
        assertEquals(1, files.existenceCalls)

        files.existenceResult = Result.Success(false)
        repository.observeLibrary().first()

        assertTrue("a later proven-absent check reconciles the row", dao.rows.isEmpty())
        assertEquals("the failed sweep must be retried", 2, files.existenceCalls)
    }

    @Test
    fun observeLibrary_sweep_identity_failure_preserves_files_and_retries() = runTest {
        val dao = FakeDao()
        dao.addRow(entity(id = "owner", ref = "private://media/owner.jpg"))
        val files = FakeFileStore().apply {
            listResult = Result.Success(
                listOf("private://media/owner.jpg", "private://media/orphan.jpg"),
            )
            sameFileResult = ioFailure("ERR_FILE_IDENTITY_UNKNOWN")
        }
        val repository = repository(dao, files)

        repository.observeLibrary().first()

        assertTrue("uncertain identity must not delete an orphan", files.deletedRefs.isEmpty())
        assertEquals("uncertain identity must not reconcile rows", 1, dao.rows.size)

        files.sameFileResult = null
        repository.observeLibrary().first()

        assertEquals(listOf("private://media/orphan.jpg"), files.deletedRefs)
        assertEquals("the uncertain sweep must be retried", 2, files.cleanupCalls)
    }

    @Test
    fun delete_file_cleanup_throwable_is_contained_after_row_removal() = runTest {
        val dao = FakeDao()
        val files = FakeFileStore().apply { deleteThrowable = IOException("fs stuck") }
        val repository = repository(dao, files)
        val item = (repository.importPicked(
            openStream = { ByteArrayInputStream(byteArrayOf(1)) },
            mimeType = "image/jpeg",
        ) as Result.Success).value
        check(dao.rows.size == 1)

        val result = repository.delete(item.id)

        // Row is gone (UI consistent) and the delete still reports Success;
        // the file-cleanup failure is logged, residue is sweepable later.
        assertTrue(result is Result.Success)
        assertTrue(dao.rows.isEmpty())
        assertEquals(listOf(item.ref), files.deletedRefs.filter { it == item.ref })
    }

    @Test
    fun observeLibrary_quarantines_unknown_source_rows() = runTest {
        val dao = FakeDao()
        dao.addRow(entity(id = "bogus", createdAtEpochMs = 2, source = "BOGUS"))
        dao.addRow(entity(id = "ok", createdAtEpochMs = 1))
        val repository = repository(dao, FakeFileStore())

        val result = repository.observeLibrary().first()

        assertTrue(result is Result.Success)
        assertEquals(listOf("ok"), (result as Result.Success).value.map { it.id })
    }

    @Test
    fun observeLibrary_quarantines_corrupt_rows_instead_of_failing_library() = runTest {
        val dao = FakeDao()
        dao.addRow(entity(id = "bad", mimeType = "video/mp4", createdAtEpochMs = 2, source = "PICKED"))
        dao.addRow(entity(id = "ok", createdAtEpochMs = 1))
        val repository = repository(dao, FakeFileStore())

        val result = repository.observeLibrary().first()

        assertTrue(result is Result.Success)
        assertEquals(listOf("ok"), (result as Result.Success).value.map { it.id })
    }

    @Test
    fun observeById_emits_item_then_null_after_row_removal() = runTest {
        val dao = FakeDao()
        dao.addRow(entity(id = "one"))
        val repository = repository(dao, FakeFileStore())

        val present = repository.observeById("one").first()
        assertTrue(present is Result.Success)
        assertEquals("one", (present as Result.Success).value?.id)

        dao.clearRows()
        val gone = repository.observeById("one").first()
        assertTrue(gone is Result.Success)
        assertEquals(null, (gone as Result.Success).value)
    }

    @Test
    fun observeById_quarantines_corrupt_row_to_null() = runTest {
        val dao = FakeDao()
        dao.addRow(entity(id = "bad", mimeType = "video/mp4", createdAtEpochMs = 2, source = "PICKED"))
        val repository = repository(dao, FakeFileStore())

        val result = repository.observeById("bad").first()

        assertTrue(result is Result.Success)
        assertEquals(null, (result as Result.Success).value)
    }

    @Test
    fun observeLibrary_retry_budget_resets_after_successful_emission() = runTest {
        // Regression: retryWhen's attempt counter is monotonic per
        // collection — without a reset, the 4th lifetime failure (here:
        // successes interleaved with failures) surfaces a terminal Failure
        // and completes. Each restart re-emits then throws once; with the
        // reset, every emission is a Success forever.
        val dao = FakeDao().apply {
            observeAllOverride = flow {
                emit(emptyList())
                throw IOException("transient db failure")
            }
        }
        val repository = repository(dao, FakeFileStore())

        val results = repository.observeLibrary().take(5).toList()

        assertEquals(5, results.size)
        assertTrue(results.all { it is Result.Success })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun observeLibrary_single_collection_reacts_to_row_insert() = runTest {
        // Regression: FakeDao.observeAll used to hand out a fresh snapshot
        // flow per call, so one collection could never emit twice. Backed by
        // a MutableStateFlow now: a single collection reacts to an insert.
        val dao = FakeDao()
        val repository = repository(dao, FakeFileStore())

        val deferred = async { repository.observeLibrary().take(2).toList() }
        runCurrent()
        dao.addRow(entity(id = "one"))

        val results = deferred.await()
        assertEquals(2, results.size)
        assertTrue((results[0] as Result.Success).value.isEmpty())
        assertEquals(listOf("one"), (results[1] as Result.Success).value.map { it.id })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun observeById_single_collection_reacts_to_row_removal() = runTest {
        // One collection, two emissions: item present, then null after the
        // row disappears (proves reactive invalidation, not re-collection).
        val dao = FakeDao()
        dao.addRow(entity(id = "one"))
        val repository = repository(dao, FakeFileStore())

        val deferred = async { repository.observeById("one").take(2).toList() }
        runCurrent()
        dao.removeRow("one")

        val results = deferred.await()
        assertEquals(2, results.size)
        assertEquals("one", (results[0] as Result.Success).value?.id)
        assertEquals(null, (results[1] as Result.Success).value)
    }

    @Test
    fun observeLibrary_concurrent_collectors_share_one_sweep() = runTest {
        // Regression: with the old CAS flag, a second collector arriving
        // while the first sweep was cancelled/skipped could pass the sweep
        // point without it ever running. Both collectors must trigger the
        // sweep exactly once between them (serialized by the sweep mutex).
        val dao = FakeDao()
        val files = FakeFileStore()
        val repository = repository(dao, files)

        val first = async { repository.observeLibrary().first() }
        val second = async { repository.observeLibrary().first() }
        advanceUntilIdle()

        assertTrue(first.await() is Result.Success)
        assertTrue(second.await() is Result.Success)
        assertEquals(1, files.cleanupCalls)
    }
}
