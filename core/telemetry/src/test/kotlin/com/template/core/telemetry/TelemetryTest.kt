package com.template.core.telemetry

import com.template.core.foundation.time.Clock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.Executors

class PiiScrubberTest {

    @Test
    fun masksEmail() {
        assertEquals("user *** failed", PiiScrubber.scrub("user elena@field.example failed"))
    }

    @Test
    fun masksBearerAndJwt() {
        val out = PiiScrubber.scrub("Authorization: Bearer abc.def-123 eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.sig-456")
        assertFalse(out.contains("abc.def-123"))
        assertFalse(out.contains("eyJhbGci"))
        assertTrue(out.contains("***"))
    }

    @Test
    fun masksAllAuthorizationSchemes_notOnlyBearer() {
        // Regression: Basic credentials (and Digest/Negotiate values) were
        // left behind because the old regex only consumed the scheme word.
        val basic = PiiScrubber.scrub("Authorization: Basic dXNlcjpwYXNzd29yZA==")
        assertFalse(basic.contains("dXNlcjpwYXNzd29yZA=="))
        assertTrue(basic.contains("***"))

        val proxy = PiiScrubber.scrub("Proxy-Authorization: Digest username=\"elena\", response=\"deadbeef\"")
        assertFalse(proxy.contains("deadbeef"))
        assertFalse(proxy.contains("elena"))
        assertTrue(proxy.contains("***"))

        val standalone = PiiScrubber.scrub("retry with Bearer abc.def-123 failed")
        assertFalse(standalone.contains("abc.def-123"))
        assertTrue(standalone.contains("***"))
    }

    @Test
    fun masksCompoundAndJsonCredentialShapes() {
        // Compound keys: no word boundary before `token` in access_token.
        val access = PiiScrubber.scrub("access_token=abc123secret")
        assertFalse(access.contains("abc123secret"))
        assertTrue(access.contains("***"))
        val refresh = PiiScrubber.scrub("refresh-token: xyz987secret")
        assertFalse(refresh.contains("xyz987secret"))
        // JSON shapes: quote between key and separator.
        val json = PiiScrubber.scrub("""{"password":"hunter2json"}""")
        assertFalse(json.contains("hunter2json"))
        val jsonSpaced = PiiScrubber.scrub("""{"token": "tokjson123"}""")
        assertFalse(jsonSpaced.contains("tokjson123"))
        // Session/cookie pairs.
        val session = PiiScrubber.scrub("session=sessvalue42 ok")
        assertFalse(session.contains("sessvalue42"))
        val cookie = PiiScrubber.scrub("Cookie: sessionid=cookieval9; theme=dark")
        assertFalse(cookie.contains("cookieval9"))
        // Ordinary diagnostics survive: keys merely containing a
        // credential word as a prefix are not pairs.
        assertEquals("tokenCount: 5 ok", PiiScrubber.scrub("tokenCount: 5 ok"))
    }

    @Test
    fun masksReviewBypassShapes() {
        // Pass-30 review regressions: map-toString auth header, short
        // credential keys, quoted opaque bearer, labeled geo pair.
        val mapHeader = PiiScrubber.scrub("headers={Authorization=Basic dXNlcjpodW50ZXIy}")
        assertFalse(mapHeader.contains("dXNlcjpodW50ZXIy"))
        assertTrue(mapHeader.contains("***"))
        val pass = PiiScrubber.scrub("pass=hunter2")
        assertFalse(pass.contains("hunter2"))
        val passphrase = PiiScrubber.scrub("passphrase: correct-horse-9")
        assertFalse(passphrase.contains("correct-horse-9"))
        val quotedBearer = PiiScrubber.scrub("Bearer \"opaque-token-value-123\"")
        assertFalse(quotedBearer.contains("opaque-token-value-123"))
        val geo = PiiScrubber.scrub("fix latitude=37.774908 longitude=-122.419416 ok")
        assertFalse(geo.contains("37.774908"))
        assertFalse(geo.contains("122.419416"))
        // Diagnostics that merely contain the words survive.
        assertEquals("passengers: 5 ok", PiiScrubber.scrub("passengers: 5 ok"))
    }

    @Test
    fun masksCredentialPairsAndPaths() {
        val out = PiiScrubber.scrub("password=hunter2 at /data/user/0/com.template.app/files/media/x.jpg")
        assertFalse(out.contains("hunter2"))
        assertFalse(out.contains("/data/user"))
        assertTrue(out.contains("<path>"))
    }

    @Test
    fun flattensNewlines_soMessagesCannotForgeLogLines() {
        assertEquals("first second third", PiiScrubber.scrub("first\nsecond\r\nthird"))
    }

    @Test
    fun preservesIsoDates_butMasksLongDigitRuns() {
        // 8-digit ISO date must survive; a 16-digit card-shaped run must not.
        assertEquals("saved 2026-12-09 ok", PiiScrubber.scrub("saved 2026-12-09 ok"))
        val masked = PiiScrubber.scrub("card 4111 1111 1111 1111 end")
        assertFalse(masked.contains("4111"))
        assertTrue(masked.contains("***"))
    }

    @Test
    fun leavesOrdinaryTextAlone() {
        assertEquals("capture failed after 3 attempts", PiiScrubber.scrub("capture failed after 3 attempts"))
    }

    @Test
    fun masksGeoCoordinatePairs() {
        assertEquals(
            "location *** recorded",
            PiiScrubber.scrub("location 37.7749, -122.4194 recorded"),
        )
        assertEquals(
            "fix at *** acquired",
            PiiScrubber.scrub("fix at -33.8688, 151.2093 acquired"),
        )
        // GeoJSON lon/lat order and labeled forms are pairs too.
        assertEquals("geo *** ok", PiiScrubber.scrub("geo -122.4194, 37.7749 ok"))
        assertEquals("lat=*** ok", PiiScrubber.scrub("lat=37.7749, lon=-122.4194 ok"))
    }

    @Test
    fun preservesNonGeoNumberPairs() {
        // Fewer than 4 fractional digits or a wide integer part is not a
        // coordinate pair; ordinary diagnostics must survive.
        assertEquals("ratio 1.5, 2.5 stays", PiiScrubber.scrub("ratio 1.5, 2.5 stays"))
        assertEquals(
            "value 1234.5678, 90.1234 stays",
            PiiScrubber.scrub("value 1234.5678, 90.1234 stays"),
        )
        assertEquals("pair 12, 34 stays", PiiScrubber.scrub("pair 12, 34 stays"))
    }

    @Test
    fun masksPhoneShapedNumbers() {
        assertEquals("call *** now", PiiScrubber.scrub("call 555-123-4567 now"))
        assertEquals("call *** now", PiiScrubber.scrub("call (555) 123-4567 now"))
        assertEquals("call *** now", PiiScrubber.scrub("call 555.123.4567 now"))
        assertEquals("call *** now", PiiScrubber.scrub("call 555 123 4567 now"))
        // 11-digit forms with a leading country code.
        assertEquals("call *** now", PiiScrubber.scrub("call +1 555 123 4567 now"))
        assertEquals("call *** now", PiiScrubber.scrub("call 1-555-123-4567 now"))
    }

    @Test
    fun preservesDiagnosticNumbers() {
        // Shape-based masking must not eat ordinary diagnostics.
        assertEquals("saved 2026-12-09 ok", PiiScrubber.scrub("saved 2026-12-09 ok"))
        assertEquals("at 2026-12-09 10:30:00 utc", PiiScrubber.scrub("at 2026-12-09 10:30:00 utc"))
        assertEquals("epoch 1700000000 ok", PiiScrubber.scrub("epoch 1700000000 ok"))
        assertEquals("host 192.168.1.100 ok", PiiScrubber.scrub("host 192.168.1.100 ok"))
        assertEquals("version 10.20.30 ok", PiiScrubber.scrub("version 10.20.30 ok"))
        assertEquals("code 555-12 ok", PiiScrubber.scrub("code 555-12 ok"))
    }

    @Test
    fun longDigitRunsAreMaskedWhole_notPartiallyByPhoneShapes() {
        // A 12+ digit run containing a phone-shaped substring must be
        // masked whole: LONG_DIGITS runs before PHONE.
        assertEquals("id *** end", PiiScrubber.scrub("id 999-555-123-4567 end"))
        assertEquals("card *** end", PiiScrubber.scrub("card 4111-1111-1111-1111 end"))
    }

    @Test
    fun preservesUrlAndProsePathSegments_butMasksRealPrivatePaths() {
        // Regression: the old ABS_PATH pattern ate URL path segments and
        // prose/route mentions ("/data/fields", "/var/log").
        val url = "fetch https://example.com/data/export?id=1 failed"
        assertEquals(url, PiiScrubber.scrub(url))
        assertEquals(
            "navigated to /data/fields screen",
            PiiScrubber.scrub("navigated to /data/fields screen"),
        )
        assertEquals("see /var/log for details", PiiScrubber.scrub("see /var/log for details"))
        // Real multi-segment private paths are still masked.
        assertEquals(
            "copied <path> done",
            PiiScrubber.scrub("copied /storage/emulated/0/DCIM/x.jpg done"),
        )
        assertEquals(
            "path=<path> ok",
            PiiScrubber.scrub("path=/data/user/0/com.template.app/files/x.jpg ok"),
        )
        assertEquals("found <path> ok", PiiScrubber.scrub("found /sdcard/DCIM/x.jpg ok"))
    }

    @Test
    fun hugeInput_isBoundedAtCapAndMarked() {
        // Caller-thread bound: scrub work/retention must not scale with a
        // huge dumped payload (also covers the quadratic-regex shape: one
        // long alphanumeric run with no '@').
        val payload = "a".repeat(200_000)
        val scrubbed = PiiScrubber.scrub("dump $payload user@example.com")
        assertTrue(
            "scrubbed length ${scrubbed.length} exceeds cap",
            scrubbed.length <= PiiScrubber.MAX_SCRUB_INPUT_CHARS + 16,
        )
        assertTrue("oversized scrub must be marked", scrubbed.endsWith("…[truncated]"))
        // Short strings are untouched by the cap (no marker).
        assertEquals("plain", PiiScrubber.scrub("plain"))
    }

    @Test
    fun throwableTypeIsClassNameOnly() {
        assertEquals(
            "java.lang.IllegalStateException",
            PiiScrubber.throwableType(IllegalStateException("secret /data/x")),
        )
        assertEquals(null, PiiScrubber.throwableType(null))
    }
}

class BreadcrumbBufferTest {

    @Test
    fun keepsBoundedNewestTail() {
        val buffer = BreadcrumbBuffer(capacity = 3)
        repeat(5) { buffer.add(it.toLong(), "event-$it") }
        assertEquals(listOf("event-2", "event-3", "event-4"), buffer.snapshot().map { it.second })
    }

    @Test
    fun scrubsEvents() {
        val buffer = BreadcrumbBuffer()
        buffer.add(0L, "signed in elena@field.example")
        assertFalse(buffer.snapshot().single().second.contains("elena@"))
    }

    @Test
    fun byteBudget_evictsOldestBeyondMaxChars() {
        val buffer = BreadcrumbBuffer(capacity = 100, maxChars = 100)
        repeat(3) { buffer.add(it.toLong(), "e".repeat(60)) }
        val snapshot = buffer.snapshot()
        assertEquals(1, snapshot.size)
        assertTrue(snapshot.sumOf { it.second.length } <= 100)
    }
}

private class RecordingSink : LogSink {
    val entries = mutableListOf<LogEntry>()
    override fun emit(entry: LogEntry) {
        entries.add(entry)
    }
}

class TelemetryLoggerTest {

    private val clock = Clock { Instant.ofEpochMilli(42L) }

    @Test
    fun release_logger_dropsVerboseDebugInfo_butKeepsWarnError() {
        val sink = RecordingSink()
        val logger = TelemetryLogger(listOf(sink), clock = clock, debuggable = false)
        logger.verbose("T", "v")
        logger.debug("T", "d")
        logger.info("T", "i")
        logger.warn("T", "w")
        logger.error("T", "e")
        assertEquals(listOf(LogLevel.WARN, LogLevel.ERROR), sink.entries.map { it.level })
    }

    @Test
    fun debuggable_logger_keepsAllLevels() {
        val sink = RecordingSink()
        val logger = TelemetryLogger(listOf(sink), clock = clock, debuggable = true)
        logger.verbose("T", "v")
        logger.debug("T", "d")
        logger.info("T", "i")
        assertEquals(3, sink.entries.size)
    }

    @Test
    fun entries_areScrubbed_andThrowablesAreTypeOnly() {
        val sink = RecordingSink()
        val logger = TelemetryLogger(listOf(sink), clock = clock, debuggable = true)
        logger.error("T", "failed for elena@field.example", IllegalStateException("at /data/user/0/x"))
        val entry = sink.entries.single()
        assertEquals(42L, entry.epochMillis)
        assertFalse(entry.message.contains("elena@"))
        assertEquals("java.lang.IllegalStateException", entry.throwableType)
        assertFalse(entry.message.contains("/data"))
    }

    @Test
    fun warnAndError_addBreadcrumbs_explicitBreadcrumbToo() {
        val sink = RecordingSink()
        val breadcrumbs = BreadcrumbBuffer()
        val logger = TelemetryLogger(listOf(sink), breadcrumbs, clock, debuggable = true)
        logger.breadcrumb("opened surveys")
        logger.info("T", "quiet")
        logger.warn("T", "low disk")
        assertEquals(
            listOf("opened surveys", "T: low disk"),
            breadcrumbs.snapshot().map { it.second },
        )
    }

    @Test
    fun tags_areScrubbedBeforeMemoryFileAndBreadcrumbSinks() {
        val memory = RecordingSink()
        val dir = Files.createTempDirectory("telemetry-tag-test").toFile()
        val file = RotatingFileSink(directory = dir)
        try {
            val logger = TelemetryLogger(listOf(memory, file), clock = clock)
            logger.warn("elena@field.example", "failed")

            assertFalse(memory.entries.single().tag.contains("elena@"))
            assertFalse(logger.breadcrumbs.snapshot().single().second.contains("elena@"))
            assertTrue(file.flush(10_000))
            val persisted = file.readAll().joinToString("") { it.readText() }
            assertFalse(persisted.contains("elena@"))
            assertTrue(persisted.contains("***"))
        } finally {
            file.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun throwingSink_doesNotBreakOtherSinksOrCaller() {
        val sink = RecordingSink()
        val bad = object : LogSink {
            override fun emit(entry: LogEntry) = throw RuntimeException("boom")
        }
        val logger = TelemetryLogger(listOf(bad, sink), clock = clock, debuggable = true)
        logger.error("T", "still delivered")
        assertEquals(1, sink.entries.size)
    }

    @Test
    fun errorThrowingSink_doesNotBreakOtherSinksOrCaller() {
        // The class contract is "a broken sink can never crash a logging
        // call site" — an Error (AssertionError from a buggy sink) must be
        // contained exactly like an Exception, and later sinks still run.
        val sink = RecordingSink()
        val bad = object : LogSink {
            override fun emit(entry: LogEntry): Unit = throw AssertionError("boom")
        }
        val logger = TelemetryLogger(listOf(bad, sink), clock = clock, debuggable = true)
        logger.error("T", "still delivered")
        assertEquals(1, sink.entries.size)
    }
}

class RotatingFileSinkTest {

    @Test
    fun writesEntries_andRotatesAtSizeCap() {
        val dir = Files.createTempDirectory("telemetry-test").toFile()
        try {
            val sink = RotatingFileSink(directory = dir, maxBytesPerFile = 200L, maxFiles = 2)
            repeat(20) { sink.emit(LogEntry(1L, LogLevel.ERROR, "T", "entry-$it-padding-padding")) }
            assertTrue(sink.flush())
            val files = sink.readAll()
            assertTrue("expected at least one log file, got ${dir.list()}", files.isNotEmpty())
            assertEquals(2, files.size)
            // Active file never exceeds cap by much more than one line.
            assertTrue(files.last().length() <= 200L + 80L)
            val all = files.joinToString("") { it.readText() }
            assertTrue(all.contains("entry-19"))
            sink.shutdown()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun inMemorySink_isBoundedOldestFirst() {
        val sink = InMemoryLogSink(capacity = 2)
        repeat(4) { sink.emit(LogEntry(it.toLong(), LogLevel.INFO, "T", "m$it")) }
        assertEquals(listOf("m2", "m3"), sink.snapshot().map { it.message })
    }

    @Test
    fun invalidCapacities_areRejected() {
        assertThrows(IllegalArgumentException::class.java) { InMemoryLogSink(capacity = -1) }
        assertThrows(IllegalArgumentException::class.java) { BreadcrumbBuffer(capacity = -1) }
        assertThrows(IllegalArgumentException::class.java) {
            RotatingFileSink(File("unused"), maxFiles = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RotatingFileSink(File("unused"), maxBytesPerFile = 0L)
        }
    }

    @Test
    fun inMemorySink_byteBudget_evictsOldestBeyondMaxChars() {
        val sink = InMemoryLogSink(capacity = 300, maxChars = 100)
        repeat(3) { sink.emit(LogEntry(it.toLong(), LogLevel.INFO, "T", "m".repeat(60))) }
        val snapshot = sink.snapshot()
        assertEquals(1, snapshot.size)
        assertEquals(2L, snapshot.single().epochMillis)
    }

    @Test
    fun zeroCapacityMemorySink_retainsNothingWithoutCrashing() {
        val sink = InMemoryLogSink(capacity = 0)
        sink.emit(LogEntry(1L, LogLevel.INFO, "T", "gone"))
        assertTrue(sink.snapshot().isEmpty())
    }

    @Test
    fun fileSink_whenDirectoryIsAFile_neverThrows_andFlushes() {
        val base = Files.createTempDirectory("telemetry-test3").toFile()
        val notADirectory = File(base, "plain-file").apply { writeText("x") }
        try {
            val sink = RotatingFileSink(notADirectory)
            // appendText under a regular file throws IOException (not a
            // RuntimeException) — the sink must still honour never-throw.
            sink.emit(LogEntry(1L, LogLevel.ERROR, "T", "boom"))
            assertTrue(sink.flush())
            sink.shutdown()
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun rotationFailure_doesNotLetActiveFileGrowUnbounded() {
        val base = Files.createTempDirectory("telemetry-rotate-fail").toFile()
        val dir = File(base, "logs")
        // A non-empty directory at the destination path makes delete/rename
        // fail during rotation; the sink must still stay bounded and quiet.
        val blocked = File(dir, "telemetry.1.log").apply { mkdirs() }
        File(blocked, "keep").writeText("x")
        try {
            val sink = RotatingFileSink(directory = dir, maxBytesPerFile = 120L, maxFiles = 2)
            repeat(30) { sink.emit(LogEntry(1L, LogLevel.ERROR, "T", "entry-$it-padding-padding")) }
            assertTrue(sink.flush())
            val active = File(dir, "telemetry.log")
            assertTrue("active log missing", active.isFile)
            assertTrue(
                "active log exceeded cap after failed rotation: ${active.length()}",
                active.length() <= 200L,
            )
            sink.shutdown()
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun maxFilesOne_blockedDelete_truncatesInsteadOfGrowingUnbounded() {
        val base = Files.createTempDirectory("telemetry-rotate-one").toFile()
        val dir = File(base, "logs").apply { mkdirs() }
        val active = File(dir, "telemetry.log").apply {
            writeText("seed ".repeat(30))
        }
        // Make the directory non-writable so delete() fails while the
        // existing active file can still be opened/truncated.
        val changed = dir.setWritable(false)
        try {
            val sink = RotatingFileSink(directory = dir, maxBytesPerFile = 120L, maxFiles = 1)
            repeat(20) { sink.emit(LogEntry(1L, LogLevel.ERROR, "T", "entry-$it-padding-padding")) }
            assertTrue(sink.flush())
            assertTrue(
                "active log exceeded cap with maxFiles=1: ${active.length()} (chmod=$changed)",
                active.length() <= 120L,
            )
            sink.shutdown()
        } finally {
            dir.setWritable(true)
            base.deleteRecursively()
        }
    }

    @Test
    fun oversizedSingleEntry_isTruncatedToFileCap() {
        val dir = Files.createTempDirectory("telemetry-oversize").toFile()
        try {
            val sink = RotatingFileSink(directory = dir, maxBytesPerFile = 120L, maxFiles = 1)
            sink.emit(LogEntry(1L, LogLevel.ERROR, "T", "x".repeat(5_000)))
            assertTrue(sink.flush())
            val active = File(dir, "telemetry.log")
            assertTrue(active.isFile)
            assertTrue("single oversized entry bypassed cap: ${active.length()}", active.length() <= 120L)
            sink.shutdown()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun flushAfterShutdown_drainsOrderlyShutdownQueue() {
        val dir = Files.createTempDirectory("telemetry-test").toFile()
        try {
            val sink = RotatingFileSink(dir)
            // No flush before shutdown: the writes are still queued when
            // the orderly shutdown begins, and flush must wait for them
            // instead of returning true undrained.
            repeat(2_000) { sink.emit(LogEntry(it.toLong(), LogLevel.INFO, "T", "entry-$it")) }
            sink.shutdown()
            assertTrue("flush must confirm the drained queue", sink.flush())
            val content = File(dir, "telemetry.log").readText()
            assertTrue("last queued entry must be persisted after flush", content.contains("entry-1999"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun flush_whenExecutorRejects_returnsFalse() {
        val dir = Files.createTempDirectory("telemetry-test").toFile()
        try {
            // Injected executor already shut down: the flush marker is
            // rejected while `closed` is still false (the shutdown race).
            val rejecting = Executors.newSingleThreadExecutor().apply { shutdown() }
            val sink = RotatingFileSink(
                directory = dir,
                maxBytesPerFile = RotatingFileSink.DEFAULT_MAX_BYTES_PER_FILE,
                maxFiles = RotatingFileSink.DEFAULT_MAX_FILES,
                executor = rejecting,
            )
            assertFalse("rejected flush must not report success", sink.flush())
            sink.shutdown()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun fileSink_createsDirectoryLazily() {
        val base = Files.createTempDirectory("telemetry-test2").toFile()
        val dir = File(base, "logs/nested")
        try {
            val sink = RotatingFileSink(dir)
            sink.emit(LogEntry(1L, LogLevel.WARN, "T", "hello"))
            assertTrue(sink.flush())
            assertTrue(File(dir, "telemetry.log").isFile)
            sink.shutdown()
        } finally {
            base.deleteRecursively()
        }
    }
}
