package com.template.data.media

import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.foundation.time.Clock
import com.template.core.persistence.media.MediaDao
import com.template.core.persistence.media.MediaEntity
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.time.Instant

private class FakeDao : MediaDao {
    val rows = mutableListOf<MediaEntity>()
    var insertThrowable: Throwable? = null

    /** When true, the insert commits the row and then throws CancellationException. */
    var commitThenCancelInsert = false

    override fun observeAll(): Flow<List<MediaEntity>> = MutableStateFlow(rows.toList())

    override suspend fun selectAllOldestFirst(): List<MediaEntity> = rows.toList()

    override suspend fun getById(id: String): MediaEntity? = rows.firstOrNull { it.id == id }

    override suspend fun selectAllRefs(): List<String> = rows.map { it.ref }

    override suspend fun insert(entity: MediaEntity) {
        if (commitThenCancelInsert) {
            rows += entity
            throw CancellationException("cancelled after commit")
        }
        insertThrowable?.let { throw it }
        rows += entity
    }

    override suspend fun deleteById(id: String) {
        rows.removeAll { it.id == id }
    }
}

private class FakeFileStore : FileStorePort {
    val deletedRefs = mutableListOf<String>()
    val stored = StoredFile("private://media/imported.jpg", "image/jpeg", 100, 4, 3)

    override suspend fun saveImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> {
        input.readBytes()
        return Result.Success(stored)
    }

    override suspend fun createTempFile(): AppResult<String> = Result.Success("private://tmp/x")

    override suspend fun promoteTempFile(tempRef: String, mimeType: String): AppResult<StoredFile> =
        Result.Success(stored)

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

class MediaRepositoryImplImportTest {

    private fun repository(dao: FakeDao, files: FakeFileStore) = MediaRepositoryImpl(
        dao = dao,
        fileStore = files,
        dispatchers = UnconfinedProvider,
        clock = Clock { Instant.EPOCH },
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
        assertEquals("private://media/imported.jpg", (fetched as Result.Success).value.ref)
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
        val dao = FakeDao().apply { commitThenCancelInsert = true }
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
                dao.rows += MediaEntity(
                    id = "new", ref = "private://media/new.jpg", mimeType = "image/jpeg",
                    widthPx = 1, heightPx = 1, sizeBytes = 1, createdAtEpochMs = 1, source = "CAMERA",
                )
            }
        }
        val repository = repository(dao, files)

        repository.observeLibrary().first()

        assertEquals(listOf("private://media/orphan.jpg"), files.deletedRefs)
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
        dao.rows += MediaEntity(
            id = "bogus", ref = "private://media/bogus.jpg", mimeType = "image/jpeg",
            widthPx = 1, heightPx = 1, sizeBytes = 1, createdAtEpochMs = 2, source = "BOGUS",
        )
        dao.rows += MediaEntity(
            id = "ok", ref = "private://media/ok.jpg", mimeType = "image/jpeg",
            widthPx = 1, heightPx = 1, sizeBytes = 1, createdAtEpochMs = 1, source = "CAMERA",
        )
        val repository = repository(dao, FakeFileStore())

        val result = repository.observeLibrary().first()

        assertTrue(result is Result.Success)
        assertEquals(listOf("ok"), (result as Result.Success).value.map { it.id })
    }

    @Test
    fun observeLibrary_quarantines_corrupt_rows_instead_of_failing_library() = runTest {
        val dao = FakeDao()
        dao.rows += MediaEntity(
            id = "bad", ref = "private://media/bad.jpg", mimeType = "video/mp4",
            widthPx = 1, heightPx = 1, sizeBytes = 1, createdAtEpochMs = 2, source = "PICKED",
        )
        dao.rows += MediaEntity(
            id = "ok", ref = "private://media/ok.jpg", mimeType = "image/jpeg",
            widthPx = 1, heightPx = 1, sizeBytes = 1, createdAtEpochMs = 1, source = "CAMERA",
        )
        val repository = repository(dao, FakeFileStore())

        val result = repository.observeLibrary().first()

        assertTrue(result is Result.Success)
        assertEquals(listOf("ok"), (result as Result.Success).value.map { it.id })
    }
}
