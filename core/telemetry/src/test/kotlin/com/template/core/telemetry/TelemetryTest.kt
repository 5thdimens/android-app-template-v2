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
    fun throwingSink_doesNotBreakOtherSinksOrCaller() {
        val sink = RecordingSink()
        val bad = object : LogSink {
            override fun emit(entry: LogEntry) = throw RuntimeException("boom")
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
