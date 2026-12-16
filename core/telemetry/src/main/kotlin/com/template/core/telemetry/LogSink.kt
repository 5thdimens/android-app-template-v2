package com.template.core.telemetry

import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Severity of a [LogEntry]; mirrors the foundation Logger levels one-to-one. */
enum class LogLevel { VERBOSE, DEBUG, INFO, WARN, ERROR }

/**
 * One scrubbed log line. [message] has passed [PiiScrubber]; [throwableType]
 * is the only trace of an attached throwable (its class name) — messages and
 * stack traces can embed private paths/SQL and are never stored.
 */
data class LogEntry(
    val epochMillis: Long,
    val level: LogLevel,
    val tag: String,
    val message: String,
    val throwableType: String? = null,
)

/** Destination for scrubbed [LogEntry]s. Implementations must never throw. */
interface LogSink {
    fun emit(entry: LogEntry)
}

/**
 * Bounded in-process ring buffer (newest last). This is the diagnostics
 * surface a developer/QA drawer reads; it also keeps the most recent lines
 * available when a rotating-file write is still queued behind the executor.
 */
class InMemoryLogSink(
    private val capacity: Int = DEFAULT_CAPACITY,
) : LogSink {

    init {
        // capacity < 0 would make the eviction loop removeFirst() on an
        // empty deque; 0 is legal (retains nothing).
        require(capacity >= 0) { "capacity must be >= 0" }
    }

    private val lock = Any()
    private val entries = ArrayDeque<LogEntry>()

    override fun emit(entry: LogEntry) {
        synchronized(lock) {
            entries.addLast(entry)
            while (entries.size > capacity) entries.removeFirst()
        }
    }

    /** Oldest-to-newest snapshot copy. */
    fun snapshot(): List<LogEntry> = synchronized(lock) { entries.toList() }

    fun clear() = synchronized(lock) { entries.clear() }

    companion object {
        const val DEFAULT_CAPACITY = 300
    }
}

/** Bounded FIFO of navigation/lifecycle breadcrumbs attached to crash context. */
class BreadcrumbBuffer(
    private val capacity: Int = DEFAULT_CAPACITY,
) {

    init {
        require(capacity >= 0) { "capacity must be >= 0" }
    }

    private val lock = Any()
    private val events = ArrayDeque<Pair<Long, String>>()

    fun add(epochMillis: Long, event: String) {
        val scrubbed = PiiScrubber.scrub(event)
        synchronized(lock) {
            events.addLast(epochMillis to scrubbed)
            while (events.size > capacity) events.removeFirst()
        }
    }

    fun snapshot(): List<Pair<Long, String>> = synchronized(lock) { events.toList() }

    fun clear() = synchronized(lock) { events.clear() }

    companion object {
        const val DEFAULT_CAPACITY = 100
    }
}

/**
 * Append-only log file with size-based rotation, written on a single
 * daemon executor so logging never blocks the caller thread (the Logger
 * port is synchronous; the queue absorbs the IO). Files are
 * `telemetry.log`, `telemetry.1.log`, … under [directory] (callers pass a
 * private `filesDir/logs` dir) capped at [maxFiles] and [maxBytesPerFile].
 * Rotation happens on the writer thread: when the active file would exceed
 * the cap, generations shift down and the oldest is dropped.
 */
class RotatingFileSink(
    private val directory: File,
    private val maxBytesPerFile: Long = DEFAULT_MAX_BYTES_PER_FILE,
    private val maxFiles: Int = DEFAULT_MAX_FILES,
) : LogSink {

    init {
        require(maxFiles >= 1) { "maxFiles must be >= 1" }
        require(maxBytesPerFile > 0L) { "maxBytesPerFile must be > 0" }
    }

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "telemetry-file-sink").apply { isDaemon = true }
    }
    private val currentBytes = AtomicLong(-1L)

    // Set when the executor rejects (post-shutdown): emit() then drops silently.
    @Volatile
    private var closed = false

    override fun emit(entry: LogEntry) {
        if (closed) return
        try {
            executor.execute { write(entry) }
        } catch (t: Exception) {
            // RejectedExecutionException after shutdown — logging must never throw.
        }
    }

    /** Blocks until every queued entry has been written (tests, crash flush). */
    fun flush(timeoutMillis: Long = 5_000L): Boolean {
        if (closed) return true
        val latch = CountDownLatch(1)
        return try {
            executor.execute { latch.countDown() }
            latch.await(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (t: RuntimeException) {
            true
        } catch (t: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    /** All retained generations oldest-first (for log export/diagnostics). */
    fun readAll(): List<File> {
        flush()
        val files = (maxFiles - 1 downTo 0).map { generationFile(it) }
        return files.filter { it.isFile }
    }

    fun shutdown() {
        closed = true
        executor.shutdown()
    }

    private fun generationFile(generation: Int): File =
        if (generation == 0) File(directory, "telemetry.log")
        else File(directory, "telemetry.$generation.log")

    private fun write(entry: LogEntry) {
        try {
            if (!directory.exists()) directory.mkdirs()
            val line = format(entry)
            val bytes = line.toByteArray(Charsets.UTF_8).size.toLong()
            if (currentBytes.get() < 0L) {
                currentBytes.set(generationFile(0).takeIf { it.isFile }?.length() ?: 0L)
            }
            if (currentBytes.get() > 0L && currentBytes.get() + bytes > maxBytesPerFile) {
                rotate()
            }
            generationFile(0).appendText(line, Charsets.UTF_8)
            currentBytes.addAndGet(bytes)
        } catch (t: Exception) {
            // Disk-full/IO failures (IOException is NOT a RuntimeException)
            // must not escape — logging must never crash the caller.
        }
    }

    private fun rotate() {
        if (maxFiles <= 1) {
            generationFile(0).delete()
            currentBytes.set(0L)
            return
        }
        for (generation in maxFiles - 1 downTo 1) {
            val from = generationFile(generation - 1)
            val to = generationFile(generation)
            if (from.isFile) {
                if (to.exists()) to.delete()
                from.renameTo(to)
            }
        }
        currentBytes.set(0L)
    }

    private fun format(entry: LogEntry): String {
        val suffix = entry.throwableType?.let { " ($it)" } ?: ""
        return "${entry.epochMillis} ${entry.level.name}/${entry.tag} ${entry.message}$suffix\n"
    }

    companion object {
        const val DEFAULT_MAX_BYTES_PER_FILE = 256L * 1024L
        const val DEFAULT_MAX_FILES = 3
    }
}
