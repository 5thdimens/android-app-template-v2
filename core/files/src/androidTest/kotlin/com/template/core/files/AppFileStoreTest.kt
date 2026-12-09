package com.template.core.files

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.template.core.foundation.result.Result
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

@RunWith(AndroidJUnit4::class)
class AppFileStoreTest {

    private lateinit var context: Context
    private lateinit var store: AppFileStore

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        store = AppFileStore(context)
    }

    @After
    fun teardown() {
        // Isolation: clear media/tmp created by each test so suites cannot
        // pollute one another through the shared (real) filesDir.
        for (dir in listOf("media", "tmp")) {
            File(context.filesDir, dir).listFiles()?.forEach { it.delete() }
        }
    }

    private fun pngBytes(width: Int = 4, height: Int = 3): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    @Test
    fun saveImageStream_stores_inside_private_filesDir_media() = runTest {
        val result = store.saveImageStream(ByteArrayInputStream(pngBytes()), "image/png")

        val stored = (result as Result.Success).value
        val file = File(stored.ref)
        assertTrue(file.exists())
        assertTrue(stored.ref.startsWith(File(context.filesDir, "media").absolutePath))
        assertEquals("image/png", stored.mimeType)
        assertEquals(4, stored.widthPx)
        assertEquals(3, stored.heightPx)
        assertEquals(pngBytes().size.toLong(), stored.sizeBytes)
    }

    @Test
    fun saveImageStream_rejects_non_image_bytes_without_leaving_file() = runTest {
        val mediaBefore = File(context.filesDir, "media").listFiles()?.size ?: 0

        val result = store.saveImageStream(ByteArrayInputStream(byteArrayOf(1, 2, 3)), "image/png")

        assertTrue(result is Result.Failure)
        assertEquals(
            mediaBefore,
            File(context.filesDir, "media").listFiles()?.size ?: 0,
        )
    }

    @Test
    fun saveImageStream_rejects_non_image_mime() = runTest {
        val result = store.saveImageStream(ByteArrayInputStream(pngBytes()), "video/mp4")
        assertTrue(result is Result.Failure)
    }

    @Test
    fun saveImageStream_aborts_when_over_size_cap() = runTest {
        val result = store.saveImageStream(
            ByteArrayInputStream(pngBytes()),
            "image/png",
            maxBytes = 10,
        )
        assertTrue(result is Result.Failure)
        assertEquals(
            "ERR_FILE_TOO_LARGE",
            (result as Result.Failure).error.code,
        )
    }

    @Test
    fun promoteTempFile_moves_capture_into_media_dir() = runTest {
        val tempRef = (store.createTempFile() as Result.Success).value
        File(tempRef).writeBytes(pngBytes(2, 2))

        val promoted = (store.promoteTempFile(tempRef) as Result.Success).value

        assertTrue(File(promoted.ref).exists())
        assertFalse(File(tempRef).exists())
        assertTrue(promoted.ref.contains("/media/"))
    }

    @Test
    fun delete_refuses_paths_outside_private_storage() = runTest {
        val outside = File(context.cacheDir, "outside.txt").apply { writeText("x") }

        val result = store.delete(outside.absolutePath)

        assertTrue(result is Result.Success)
        assertTrue("file outside private root must survive delete(ref)", outside.exists())
        outside.delete()
    }

    @Test
    fun promoteTempFile_refuses_refs_outside_temp_dir() = runTest {
        // A permanent media file must never be "promoted" (moved) by ref:
        // only refs inside filesDir/tmp are promotable.
        val stored = (store.saveImageStream(ByteArrayInputStream(pngBytes()), "image/png") as Result.Success).value
        assertTrue(stored.ref.contains("/media/"))

        val result = store.promoteTempFile(stored.ref)

        assertTrue(result is Result.Failure)
        assertTrue("media file must survive refused promote", File(stored.ref).exists())
        store.delete(stored.ref)
    }

    @Test
    fun saveImageStream_rejects_truncated_image_bytes() = runTest {
        // Valid PNG header, truncated body: bounds-only validation would
        // accept this; the sampled-decode check must reject it and leave
        // no library file behind.
        val truncated = pngBytes().copyOf(40)
        val mediaBefore = File(context.filesDir, "media").listFiles()?.size ?: 0

        val result = store.saveImageStream(ByteArrayInputStream(truncated), "image/png")

        assertTrue(result is Result.Failure)
        assertEquals(
            mediaBefore,
            File(context.filesDir, "media").listFiles()?.size ?: 0,
        )
    }

    @Test
    fun promoteTempFile_rejects_empty_temp_file() = runTest {
        val tempRef = (store.createTempFile() as Result.Success).value
        // File left empty (capture never wrote): must not promote.

        val result = store.promoteTempFile(tempRef)

        assertTrue(result is Result.Failure)
        assertEquals("ERR_FILE_NOT_AN_IMAGE", (result as Result.Failure).error.code)
    }

    @Test
    fun promoteTempFile_rejects_temp_over_size_cap() = runTest {
        val tempRef = (store.createTempFile() as Result.Success).value
        File(tempRef).writeBytes(ByteArray(26 * 1024 * 1024))

        val result = store.promoteTempFile(tempRef)

        assertTrue(result is Result.Failure)
        assertEquals("ERR_FILE_TOO_LARGE", (result as Result.Failure).error.code)
    }

    @Test
    fun delete_refuses_symlink_escaping_media_dir() = runTest {
        val outside = File(context.cacheDir, "escape-target.txt").apply { writeText("x") }
        val mediaDir = File(context.filesDir, "media").apply { mkdirs() }
        val link = File(mediaDir, "escape-link.jpg")
        android.system.Os.symlink(outside.absolutePath, link.absolutePath)

        val result = store.delete(link.absolutePath)

        assertTrue(result is Result.Success)
        assertTrue("symlink target outside media must survive", outside.exists())
        link.delete()
        outside.delete()
    }

    @Test
    fun delete_refuses_files_outside_media_and_tmp_areas() = runTest {
        // filesDir/other.txt shares the private root but is neither media
        // nor tmp: delete(ref) must leave it alone.
        val stray = File(context.filesDir, "keep.txt").apply { writeText("x") }

        val result = store.delete(stray.absolutePath)

        assertTrue(result is Result.Success)
        assertTrue("non-media private file must survive delete(ref)", stray.exists())
        stray.delete()
    }
}
