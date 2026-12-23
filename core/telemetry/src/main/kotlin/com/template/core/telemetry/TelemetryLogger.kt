package com.template.core.telemetry

import android.util.Log
import com.template.core.foundation.log.Logger
import com.template.core.foundation.time.Clock

/**
 * [Logger] pipeline (blueprint §3.4B): every line is PII-scrubbed, paired
 * with a breadcrumb for warn/error, then fanned out to [sinks].
 *
 * Release posture matches the previous Logcat-only logger, now enforced
 * centrally for *every* sink: verbose/debug/info are debuggable-only, and
 * throwables contribute their class name only (messages/stacks embed
 * private paths/SQL). [LogSink.emit] failures are contained per sink — a
 * broken sink can never crash a logging call site.
 */
class TelemetryLogger(
    private val sinks: List<LogSink>,
    val breadcrumbs: BreadcrumbBuffer = BreadcrumbBuffer(),
    private val clock: Clock = Clock.SYSTEM,
    private val debuggable: Boolean = false,
) : Logger {

    override fun verbose(tag: String, message: String, throwable: Throwable?) {
        if (debuggable) dispatch(LogLevel.VERBOSE, tag, message, throwable)
    }

    override fun debug(tag: String, message: String, throwable: Throwable?) {
        if (debuggable) dispatch(LogLevel.DEBUG, tag, message, throwable)
    }

    override fun info(tag: String, message: String, throwable: Throwable?) {
        if (debuggable) dispatch(LogLevel.INFO, tag, message, throwable)
    }

    override fun warn(tag: String, message: String, throwable: Throwable?) {
        dispatch(LogLevel.WARN, tag, message, throwable)
    }

    override fun error(tag: String, message: String, throwable: Throwable?) {
        dispatch(LogLevel.ERROR, tag, message, throwable)
    }

    override fun breadcrumb(event: String) {
        breadcrumbs.add(clock.now().toEpochMilli(), event)
    }

    private fun dispatch(level: LogLevel, tag: String, message: String, throwable: Throwable?) {
        // Tags reach Logcat and persisted LogEntry fields just like messages;
        // scrub them at the same single dispatch boundary (and reuse the safe
        // value for the automatic breadcrumb).
        val scrubbedTag = PiiScrubber.scrub(tag)
        val entry = LogEntry(
            epochMillis = clock.now().toEpochMilli(),
            level = level,
            tag = scrubbedTag,
            message = PiiScrubber.scrub(message),
            throwableType = PiiScrubber.throwableType(throwable),
        )
        if (level == LogLevel.WARN || level == LogLevel.ERROR) {
            breadcrumbs.add(entry.epochMillis, "$scrubbedTag: ${entry.message}")
        }
        for (sink in sinks) {
            try {
                sink.emit(entry)
            } catch (t: Throwable) {
                // Contained (Exception AND Error alike — a sink throwing an
                // AssertionError must not crash the logging call site either,
                // per the "never crash a call site" contract above): one bad
                // sink never breaks logging or other sinks. Sinks are
                // synchronous/non-suspending, so no cancellation is swallowed.
            }
        }
    }
}

/**
 * Logcat sink. In release builds logcat receives the (already scrubbed)
 * message + throwable *type* only; debuggable builds keep parity by also
 * avoiding raw throwables — scrubbed messages are the safe channel here.
 */
class ConsoleSink(
    private val debuggable: Boolean = false,
) : LogSink {

    override fun emit(entry: LogEntry) {
        val suffix = entry.throwableType?.let { " ($it)" } ?: ""
        val text = entry.message + suffix
        when (entry.level) {
            LogLevel.VERBOSE -> if (debuggable) Log.v(entry.tag, text)
            LogLevel.DEBUG -> if (debuggable) Log.d(entry.tag, text)
            LogLevel.INFO -> if (debuggable) Log.i(entry.tag, text)
            LogLevel.WARN -> Log.w(entry.tag, text)
            LogLevel.ERROR -> Log.e(entry.tag, text)
        }
    }
}
