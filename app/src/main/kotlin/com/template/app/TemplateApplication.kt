package com.template.app

import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.StrictMode
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import com.template.app.di.appModule
import com.template.core.foundation.time.Clock
import com.template.core.telemetry.ConsoleSink
import com.template.core.telemetry.InMemoryLogSink
import com.template.core.telemetry.RotatingFileSink
import com.template.core.telemetry.TelemetryLogger
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import okio.Path.Companion.toOkioPath
import java.io.File

/**
 * Composition-root Application (blueprint §3.4B).
 *
 * Telemetry (`:core:telemetry`) is built BEFORE the uncaught-exception trap
 * and Koin: console (debuggable) + bounded in-memory + rotating-file sinks
 * in private `filesDir/logs`, every line PII-scrubbed, throwables recorded
 * as class names only (release included). The trap routes through the same
 * logger so crashes land in the file sink before the process dies.
 */
class TemplateApplication : Application() {

    /** App-wide telemetry logger (also bound in Koin once DI starts). */
    lateinit var telemetryLogger: TelemetryLogger
        private set

    @OptIn(coil3.annotation.DelicateCoilApi::class)
    override fun onCreate() {
        super.onCreate()

        val debuggable =
            (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

        if (debuggable) {
            // Debug-only main-thread regression net: disk/network on the
            // main thread (the ANR class of bug) fails loudly in
            // development instead of shipping unnoticed. Release untouched.
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectNetwork()
                    .penaltyLog()
                    .build(),
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectLeakedClosableObjects()
                    .penaltyLog()
                    .build(),
            )
        }

        // One explicit Coil loader for the whole process: sized caches
        // (thumbnail-heavy media grid) instead of the implicit singleton
        // being built on the first-image composition path. Installed
        // before any UI so no frame pays the construction.
        SingletonImageLoader.setUnsafe(
            ImageLoader.Builder(this)
                .memoryCache {
                    MemoryCache.Builder()
                        .maxSizePercent(this@TemplateApplication, 0.25)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(File(cacheDir, "coil").toOkioPath())
                        .maxSizePercent(0.02)
                        .build()
                }
                .build(),
        )

        val memorySink = InMemoryLogSink()
        val fileSink = RotatingFileSink(directory = File(filesDir, "logs"))
        telemetryLogger = TelemetryLogger(
            sinks = listOf(ConsoleSink(debuggable = debuggable), memorySink, fileSink),
            clock = Clock.SYSTEM,
            debuggable = debuggable,
        )

        // Install the trap before DI setup so a wiring failure is logged too.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(
            createUncaughtExceptionTrap(
                logger = telemetryLogger,
                flush = { fileSink.flush() },
                previous = previous,
            ),
        )

        // Composition root: bind every :domain port to its implementation.
        startKoin {
            androidContext(this@TemplateApplication)
            modules(appModule(applicationContext, telemetryLogger, memorySink, fileSink))
        }
    }

    private companion object {
        const val TAG = "TemplateApp"
    }
}

/**
 * Crash trap: log through telemetry, flush the file sink, then delegate
 * to [previous] (or terminate when there is none — a process lingering
 * on a dead thread is worse than an explicit exit). Telemetry is
 * best-effort: a throwing sink/flush must never block delegation, hence
 * the contained catches. Extracted (with injectable [onNoPrevious]) so
 * the delegation contract is JVM-testable without dying in the test
 * process.
 */
internal fun createUncaughtExceptionTrap(
    logger: com.template.core.foundation.log.Logger,
    flush: () -> Unit,
    previous: Thread.UncaughtExceptionHandler?,
    onNoPrevious: () -> Unit = {
        android.os.Process.killProcess(android.os.Process.myPid())
        System.exit(10)
    },
): Thread.UncaughtExceptionHandler = Thread.UncaughtExceptionHandler { thread, throwable ->
    // Separate guards: a throwing error-log must not skip the breadcrumb
    // (crash context) — each telemetry sink call is independently contained.
    try {
        logger.error(
            "TemplateApp",
            "Uncaught exception on ${thread.name}",
            throwable,
        )
    } catch (_: Throwable) {
        // Swallowed (including Error): the crash path continues below.
        // There is no suspending cancellation to preserve on this path.
    }
    try {
        logger.breadcrumb("uncaught exception on ${thread.name}")
    } catch (_: Throwable) {
        // Swallowed: flush + delegation below still run.
    }
    try {
        flush()
    } catch (_: Throwable) {
        // flush() already maps its own failures to false; belt and
        // braces so delegation below always runs, even for an Error.
    }
    if (previous != null) {
        previous.uncaughtException(thread, throwable)
    } else {
        onNoPrevious()
    }
}
