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
import java.security.MessageDigest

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
        for (dir in listOf("media", "tmp", "survey")) {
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

    private fun jpegBytes(width: Int = 64, height: Int = 48): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        // Non-uniform pixels so the scan data is not trivially compressible.
        for (x in 0 until width) {
            for (y in 0 until height) {
                bitmap.setPixel(x, y, android.graphics.Color.rgb(x * 4, y * 5, (x + y) * 3))
            }
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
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
    fun saveImageStream_accepts_valid_jpeg_bytes() = runTest {
        // Positive control for the EOI completeness check: an encoder-clean
        // JPEG (ends FF D9) must still import.
        val result = store.saveImageStream(ByteArrayInputStream(jpegBytes()), "image/jpeg")

        val stored = (result as Result.Success).value
        assertEquals("image/jpeg", stored.mimeType)
        assertEquals(64, stored.widthPx)
        assertEquals(48, stored.heightPx)
        assertTrue(File(stored.ref).exists())
    }

    @Test
    fun saveImageStream_rejects_truncated_jpeg_bytes() = runTest {
        // A JPEG cut mid-scan still yields a partial bitmap from
        // BitmapFactory.decodeFile on some paths — validation must reject
        // it (missing EOI) instead of registering a half-written image.
        val full = jpegBytes()
        val truncated = full.copyOf(full.size * 9 / 10)
        val mediaBefore = File(context.filesDir, "media").listFiles()?.size ?: 0

        val result = store.saveImageStream(ByteArrayInputStream(truncated), "image/jpeg")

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

    // -- Generic blob APIs (remote download/upload support) -----------------

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    @Test
    fun saveStreamToTemp_storesGenericBytesWithShaInTmp() = runTest {
        val payload = "hello blob".toByteArray()

        val result = store.saveStreamToTemp(ByteArrayInputStream(payload), maxBytes = 1024)

        val blob = (result as Result.Success).value
        assertEquals("application/octet-stream", blob.mimeType)
        assertEquals(payload.size.toLong(), blob.sizeBytes)
        assertEquals(sha256Hex(payload), blob.sha256)
        val file = File(blob.ref)
        assertTrue(file.exists())
        assertTrue(file.absolutePath.startsWith(File(context.filesDir, "tmp").absolutePath))
        assertTrue(payload.contentEquals(file.readBytes()))
    }

    @Test
    fun saveStreamToTemp_abortsOverCapWithoutLeavingTempFile() = runTest {
        val tmpDir = File(context.filesDir, "tmp").apply { mkdirs() }
        val before = tmpDir.listFiles()?.size ?: 0

        val result = store.saveStreamToTemp(
            ByteArrayInputStream(ByteArray(64)),
            maxBytes = 8,
        )

        assertTrue(result is Result.Failure)
        assertEquals("ERR_FILE_TOO_LARGE", (result as Result.Failure).error.code)
        assertEquals(before, tmpDir.listFiles()?.size ?: 0)
    }

    @Test
    fun saveStreamToTemp_rejectsEmptyStreamWithoutLeavingFile() = runTest {
        val tmpDir = File(context.filesDir, "tmp").apply { mkdirs() }
        val before = tmpDir.listFiles()?.size ?: 0

        val result = store.saveStreamToTemp(ByteArrayInputStream(ByteArray(0)), maxBytes = 8)

        assertTrue(result is Result.Failure)
        assertEquals(before, tmpDir.listFiles()?.size ?: 0)
    }

    @Test
    fun openReadStream_readsTempBlobAndRefusesOutsideRefs() = runTest {
        val payload = "readable".toByteArray()
        val blob = (store.saveStreamToTemp(ByteArrayInputStream(payload), 1024) as Result.Success).value

        val opened = store.openReadStream(blob.ref)
        val stream = (opened as Result.Success).value
        val readBack = stream.use { it.readBytes() }
        assertTrue(payload.contentEquals(readBack))

        // A stray private file outside media/tmp/survey is never readable.
        val stray = File(context.filesDir, "keep.txt").apply { writeText("x") }
        val refused = store.openReadStream(stray.absolutePath)
        assertTrue(refused is Result.Failure)
        stray.delete()

        // Nor is a missing file inside the store areas.
        val missing = File(File(context.filesDir, "media"), "nope.bin").absolutePath
        assertTrue(store.openReadStream(missing) is Result.Failure)
    }

    @Test
    fun openReadStream_refusesSymlinkEscapingStore() = runTest {
        val outside = File(context.cacheDir, "escape-target.txt").apply { writeText("x") }
        val tmpDir = File(context.filesDir, "tmp").apply { mkdirs() }
        val link = File(tmpDir, "escape-link.bin")
        android.system.Os.symlink(outside.absolutePath, link.absolutePath)

        val result = store.openReadStream(link.absolutePath)

        assertTrue(result is Result.Failure)
        assertTrue("symlink target outside store must survive", outside.exists())
        link.delete()
        outside.delete()
    }

    @Test
    fun promoteTempBlob_movesIntoMediaWithNormalizedMimeAndSameSha() = runTest {
        val payload = "portable document bytes".toByteArray()
        val temp = (store.saveStreamToTemp(ByteArrayInputStream(payload), 1024) as Result.Success).value

        val result = store.promoteTempBlob(temp.ref, "Application/PDF")

        val blob = (result as Result.Success).value
        assertEquals("application/pdf", blob.mimeType)
        assertEquals(sha256Hex(payload), blob.sha256)
        val promoted = File(blob.ref)
        assertTrue(promoted.exists())
        assertTrue(promoted.absolutePath.startsWith(File(context.filesDir, "media").absolutePath))
        assertTrue(promoted.name.endsWith(".pdf"))
        assertTrue(payload.contentEquals(promoted.readBytes()))
        assertFalse("temp ref must be consumed by promotion", File(temp.ref).exists())
    }

    @Test
    fun promoteTempBlob_rejectsOutsideTempBadMimeAndKeepsTempOnFailure() = runTest {
        val stray = File(context.filesDir, "keep.txt").apply { writeText("x") }
        assertTrue(store.promoteTempBlob(stray.absolutePath, "text/plain") is Result.Failure)
        assertTrue(stray.exists())
        stray.delete()

        val temp = (store.saveStreamToTemp(ByteArrayInputStream("abc".toByteArray()), 16)
            as Result.Success).value
        val badMime = store.promoteTempBlob(temp.ref, "not-a-mime")
        assertTrue(badMime is Result.Failure)
        assertTrue("temp must survive a failed promotion for caller cleanup", File(temp.ref).exists())
    }
}
