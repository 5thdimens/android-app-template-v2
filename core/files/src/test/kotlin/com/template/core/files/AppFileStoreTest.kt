package com.template.core.files

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import com.template.core.foundation.result.Result
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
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
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.time.Instant

// Robolectric spike copy (pass 28): identical suite, host JVM runner.
// NATIVE graphics: this suite exercises the real Bitmap codec
// (compress/decode/truncation rejection) — LEGACY shadows fake both.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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

    // A stream violating the InputStream contract by returning 0 forever
    // must fail typed (and leave no partial temp), not spin an IO worker
    // until cancellation.
    // runBlocking (real time), not runTest: the store copies on the real IO
    // dispatcher, and runTest's auto-advanced virtual clock would fire the
    // timeout before the IO thread can run. The store never hops to Main,
    // so runBlocking cannot deadlock here.
    @Test
    fun saveImageStream_zero_read_stream_fails_without_leaving_file() = runBlocking {
        val result = withTimeoutOrNull(10_000) {
            store.saveImageStream(ZeroThenDelegateInputStream(Int.MAX_VALUE, null), "image/png")
        }

        assertTrue("zero-read spin must terminate as a typed Failure, not hang", result is Result.Failure)
        assertEquals(0, File(context.filesDir, "tmp").listFiles()?.size ?: 0)
        assertEquals(0, File(context.filesDir, "media").listFiles()?.size ?: 0)
    }

    @Test
    fun saveStreamToTemp_zero_read_stream_fails_without_leaving_file() = runBlocking {
        val result = withTimeoutOrNull(10_000) {
            store.saveStreamToTemp(ZeroThenDelegateInputStream(Int.MAX_VALUE, null), maxBytes = 1024)
        }

        assertTrue("zero-read spin must terminate as a typed Failure, not hang", result is Result.Failure)
        assertEquals(0, File(context.filesDir, "tmp").listFiles()?.size ?: 0)
    }

    // Transient zero-length reads (a handful) stay tolerated: the guard
    // bounds only a pathological consecutive-zero run.
    @Test
    fun saveImageStream_transient_zero_reads_still_succeed() = runTest {
        val stream = ZeroThenDelegateInputStream(100, ByteArrayInputStream(pngBytes()))
        val result = store.saveImageStream(stream, "image/png")
        assertTrue(result is Result.Success)
    }

    private class ZeroThenDelegateInputStream(
        zeroReads: Int,
        private val delegate: InputStream?,
    ) : InputStream() {
        private var zerosLeft = zeroReads

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (zerosLeft > 0) {
                zerosLeft--
                return 0
            }
            return delegate?.read(b, off, len) ?: -1
        }

        override fun read(): Int = ByteArray(1).let { buf ->
            when (val n = read(buf, 0, 1)) {
                -1 -> -1
                else -> buf[0].toInt() and 0xFF
            }
        }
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
    fun saveImageStream_accepts_jpeg_with_nonzero_trailer() = runTest {
        // Regression: the old tail check required the file to END with
        // FF D9 (zero padding aside), rejecting valid JPEGs whose bytes
        // continue past the EOI marker with a non-zero trailer.
        val bytes = jpegBytes() + byteArrayOf(0x41, 0x42, 0x43, 0x00, 0xFF.toByte(), 0x11)

        val result = store.saveImageStream(ByteArrayInputStream(bytes), "image/jpeg")

        assertTrue("JPEG with a post-EOI trailer must import: $result", result is Result.Success)
    }

    @Test
    fun saveImageStream_accepts_jpeg_with_large_zero_trailer() = runTest {
        // Regression: a zero trailer larger than the old 8 KiB tail window
        // pushed the EOI out of the scanned window → false rejection.
        val bytes = jpegBytes() + ByteArray(16 * 1024) // 16 KiB of zeros

        val result = store.saveImageStream(ByteArrayInputStream(bytes), "image/jpeg")

        assertTrue("JPEG with a >8 KiB zero trailer must import: $result", result is Result.Success)
    }

    /**
     * Builds a JPEG whose APP1 (EXIF) segment embeds a complete thumbnail
     * JPEG (with its own SOI/EOI), inserted right after the main image's
     * SOI. The thumbnail EOI sits BEFORE the main SOS — a backward/tail
     * scan for FF D9 would mistake it for the main EOI.
     */
    private fun jpegWithEmbeddedThumbnail(mainJpeg: ByteArray, thumbnailJpeg: ByteArray): ByteArray {
        // TIFF header (little-endian): "II", magic 42, IFD0 at offset 8.
        val tiffHeader = byteArrayOf(0x49, 0x49, 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00)
        // IFD0: entry count, two 12-byte entries (tag, type=LONG, count=1,
        // value), then the next-IFD offset (0). LE fields throughout.
        val thumbnailOffset = 8 + 2 + 2 * 12 + 4 // TIFF header + count + entries + next-IFD
        fun entry(tag: Int, value: Int): ByteArray = byteArrayOf(
            (tag and 0xFF).toByte(), ((tag shr 8) and 0xFF).toByte(),
            0x04, 0x00, // type = LONG
            0x01, 0x00, 0x00, 0x00, // count = 1
            (value and 0xFF).toByte(), ((value shr 8) and 0xFF).toByte(),
            ((value shr 16) and 0xFF).toByte(), ((value shr 24) and 0xFF).toByte(),
        )
        val ifd0 = byteArrayOf(0x02, 0x00) + // entry count = 2
            entry(0x0201, thumbnailOffset) + // JpegInterchangeFormat
            entry(0x0202, thumbnailJpeg.size) + // JpegInterchangeFormatLength
            byteArrayOf(0x00, 0x00, 0x00, 0x00) // no next IFD
        // EXIF identifier: "Exif" followed by two NUL bytes.
        val exifId = byteArrayOf(0x45, 0x78, 0x69, 0x66, 0x00, 0x00)
        val payload = exifId + tiffHeader + ifd0 + thumbnailJpeg
        val app1Length = payload.size + 2 // segment length includes its own 2 bytes
        val app1 = byteArrayOf(
            0xFF.toByte(), 0xE1.toByte(),
            ((app1Length shr 8) and 0xFF).toByte(), (app1Length and 0xFF).toByte(),
        ) + payload
        // Insert APP1 right after the main JPEG's SOI (FF D8).
        return mainJpeg.copyOfRange(0, 2) + app1 + mainJpeg.copyOfRange(2, mainJpeg.size)
    }

    @Test
    fun saveImageStream_accepts_jpeg_with_embedded_exif_thumbnail() = runTest {
        // Positive control: a complete main image whose APP1 carries a
        // thumbnail (with its own EOI) must import — the thumbnail's EOI is
        // not the main EOI and must not confuse validation either way.
        val bytes = jpegWithEmbeddedThumbnail(jpegBytes(), jpegBytes(8, 8))

        val result = store.saveImageStream(ByteArrayInputStream(bytes), "image/jpeg")

        assertTrue("valid JPEG with an EXIF thumbnail must import: $result", result is Result.Success)
    }

    @Test
    fun saveImageStream_rejects_truncated_jpeg_with_embedded_thumbnail_eoi() = runTest {
        // Regression guard: a backward/tail scan for FF D9 would find the
        // THUMBNAIL's EOI (embedded near the start, inside APP1) and
        // false-accept this truncated main image. Structural validation must
        // still reject it.
        val full = jpegWithEmbeddedThumbnail(jpegBytes(), jpegBytes(8, 8))
        val truncated = full.copyOf(full.size * 9 / 10)

        val result = store.saveImageStream(ByteArrayInputStream(truncated), "image/jpeg")

        assertTrue(
            "truncated main image must be rejected even though the embedded thumbnail EOI survives: $result",
            result is Result.Failure,
        )
    }

    // -- Real encoder fixtures (progressive multi-scan + restart markers) ---

    @Test
    fun saveImageStream_accepts_real_progressive_multiScan_jpeg() = runTest {
        // Real libjpeg progressive fixture (SOF2, 10 SOS scans with
        // interleaved DHT segments) — Bitmap.compress cannot produce these.
        // The structural walk must follow every scan to the final EOI.
        val result = store.saveImageStream(
            ByteArrayInputStream(JpegFixtures.progressive),
            "image/jpeg",
        )

        assertTrue("valid progressive multi-scan JPEG must import: $result", result is Result.Success)
    }

    @Test
    fun saveImageStream_accepts_real_restart_marker_jpeg() = runTest {
        // Real libjpeg fixture with DRI (restart interval = 1 MCU) and 11 RSTn
        // markers inside the scan — restart markers are standalone and must
        // not be mistaken for the scan-terminating marker.
        val result = store.saveImageStream(
            ByteArrayInputStream(JpegFixtures.restartMarker),
            "image/jpeg",
        )

        assertTrue("valid restart-marker JPEG must import: $result", result is Result.Success)
    }

    @Test
    fun saveImageStream_rejects_progressive_jpeg_truncated_mid_second_scan() = runTest {
        // Fixture layout (see JpegFixtures): scan2's SOS marker sits at offset
        // 312 and its entropy data spans 322..376; scans 3..10 and the EOI
        // follow. Cut at 350 — mid-second-scan. A validator that stops at the
        // first scan, or that accepts any earlier EOI, would false-accept.
        val full = JpegFixtures.progressive
        assertEquals(0xFF, full[312].toInt() and 0xFF)
        assertEquals(0xDA, full[313].toInt() and 0xFF) // scan2 SOS marker (fixture sanity)
        val truncated = full.copyOf(350)

        val result = store.saveImageStream(ByteArrayInputStream(truncated), "image/jpeg")

        assertTrue(
            "progressive JPEG truncated mid-second-scan must be rejected: $result",
            result is Result.Failure,
        )
    }

    @Test
    fun saveImageStream_rejects_restart_marker_jpeg_truncated_mid_scan() = runTest {
        // Fixture layout: single scan, SOS@615, entropy data 629..1000 with
        // RSTn markers interleaved, EOI@1000. Cut at 800 — mid-scan, after
        // several restart markers, before the EOI.
        val full = JpegFixtures.restartMarker
        assertEquals(0xFF, full[615].toInt() and 0xFF)
        assertEquals(0xDA, full[616].toInt() and 0xFF) // SOS marker (fixture sanity)
        val truncated = full.copyOf(800)

        val result = store.saveImageStream(ByteArrayInputStream(truncated), "image/jpeg")

        assertTrue(
            "restart-marker JPEG truncated mid-scan must be rejected: $result",
            result is Result.Failure,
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
        Files.createSymbolicLink(link.toPath(), outside.toPath())
        assertEquals(
            "symlink precondition",
            outside.absolutePath,
            Files.readSymbolicLink(link.toPath()).toString(),
        )

        val result = store.delete(link.absolutePath)

        assertTrue(result is Result.Success)
        assertTrue("symlink target outside media must survive", outside.exists())
        assertEquals(
            "outside-pointing link itself must survive refusal",
            outside.absolutePath,
            Files.readSymbolicLink(link.toPath()).toString(),
        )
        link.delete()
        outside.delete()
    }

    @Test
    fun delete_refusesOutsideRootSymlinkEntryPointingInsideMedia() = runTest {
        val mediaDir = File(context.filesDir, "media").apply { mkdirs() }
        val target = File(mediaDir, "inside-${System.nanoTime()}.jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3))
        }
        val outsideLink = File(context.filesDir, "stray-link-${System.nanoTime()}")
        Files.createSymbolicLink(outsideLink.toPath(), target.toPath())
        try {
            val result = store.delete(outsideLink.absolutePath)

            assertTrue(result is Result.Success)
            assertTrue(
                "a symlink entry outside media/tmp/survey must survive refused delete",
                Files.isSymbolicLink(outsideLink.toPath()),
            )
            assertTrue("the inside target must survive", target.exists())
        } finally {
            outsideLink.delete()
            target.delete()
        }
    }

    @Test
    fun delete_internalSymlinkUnlinksAliasWithoutDeletingTarget() = runTest {
        val stored = (store.saveImageStream(ByteArrayInputStream(pngBytes()), "image/png")
            as Result.Success).value
        val target = File(stored.ref)
        val alias = File(target.parentFile, "delete-alias-${target.name}")
        Files.createSymbolicLink(alias.toPath(), target.toPath())
        try {
            val result = store.delete(alias.absolutePath)

            assertTrue(result is Result.Success)
            assertFalse("the confined alias entry should be unlinked", alias.exists())
            assertTrue("deleting an alias must not delete its target", target.exists())
        } finally {
            alias.delete()
            target.delete()
        }
    }

    @Test
    fun delete_internalDirectorySymlinkUnlinksAliasWithoutDeletingTarget() = runTest {
        val mediaDir = File(context.filesDir, "media").apply { mkdirs() }
        val targetDir = File(mediaDir, "dir-${System.nanoTime()}").apply { mkdirs() }
        val kept = File(targetDir, "keep.txt").apply { writeText("keep") }
        val alias = File(mediaDir, "dir-alias-${System.nanoTime()}")
        Files.createSymbolicLink(alias.toPath(), targetDir.toPath())
        try {
            val result = store.delete(alias.absolutePath)

            assertTrue(result is Result.Success)
            assertFalse(
                "a confined directory alias entry must be unlinked",
                Files.exists(alias.toPath(), LinkOption.NOFOLLOW_LINKS),
            )
            assertTrue("the target directory must survive", targetDir.isDirectory)
            assertTrue("the target directory contents must survive", kept.exists())
        } finally {
            Files.deleteIfExists(alias.toPath())
            kept.delete()
            targetDir.delete()
        }
    }

    @Test
    fun delete_fileReplacedByDirectoryBeforeRecheck_isRefusedAndDirectorySurvives() = runTest {
        val mediaDir = File(context.filesDir, "media").apply { mkdirs() }
        val target = File(mediaDir, "swap-${System.nanoTime()}").apply {
            writeBytes(byteArrayOf(1, 2, 3))
        }
        store.beforeDeleteRecheck = {
            assertTrue(target.delete())
            assertTrue(target.mkdirs())
        }
        try {
            val result = store.delete(target.absolutePath)

            assertTrue("a ref that became a directory must fail closed", result is Result.Failure)
            assertTrue("the replacement directory must survive", target.isDirectory)
        } finally {
            store.beforeDeleteRecheck = null
            target.delete()
        }
    }

    @Test
    fun delete_parentSymlinkRetargetAfterConfirmation_doesNotDeleteOutsideFile() = runTest {
        val mediaDir = File(context.filesDir, "media").apply { mkdirs() }
        val insideDir = File(mediaDir, "inside-${System.nanoTime()}").apply { mkdirs() }
        val outsideDir = File(context.cacheDir, "outside-${System.nanoTime()}").apply { mkdirs() }
        val insideFile = File(insideDir, "target.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val outsideFile = File(outsideDir, "target.jpg").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val parentLink = File(mediaDir, "parent-link-${System.nanoTime()}")
        Files.createSymbolicLink(parentLink.toPath(), insideDir.toPath())
        val ref = File(parentLink, "target.jpg").absolutePath
        store.beforeDeleteUnlink = {
            Files.delete(parentLink.toPath())
            Files.createSymbolicLink(parentLink.toPath(), outsideDir.toPath())
        }
        try {
            val result = store.delete(ref)

            assertTrue(result is Result.Success)
            assertTrue(
                "parent-symlink retarget must not redirect delete outside roots",
                outsideFile.exists(),
            )
            assertFalse("the originally confined entry is unlinked", insideFile.exists())
        } finally {
            store.beforeDeleteUnlink = null
            Files.deleteIfExists(parentLink.toPath())
            insideFile.delete()
            insideDir.delete()
            outsideFile.delete()
            outsideDir.delete()
        }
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

    @Test
    fun existsResult_malformedRefIsFailureNotProvenAbsence() = runTest {
        val result = store.existsResult("malformed\u0000ref")

        assertTrue("canonicalization/ref resolution failure must be explicit", result is Result.Failure)
        assertEquals("ERR_FILE_IO_FAILED", (result as Result.Failure).error.code)
    }

    @Test
    fun existsResult_storageInitializationFailureIsFailureNotProvenAbsence() = runTest {
        val media = File(context.filesDir, "media")
        media.deleteRecursively()
        assertTrue("test setup must replace media dir with a file", media.createNewFile())
        val brokenStore = AppFileStore(context)
        try {
            val result = brokenStore.existsResult(File(media, "row.jpg").absolutePath)

            assertTrue("storage initialization failure must be explicit", result is Result.Failure)
            assertEquals("ERR_FILE_IO_FAILED", (result as Result.Failure).error.code)
        } finally {
            media.delete()
            media.mkdirs()
        }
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
    fun saveStreamToTemp_cancelledDuringCopy_leavesNoTempFile() = runBlocking {
        val tmpDir = File(context.filesDir, "tmp").apply { mkdirs() }
        val before = tmpDir.listFiles()?.size ?: 0
        lateinit var job: Job
        var reads = 0
        val input = object : java.io.InputStream() {
            private val delegate = ByteArrayInputStream(ByteArray(4096) { 7 })
            override fun read(): Int = delegate.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (reads++ > 0) {
                    job.cancel()
                    return -1
                }
                return delegate.read(b, off, len)
            }
        }
        job = launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
            store.saveStreamToTemp(input, maxBytes = 1024 * 1024)
        }
        job.start()
        job.join()

        assertTrue("job should have been cancelled", job.isCancelled)
        assertEquals(
            "cancelled copy must not leave a partial temp blob",
            before,
            tmpDir.listFiles()?.size ?: 0,
        )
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
        Files.createSymbolicLink(link.toPath(), outside.toPath())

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

        // Punctuation-only subtype is not a well-formed MIME type either:
        // it must be rejected BEFORE the move (temp survives), matching the
        // domain StoredBlob validator instead of failing after promotion.
        val dotMime = store.promoteTempBlob(temp.ref, "text/.")
        assertTrue(dotMime is Result.Failure)
        assertTrue("temp must survive a dot-subtype rejection", File(temp.ref).exists())
    }

    @Test
    fun listMediaRefs_neverListsPromotedBlobEvenWhenBackdated() = runTest {
        // Regression: promoted blobs (blob_*) live in the media dir, and the
        // orphan listing feeds the repository sweep — which would delete a
        // blob no media row references. Blobs must be exempt at any age.
        val temp = (store.saveStreamToTemp(ByteArrayInputStream("blob bytes".toByteArray()), 1024)
            as Result.Success).value
        val blob = (store.promoteTempBlob(temp.ref, "application/pdf") as Result.Success).value
        val file = File(blob.ref)
        assertTrue(file.exists())
        // Backdate past the orphan grace: age alone must never make a
        // promoted blob sweepable.
        file.setLastModified(System.currentTimeMillis() - 120_000)

        val listed = (store.listMediaRefs() as Result.Success).value

        assertFalse("promoted blob must be exempt from the media orphan listing", blob.ref in listed)
        assertTrue(file.exists())
        store.delete(blob.ref)
    }

    // -- Survey photo isolation + orphan grace ------------------------------

    @Test
    fun saveSurveyImageStream_isolatedFromMediaListingAndTempSweep() = runTest {
        val stored = (store.saveSurveyImageStream(ByteArrayInputStream(pngBytes()), "image/png")
            as Result.Success).value
        val file = File(stored.ref)
        assertTrue(file.exists())
        assertTrue(stored.ref.startsWith(File(context.filesDir, "survey").absolutePath))

        // Backdate past every grace/age threshold: survey photos must still
        // be invisible to the media orphan listing and the temp sweep.
        file.setLastModified(System.currentTimeMillis() - 120_000)
        val staleTemp = File(File(context.filesDir, "tmp").apply { mkdirs() }, "capture_stale.tmp")
            .apply {
                writeBytes(byteArrayOf(1))
                setLastModified(System.currentTimeMillis() - 120_000)
            }

        val listed = (store.listMediaRefs() as Result.Success).value
        assertFalse("survey photo must never be listed as a media orphan", stored.ref in listed)

        store.cleanupTempFiles(Instant.now().minusSeconds(60))
        assertTrue("survey photo must survive the temp sweep", file.exists())
        assertFalse("stale temp file must be swept", staleTemp.exists())

        // open/delete work on survey refs like any other store ref.
        val opened = store.openReadStream(stored.ref)
        assertTrue(opened is Result.Success)
        (opened as Result.Success).value.close()
        assertTrue(store.delete(stored.ref) is Result.Success)
        assertFalse(file.exists())
    }

    @Test
    fun listMediaRefs_freshFileWithinGraceIsNotListed_backdatedIsListed() = runTest {
        val stored = (store.saveImageStream(ByteArrayInputStream(pngBytes()), "image/png")
            as Result.Success).value
        val file = File(stored.ref)

        // Freshly promoted (row insert still in flight): the grace window
        // hides it from the orphan listing.
        val fresh = (store.listMediaRefs() as Result.Success).value
        assertFalse("fresh file must be inside the orphan grace window", stored.ref in fresh)

        // Backdated past the grace: now it looks like an orphan and is listed.
        file.setLastModified(System.currentTimeMillis() - 120_000)
        val backdated = (store.listMediaRefs() as Result.Success).value
        assertTrue("backdated file must be listed as sweepable", stored.ref in backdated)

        store.delete(stored.ref)
    }
}
