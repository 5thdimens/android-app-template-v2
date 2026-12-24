package com.template.data.media

import android.database.sqlite.SQLiteFullException
import com.template.core.foundation.result.Result
import com.template.core.persistence.media.MediaDao
import com.template.core.persistence.media.MediaEntity
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class MediaRepositoryStorageFullTest {

    private class ThrowingInsertDao(private val throwable: Throwable) : MediaDao {
        override fun observeAll(): Flow<List<MediaEntity>> = flowOf(emptyList())
        override suspend fun selectAllOldestFirst(): List<MediaEntity> = emptyList()
        override suspend fun getById(id: String): MediaEntity? = null
        override fun observeById(id: String): Flow<MediaEntity?> = flowOf(null)
        override suspend fun selectAllRefs(): List<String> = emptyList()
        override suspend fun insert(entity: MediaEntity) { throw throwable }
        override suspend fun deleteById(id: String) = Unit
    }

    private class NoopFileStore : FileStorePort {
        override suspend fun saveImageStream(input: InputStream, mimeType: String?, maxBytes: Long) =
            Result.Success(StoredFile("private://media/a.jpg", "image/jpeg", 10))
        override suspend fun saveSurveyImageStream(input: InputStream, mimeType: String?, maxBytes: Long) =
            saveImageStream(input, mimeType, maxBytes)
        override suspend fun createTempFile() = Result.Success("private://tmp/t.jpg")
        override suspend fun promoteTempFile(tempRef: String, mimeType: String) =
            Result.Success(StoredFile(tempRef, mimeType, 10))
        override suspend fun delete(ref: String) = Result.Success(Unit)
        override suspend fun cleanupTempFiles(olderThan: java.time.Instant) = Result.Success(Unit)
        override suspend fun openReadStream(ref: String): Result<InputStream> =
            Result.Success(ByteArrayInputStream(byteArrayOf(1, 2, 3)))
        override suspend fun saveStreamToTemp(input: InputStream, maxBytes: Long) =
            throw UnsupportedOperationException()
        override suspend fun promoteTempBlob(tempRef: String, mimeType: String): com.template.core.foundation.result.AppResult<com.template.domain.media.model.StoredBlob> =
            throw UnsupportedOperationException()
        override suspend fun promoteTempBlob(tempRef: String, mimeType: String, maxBytes: Long): com.template.core.foundation.result.AppResult<com.template.domain.media.model.StoredBlob> =
            throw UnsupportedOperationException()
        override suspend fun listMediaRefs() = Result.Success(emptyList<String>())
    }

    @Test
    fun sqliteFullException_mapsToStorageFullCode() = runBlocking {
        val repo = MediaRepositoryImpl(
            dao = ThrowingInsertDao(SQLiteFullException("database or disk is full")),
            fileStore = NoopFileStore(),
        )

        val result = repo.registerCaptured(StoredFile("private://media/a.jpg", "image/jpeg", 10))

        assertTrue(result is Result.Failure)
        assertEquals(
            FileStorePort.ERR_STORAGE_FULL,
            (result as Result.Failure).error.code,
        )
    }
}
