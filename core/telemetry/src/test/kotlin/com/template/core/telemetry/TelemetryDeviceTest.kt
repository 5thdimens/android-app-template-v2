package com.template.core.telemetry

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * On-device coverage for the telemetry pipeline (previously JVM-only):
 * rotating-file sink against the real filesystem, PII scrubbing in the
 * persisted bytes, rotation bounds, concurrent emitters, shutdown/flush
 * contract, and the release posture (debug/info dropped, throwable type
 * only). No Activity is needed — the sinks are plain threads + files.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class TelemetryDeviceTest {

    private lateinit var context: Context
    private lateinit var dir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.cacheDir, "telemetry-device-test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun entry(level: LogLevel, tag: String, message: String) =
        LogEntry(epochMillis = 1_700_000_000_000L, level = level, tag = tag, message = message)

    @Test
    fun rotatingFileSink_writesLinesToPrivateDir() {
        val sink = RotatingFileSink(dir)
        try {
            sink.emit(entry(LogLevel.ERROR, "Tag", "first line"))
            sink.emit(entry(LogLevel.WARN, "Tag", "second line"))
            assertTrue(sink.flush(10_000))

            val files = sink.readAll()
            assertEquals(1, files.size)
            val content = files.single().readText()
            assertTrue(content.contains("first line"))
            assertTrue(content.contains("second line"))
            assertTrue(content.contains("ERROR/Tag"))
        } finally {
            sink.shutdown()
        }
    }

    @Test
    fun rotatingFileSink_rotationStaysWithinFileAndCountCaps() {
        val sink = RotatingFileSink(
            directory = dir,
            maxBytesPerFile = 512L,
            maxFiles = 3,
        )
        try {
            // ~90 bytes/line x 60 = ~5.4 KB through a 512 B / 3-file sink.
            repeat(60) { i ->
                sink.emit(entry(LogLevel.INFO, "Rot", "line-$i-" + "x".repeat(64)))
            }
            assertTrue(sink.flush(10_000))

            val files = sink.readAll()
            assertTrue("expected rotation to keep >1 generation, was ${files.size}", files.size > 1)
            assertTrue(
                "generations must stay within maxFiles=3, was ${files.size}",
                files.size <= 3,
            )
            for (file in files) {
                // One line may exceed the cap by itself only if a single
                // entry is larger than the cap; here every line is ~90 B,
                // so each file must stay within roughly one line slack.
                assertTrue(
                    "${file.name} is ${file.length()}B, cap 512B",
                    file.length() <= 512L + 128L,
                )
            }
        } finally {
            sink.shutdown()
        }
    }

    @Test
    fun rotatingFileSink_concurrentEmittersLoseNothing() {
        val sink = RotatingFileSink(dir, maxBytesPerFile = 1_000_000L, maxFiles = 1)
        try {
            val threads = 4
            val perThread = 50
            val pool = Executors.newFixedThreadPool(threads)
            val latch = CountDownLatch(threads)
            repeat(threads) { t ->
                pool.execute {
                    repeat(perThread) { i ->
                        sink.emit(entry(LogLevel.WARN, "Conc", "t$t-line-$i"))
                    }
                    latch.countDown()
                }
            }
            assertTrue(latch.await(15, TimeUnit.SECONDS))
            pool.shutdown()
            assertTrue(sink.flush(10_000))

            val content = sink.readAll().joinToString("") { it.readText() }
            for (t in 0 until threads) {
                for (i in 0 until perThread) {
                    assertTrue("missing t$t-line-$i", content.contains("t$t-line-$i"))
                }
            }
        } finally {
            sink.shutdown()
        }
    }

    @Test
    fun rotatingFileSink_shutdownDropsEmitsAndFlushStillReturns() {
        val sink = RotatingFileSink(dir)
        sink.emit(entry(LogLevel.ERROR, "Tag", "before shutdown"))
        assertTrue(sink.flush(10_000))
        sink.shutdown()

        // Post-shutdown contract: neither emit nor flush may throw.
        sink.emit(entry(LogLevel.ERROR, "Tag", "after shutdown"))
        assertTrue(sink.flush(1_000))

        val content = File(dir, "telemetry.log").readText()
        assertTrue(content.contains("before shutdown"))
        assertFalse(content.contains("after shutdown"))
    }

    @Test
    fun rotatingFileSink_emitShutdownFlush_drainsQueuedWrites() {
        val sink = RotatingFileSink(dir)
        // No flush before shutdown: the writes are still queued when the
        // orderly shutdown begins. flush after shutdown must wait for the
        // drain, not report success undrained.
        repeat(500) { i ->
            sink.emit(entry(LogLevel.INFO, "Drain", "queued-$i"))
        }
        sink.shutdown()
        assertTrue(sink.flush(10_000))
        val content = File(dir, "telemetry.log").readText()
        assertTrue("last queued entry must be persisted after flush", content.contains("queued-499"))
    }

    @Test
    fun logger_pipelineScrubsPiiAndKeepsThrowableTypeOnly() {
        val memory = InMemoryLogSink()
        val fileSink = RotatingFileSink(dir)
        try {
            val logger = TelemetryLogger(
                sinks = listOf(memory, fileSink),
                debuggable = false,
            )
            val secretPath = File(context.filesDir, "media/secret-photo.jpg").absolutePath
            logger.error(
                "ErrTag",
                "failed for user@example.com token=supersecret " +
                    "Bearer abc.def.ghi path=$secretPath",
                IllegalStateException("boom at $secretPath with SQL SELECT"),
            )
            assertTrue(fileSink.flush(10_000))

            val entries = memory.snapshot()
            assertEquals(1, entries.size)
            val entry = entries.single()
            assertEquals("java.lang.IllegalStateException", entry.throwableType)
            assertFalse(entry.message.contains("user@example.com"))
            assertFalse(entry.message.contains("supersecret"))
            assertFalse(entry.message.contains("abc.def.ghi"))
            assertFalse(entry.message.contains(secretPath))
            assertFalse(entry.message.contains("boom"))

            // The persisted bytes must be exactly as scrubbed.
            val persisted = File(dir, "telemetry.log").readText()
            assertFalse(persisted.contains("user@example.com"))
            assertFalse(persisted.contains("supersecret"))
            assertFalse(persisted.contains(secretPath))
            assertTrue(persisted.contains("IllegalStateException"))
        } finally {
            fileSink.shutdown()
        }
    }

    @Test
    fun logger_releasePosture_dropsInfoKeepsWarnAndBreadcrumbs() {
        val memory = InMemoryLogSink()
        val logger = TelemetryLogger(sinks = listOf(memory), debuggable = false)

        logger.info("Tag", "info must be dropped in release posture")
        logger.verbose("Tag", "verbose must be dropped")
        logger.warn("Tag", "warn survives")
        logger.breadcrumb("user opened screen")

        val entries = memory.snapshot()
        assertEquals(1, entries.size)
        assertEquals(LogLevel.WARN, entries.single().level)

        val crumbs = logger.breadcrumbs.snapshot()
        // warn auto-breadcrumbs + the explicit one.
        assertTrue(crumbs.any { it.second.contains("warn survives") })
        assertTrue(crumbs.any { it.second == "user opened screen" })
        assertNotNull(crumbs.first())
    }

    @Test
    fun logger_brokenSinkIsContained() {
        val memory = InMemoryLogSink()
        val broken = object : LogSink {
            override fun emit(entry: LogEntry): Unit = throw RuntimeException("sink down")
        }
        val logger = TelemetryLogger(sinks = listOf(broken, memory), debuggable = true)

        // Must not throw; the healthy sink still receives the entry.
        logger.error("Tag", "still delivered")
        assertEquals(1, memory.snapshot().size)
    }
}
