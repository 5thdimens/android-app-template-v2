package com.template.data.media

import android.content.Context
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.template.core.files.AppFileStore
import com.template.core.foundation.result.Result
import com.template.core.persistence.media.MediaDatabase
import com.template.domain.media.model.StoredFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
// NATIVE graphics: suite drives the real Bitmap codec pipeline
// (LEGACY shadows fake decode/compress — pass 28 port).
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class MediaRepositoryImplTest {

    private lateinit var context: Context
    private lateinit var db: MediaDatabase
    private lateinit var fileStore: AppFileStore
    private lateinit var repository: MediaRepositoryImpl

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MediaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        fileStore = AppFileStore(context)
        repository = MediaRepositoryImpl(db.mediaDao(), fileStore)
    }

    @After
    fun teardown() {
        db.close()
    }

    private fun pngBytes(): ByteArray {
        val bitmap = Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    @Test
    fun registerCaptured_inserts_row_pointing_at_private_file() = runTest {
        val stored = (fileStore.saveImageStream(ByteArrayInputStream(pngBytes()), "image/png") as Result.Success).value

        val item = (repository.registerCaptured(stored) as Result.Success).value

        assertTrue(File(item.ref).exists())
        val library = (repository.observeLibrary().first() as Result.Success).value
        assertEquals(listOf(item.id), library.map { it.id })
    }

    @Test
    fun importPicked_copies_stream_into_private_storage() = runTest {
        val item = (repository.importPicked({ ByteArrayInputStream(pngBytes()) }, "image/png") as Result.Success).value

        assertTrue(item.ref.startsWith(File(context.filesDir, "media").absolutePath))
        assertEquals(item.sizeBytes, File(item.ref).length())
    }

    @Test
    fun delete_removes_row_and_private_file() = runTest {
        val item = (repository.importPicked({ ByteArrayInputStream(pngBytes()) }, "image/png") as Result.Success).value
        val ref = item.ref

        val result = repository.delete(item.id)

        assertTrue(result is Result.Success)
        assertFalse(File(ref).exists())
        val library = (repository.observeLibrary().first() as Result.Success).value
        assertTrue(library.isEmpty())
    }

    @Test
    fun pruneLibrary_keeps_newest_and_enforces_count_cap() = runTest {
        val first = (repository.importPicked({ ByteArrayInputStream(pngBytes()) }, "image/png") as Result.Success).value
        val second = (repository.importPicked({ ByteArrayInputStream(pngBytes()) }, "image/png") as Result.Success).value
        val third = (repository.importPicked({ ByteArrayInputStream(pngBytes()) }, "image/png") as Result.Success).value

        repository.pruneLibrary(maxBytes = Long.MAX_VALUE, maxCount = 2)

        val library = (repository.observeLibrary().first() as Result.Success).value
        assertEquals(2, library.size)
        assertFalse("oldest pruned", File(first.ref).exists())
        assertTrue(File(second.ref).exists())
        assertTrue(File(third.ref).exists())
    }

    @Test
    fun observeLibrary_sweeps_orphan_files_without_rows() = runTest {
        // File exists in private storage but no DB row references it
        // (simulates a delete that failed between row and file removal).
        // Backdated past the sweep grace period: freshly promoted files
        // (row insert still in flight) must never be swept.
        val orphan = (fileStore.saveImageStream(ByteArrayInputStream(pngBytes()), "image/png") as Result.Success).value
        assertTrue(File(orphan.ref).exists())
        File(orphan.ref).setLastModified(System.currentTimeMillis() - 120_000)

        repository.observeLibrary().first()

        assertFalse("orphan swept on first observe", File(orphan.ref).exists())
    }

    @Test
    fun getById_unknown_id_is_business_failure() = runTest {
        val result = repository.getById("missing")
        assertTrue(result is Result.Failure)
        assertEquals("ERR_MEDIA_NOT_FOUND", (result as Result.Failure).error.code)
    }

    @Test
    fun observeLibrary_sweep_never_deletes_promoted_blob() = runTest {
        // Regression: promoteTempBlob writes blob_* into the media dir and
        // the orphan sweep could delete it (no media row ever references a
        // blob). Promoted blobs must be exempt from the media orphan
        // listing, so even a backdated blob survives the sweep.
        val temp = (fileStore.saveStreamToTemp(
            ByteArrayInputStream("blob bytes".toByteArray()),
            maxBytes = 1024,
        ) as Result.Success).value
        val blob = (fileStore.promoteTempBlob(temp.ref, "application/pdf") as Result.Success).value
        val blobFile = File(blob.ref)
        assertTrue(blobFile.exists())
        blobFile.setLastModified(System.currentTimeMillis() - 120_000)

        repository.observeLibrary().first()

        assertTrue("promoted blob must survive the media orphan sweep", blobFile.exists())
        fileStore.delete(blob.ref)
    }
}
