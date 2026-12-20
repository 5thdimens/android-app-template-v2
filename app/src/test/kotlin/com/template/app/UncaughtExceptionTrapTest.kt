package com.template.app

import com.template.core.foundation.log.Logger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Behavioral contract of the crash trap (pass-34 hardening): telemetry
 * failures must never block delegation to the previous handler (or the
 * no-previous termination path), and the flush must be attempted.
 */
class UncaughtExceptionTrapTest {

    private class RecordingLogger(
        private val throwOnError: Boolean = false,
        private val throwOnBreadcrumb: Boolean = false,
    ) : Logger {
        val errors = AtomicInteger(0)
        val breadcrumbs = AtomicInteger(0)

        override fun verbose(tag: String, message: String, throwable: Throwable?) = Unit
        override fun debug(tag: String, message: String, throwable: Throwable?) = Unit
        override fun info(tag: String, message: String, throwable: Throwable?) = Unit
        override fun warn(tag: String, message: String, throwable: Throwable?) = Unit

        override fun error(tag: String, message: String, throwable: Throwable?) {
            errors.incrementAndGet()
            if (throwOnError) throw IllegalStateException("sink exploded")
        }

        override fun breadcrumb(event: String) {
            breadcrumbs.incrementAndGet()
            if (throwOnBreadcrumb) throw IllegalStateException("breadcrumb exploded")
        }
    }

    private class RecordingPrevious : Thread.UncaughtExceptionHandler {
        val calls = AtomicInteger(0)
        val thread = AtomicReference<Thread?>()
        val throwable = AtomicReference<Throwable?>()

        override fun uncaughtException(t: Thread, e: Throwable) {
            calls.incrementAndGet()
            thread.set(t)
            throwable.set(e)
        }
    }

    @Test
    fun delegatesAndFlushes_onHappyPath() {
        val logger = RecordingLogger()
        val previous = RecordingPrevious()
        val flushed = AtomicBoolean(false)
        val trap = createUncaughtExceptionTrap(
            logger = logger,
            flush = { flushed.set(true) },
            previous = previous,
            onNoPrevious = { error("must not terminate when previous exists") },
        )

        val crash = RuntimeException("boom")
        trap.uncaughtException(Thread("main"), crash)

        assertEquals(1, logger.errors.get())
        assertEquals(1, logger.breadcrumbs.get())
        assertTrue(flushed.get())
        assertEquals(1, previous.calls.get())
        assertSame(crash, previous.throwable.get())
    }

    @Test
    fun throwingLogger_stillDelegatesAndFlushes() {
        val logger = RecordingLogger(throwOnError = true)
        val previous = RecordingPrevious()
        val flushed = AtomicBoolean(false)
        val trap = createUncaughtExceptionTrap(
            logger = logger,
            flush = { flushed.set(true) },
            previous = previous,
            onNoPrevious = { error("must not terminate when previous exists") },
        )

        trap.uncaughtException(Thread("io-worker"), RuntimeException("boom"))

        assertTrue("flush must still be attempted", flushed.get())
        // The breadcrumb is independently contained: a throwing error-log
        // must not skip it (crash context).
        assertEquals(1, logger.breadcrumbs.get())
        assertEquals(1, previous.calls.get())
    }

    @Test
    fun throwingBreadcrumbAndFlush_stillDelegates() {
        val logger = RecordingLogger(throwOnBreadcrumb = true)
        val previous = RecordingPrevious()
        val trap = createUncaughtExceptionTrap(
            logger = logger,
            flush = { throw IllegalStateException("flush exploded") },
            previous = previous,
            onNoPrevious = { error("must not terminate when previous exists") },
        )

        trap.uncaughtException(Thread("main"), RuntimeException("boom"))

        assertEquals(1, previous.calls.get())
    }

    @Test
    fun noPrevious_throwingLoggerStillTerminates() {
        var terminations = 0
        val trap = createUncaughtExceptionTrap(
            logger = RecordingLogger(throwOnError = true),
            flush = { throw IllegalStateException("flush exploded") },
            previous = null,
            onNoPrevious = { terminations++ },
        )

        trap.uncaughtException(Thread("main"), RuntimeException("boom"))

        assertEquals(1, terminations)
    }
}
