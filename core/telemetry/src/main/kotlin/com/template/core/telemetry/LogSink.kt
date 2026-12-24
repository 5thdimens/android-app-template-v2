package com.template.core.telemetry

import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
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
    private val maxChars: Int = DEFAULT_MAX_CHARS,
) : LogSink {

    init {
        // capacity < 0 would make the eviction loop removeFirst() on an
        // empty deque; 0 is legal (retains nothing).
        require(capacity >= 0) { "capacity must be >= 0" }
        require(maxChars >= 0) { "maxChars must be >= 0" }
    }

    private val lock = Any()
    private val entries = ArrayDeque<LogEntry>()

    // Retained-size accounting (chars ≈ UTF-16 units): entry-count caps
    // alone let 300 huge entries pin unbounded heap, so eviction also
    // enforces a total-size budget (scrub caps each message, but direct
    // emit() callers bypass the logger).
    private var totalChars = 0L

    override fun emit(entry: LogEntry) {
        synchronized(lock) {
            entries.addLast(entry)
            totalChars += entry.retainedChars()
            while (entries.isNotEmpty() &&
                (entries.size > capacity || totalChars > maxChars)
            ) {
                totalChars -= entries.removeFirst().retainedChars()
            }
        }
    }

    /** Oldest-to-newest snapshot copy. */
    fun snapshot(): List<LogEntry> = synchronized(lock) { entries.toList() }

    fun clear() = synchronized(lock) {
        entries.clear()
        totalChars = 0L
    }

    private fun LogEntry.retainedChars(): Long =
        tag.length.toLong() + message.length.toLong() + (throwableType?.length ?: 0).toLong() + 32L

    companion object {
        const val DEFAULT_CAPACITY = 300
        const val DEFAULT_MAX_CHARS = 256 * 1024
    }
}

/** Bounded FIFO of navigation/lifecycle breadcrumbs attached to crash context. */
class BreadcrumbBuffer(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val maxChars: Int = DEFAULT_MAX_CHARS,
) {

    init {
        require(capacity >= 0) { "capacity must be >= 0" }
        require(maxChars >= 0) { "maxChars must be >= 0" }
    }

    private val lock = Any()
    private val events = ArrayDeque<Pair<Long, String>>()

    // Same total-size budget rationale as InMemoryLogSink.
    private var totalChars = 0L

    fun add(epochMillis: Long, event: String) {
        val scrubbed = PiiScrubber.scrub(event)
        synchronized(lock) {
            events.addLast(epochMillis to scrubbed)
            totalChars += scrubbed.length.toLong() + TIMESTAMP_CHARS
            while (events.isNotEmpty() &&
                (events.size > capacity || totalChars > maxChars)
            ) {
                totalChars -= events.removeFirst().second.length.toLong() + TIMESTAMP_CHARS
            }
        }
    }

    fun snapshot(): List<Pair<Long, String>> = synchronized(lock) { events.toList() }

    fun clear() = synchronized(lock) {
        events.clear()
        totalChars = 0L
    }

    companion object {
        const val DEFAULT_CAPACITY = 100
        const val DEFAULT_MAX_CHARS = 64 * 1024
        private const val TIMESTAMP_CHARS = 20L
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
 *
 * The internal primary constructor accepts the writer [ExecutorService]
 * so JVM tests can inject a rejecting executor; production code uses the
 * public constructor, which creates the daemon writer thread.
 */
class RotatingFileSink internal constructor(
    private val directory: File,
    private val maxBytesPerFile: Long,
    private val maxFiles: Int,
    private val executor: ExecutorService,
) : LogSink {

    constructor(
        directory: File,
        maxBytesPerFile: Long = DEFAULT_MAX_BYTES_PER_FILE,
        maxFiles: Int = DEFAULT_MAX_FILES,
    ) : this(directory, maxBytesPerFile, maxFiles, newWriterExecutor())

    init {
        require(maxFiles >= 1) { "maxFiles must be >= 1" }
        require(maxBytesPerFile > 0L) { "maxBytesPerFile must be > 0" }
    }

    private val currentBytes = AtomicLong(-1L)

    // Set by shutdown(): emit() then drops silently and flush() drains via
    // executor termination instead of queueing a marker.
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

    /**
     * Blocks until every entry queued before this call has been written
     * (tests, crash flush); returns true iff the queue drained within
     * [timeoutMillis].
     *
     * After [shutdown] no marker can be queued, but an orderly shutdown
     * still drains accepted work on the writer thread — flush then waits
     * on [ExecutorService.awaitTermination] instead of reporting blind
     * success. A rejected submission (shutdown racing the call) and
     * interruption both map to false: flush never reports success it
     * cannot confirm.
     */
    fun flush(timeoutMillis: Long = 5_000L): Boolean {
        if (closed) {
            return try {
                executor.awaitTermination(timeoutMillis, TimeUnit.MILLISECONDS)
            } catch (t: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
        }
        val latch = CountDownLatch(1)
        return try {
            executor.execute { latch.countDown() }
            latch.await(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (t: RejectedExecutionException) {
            // shutdown() raced the submit: the marker was never accepted,
            // so the flush cannot be confirmed — never map rejection to true.
            false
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
        // Shut the executor down first: once `closed` is visible, flush()
        // takes the termination path, which is only sound on an
        // already-shutdown executor (awaitTermination on a running one
        // would block until the timeout and report false).
        executor.shutdown()
        closed = true
    }

    private fun generationFile(generation: Int): File =
        if (generation == 0) File(directory, "telemetry.log")
        else File(directory, "telemetry.$generation.log")

    private fun write(entry: LogEntry) {
        try {
            if (!directory.exists()) directory.mkdirs()
            val line = formatBounded(entry)
            val bytes = line.toByteArray(Charsets.UTF_8).size.toLong()
            if (currentBytes.get() < 0L) {
                currentBytes.set(generationFile(0).takeIf { it.isFile }?.length() ?: 0L)
            }
            if (currentBytes.get() > 0L && currentBytes.get() + bytes > maxBytesPerFile) {
                if (!rotate()) {
                    // Rotation could not make room (e.g. the active file
                    // cannot be deleted or truncated). Drop this entry rather
                    // than append past the configured cap forever.
                    return
                }
            }
            generationFile(0).appendText(line, Charsets.UTF_8)
            currentBytes.addAndGet(bytes)
        } catch (t: Exception) {
            // Disk-full/IO failures (IOException is NOT a RuntimeException)
            // must not escape — logging must never crash the caller. Resync
            // the counter to the on-disk length so a partial append cannot
            // silently reset the rotation accounting.
            runCatching {
                currentBytes.set(generationFile(0).takeIf { it.isFile }?.length() ?: 0L)
            }
        }
    }

    /**
     * Ensures the active file is empty/absent before the next entry is
     * written. Returns false only when the active file could neither be
     * removed nor truncated, in which case [write] drops the entry to keep
     * the size cap enforced.
     */
    private fun rotate(): Boolean {
        val active = generationFile(0)
        if (maxFiles > 1) {
            for (generation in maxFiles - 1 downTo 1) {
                val from = generationFile(generation - 1)
                val to = generationFile(generation)
                if (from.isFile) {
                    // If the destination cannot be replaced (e.g. a filesystem
                    // error or an unexpected directory), drop the source instead
                    // of leaving it in place while resetting the byte counter —
                    // that would let the active log grow without bound.
                    if (to.exists() && !to.delete()) {
                        from.delete()
                        continue
                    }
                    if (!from.renameTo(to)) {
                        from.delete()
                    }
                }
            }
        }
        // The active file may still exist when delete/rename failed (e.g.
        // maxFiles == 1, or a read-only directory blocking delete while the
        // file itself is still truncatable). Truncate it so the cap holds.
        if (active.exists()) {
            val truncated = try {
                java.io.FileOutputStream(active, false).use { }
                true
            } catch (t: Exception) {
                false
            }
            if (!truncated) {
                currentBytes.set(active.takeIf { it.isFile }?.length() ?: 0L)
                return false
            }
        }
        currentBytes.set(0L)
        return true
    }

    /**
     * Formats one bounded log line. A single huge message (e.g. a dump from
     * a caller) must not create a file larger than [maxBytesPerFile], so
     * the line is truncated by UTF-8 code points to fit the cap.
     */
    private fun formatBounded(entry: LogEntry): String {
        val suffix = entry.throwableType?.let { " ($it)" } ?: ""
        val full = "${entry.epochMillis} ${entry.level.name}/${entry.tag} ${entry.message}$suffix\n"
        val budget = maxBytesPerFile.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (budget <= 0) return ""
        // UTF-8 bytes >= UTF-16 units per string, so when the char count
        // alone exceeds the budget the byte copy is skipped entirely —
        // an oversized direct-emit entry never materializes as a second
        // full-size byte array on the writer thread.
        if (full.length <= budget &&
            full.toByteArray(Charsets.UTF_8).size.toLong() <= maxBytesPerFile
        ) {
            return full
        }
        // Reserve one byte for the newline: a truncated line without it
        // would merge the next entry onto the same physical line.
        return truncateUtf8(full, budget - 1) + "\n"
    }

    private fun truncateUtf8(text: String, maxBytes: Int): String {
        if (maxBytes <= 0) return ""
        val out = StringBuilder()
        var used = 0
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            val chars = Character.charCount(codePoint)
            val bytes = String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8).size
            if (used + bytes > maxBytes) break
            out.appendCodePoint(codePoint)
            used += bytes
            index += chars
        }
        return out.toString()
    }

    companion object {
        const val DEFAULT_MAX_BYTES_PER_FILE = 256L * 1024L
        const val DEFAULT_MAX_FILES = 3

        private fun newWriterExecutor(): ExecutorService =
            // Bounded queue: a logging storm must drop entries (emit()
            // already swallows the rejection) instead of growing the
            // queue without bound towards OOM. The in-memory sink is
            // capped; the file queue must be too.
            java.util.concurrent.ThreadPoolExecutor(
                1,
                1,
                0L,
                TimeUnit.MILLISECONDS,
                java.util.concurrent.ArrayBlockingQueue(WRITER_QUEUE_CAPACITY),
                { runnable ->
                    Thread(runnable, "telemetry-file-sink").apply { isDaemon = true }
                },
                java.util.concurrent.ThreadPoolExecutor.AbortPolicy(),
            )

        // Entries are retained whole, but every entry that comes through
        // TelemetryLogger is scrub-capped (PiiScrubber.MAX_SCRUB_INPUT_CHARS
        // per message), which bounds worst-case queued retention; the
        // 8192-entry queue absorbs logging storms (overflow drops — emit
        // swallows the rejection — instead of growing without bound).
        private const val WRITER_QUEUE_CAPACITY = 8192
    }
}
