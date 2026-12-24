package com.template.core.files

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.template.core.foundation.result.Result
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppFileStoreEdgeCaseTest {

    private lateinit var context: Context
    private lateinit var store: AppFileStore

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        store = AppFileStore(context)
    }

    @After
    fun teardown() {
        for (dir in listOf("media", "tmp", "survey")) {
            File(context.filesDir, dir).deleteRecursively()
        }
    }

    @Test
    fun promoteTempBlob_rejectsDirectoryInsideTmpWithoutMovingIt() = runBlocking {
        val tmp = File(context.filesDir, "tmp").apply { mkdirs() }
        val media = File(context.filesDir, "media").apply { mkdirs() }
        val dir = File(tmp, "subdir_blob").apply { mkdirs() }
        File(dir, "inner.bin").writeBytes(ByteArray(64) { 1 })

        val result = store.promoteTempBlob(dir.absolutePath, "application/octet-stream", 1_000_000L)

        assertTrue("directory ref must be rejected, was $result", result is Result.Failure)
        assertTrue("directory must stay in tmp", dir.isDirectory)
        assertEquals("no stray promoted entries in media", 0, media.listFiles()?.size ?: 0)
        assertEquals("only the directory itself remains in tmp", 1, tmp.listFiles()?.size)
    }

    @Test
    fun promoteTempFile_rejectsDirectoryInsideTmpWithoutMovingIt() = runBlocking {
        val tmp = File(context.filesDir, "tmp").apply { mkdirs() }
        val media = File(context.filesDir, "media").apply { mkdirs() }
        val dir = File(tmp, "subdir_img").apply { mkdirs() }
        File(dir, "inner.jpg").writeBytes(ByteArray(64) { 2 })

        val result = store.promoteTempFile(dir.absolutePath, "image/jpeg")

        assertTrue("directory ref must be rejected, was $result", result is Result.Failure)
        assertTrue("directory must stay in tmp", dir.isDirectory)
        assertEquals(0, media.listFiles()?.size ?: 0)
    }

    @Test
    fun jpegCompleteness_walksManySegmentsAcrossPagesAndCursorResets() = runBlocking {
        val base = JpegFixtures.progressive
        assertEquals(0xFF.toByte(), base[base.size - 2])
        assertEquals(0xD9.toByte(), base[base.size - 1])

        // Insert thousands of tiny COM segments PLUS large cross-page COM segments
        // between the final scan and EOI (valid JPEG marker placement).
        val out = ByteArrayOutputStream()
        out.write(base, 0, base.size - 2)
        repeat(2_000) {
            out.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x04, 0x41, 0x42))
        }
        repeat(5) { segmentIndex ->
            val payloadLen = 16_380 // segment length 16_382 -> crosses 64 KiB page boundaries
            val segmentLength = payloadLen + 2
            out.write(0xFF)
            out.write(0xFE)
            out.write((segmentLength ushr 8) and 0xFF)
            out.write(segmentLength and 0xFF)
            out.write(ByteArray(payloadLen) { (segmentIndex + it).toByte() })
        }
        out.write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        val crafted = out.toByteArray()

        val result = store.saveImageStream(ByteArrayInputStream(crafted), "image/jpeg")

        assertTrue("JPEG with cross-page multi-segment headers must import, was $result", result is Result.Success)
        val stored = (result as Result.Success).value
        assertEquals(64, stored.widthPx)
        assertEquals(48, stored.heightPx)
        assertEquals(crafted.size.toLong(), stored.sizeBytes)
    }

    @Test
    fun jpegCompleteness_rejectsTruncatedScanWithMultiSegmentPrefix() = runBlocking {
        val base = JpegFixtures.restartMarker
        val truncated = base.copyOf(base.size - 10) // cut EOI off a valid multi-marker JPEG

        val result = store.saveImageStream(ByteArrayInputStream(truncated), "image/jpeg")

        assertTrue(result is Result.Failure)
    }

    @Test
    fun cleanupTempFiles_removesBrokenSymlink() = runBlocking {
        val tmp = File(context.filesDir, "tmp").apply { mkdirs() }
        val broken = File(tmp, "dangling.tmp")
        Files.createSymbolicLink(broken.toPath(), File(tmp, "does_not_exist.tmp").toPath())
        assertTrue(Files.isSymbolicLink(broken.toPath()))

        val result = store.cleanupTempFiles(Instant.now().plusSeconds(60))

        assertTrue("cleanupTempFiles must succeed for broken symlink, was $result", result is Result.Success)
        assertTrue("broken symlink must be unlinked", !Files.isSymbolicLink(broken.toPath()))
    }
}
