package com.template.app

import android.app.Application
import android.content.pm.ApplicationInfo
import android.util.Log
import com.template.app.di.appModule
import com.template.core.foundation.log.Logger
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

/**
 * Composition-root Application (blueprint §3.4B global trap, minimal form).
 * Real sink pipeline (file/remote, PII scrubber) arrives with `:core:telemetry`.
 */
class TemplateApplication : Application() {

    override fun onCreate() {
        super.onCreate()

        // Verbose/debug/info logging is debuggable-builds only; warn/error
        // always go to Logcat (messages are PII-free by convention).
        val debuggable =
            (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        LogcatLogger.verboseEnabled = debuggable

        // Install the trap before DI setup so a wiring failure is logged too.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            // Logcat sink only for now. In release builds log the exception
            // TYPE only: throwable messages/stack traces can embed private
            // file paths or SQL. Debuggable builds keep the full trace.
            if (debuggable) {
                Log.e(TAG, "Uncaught exception on ${thread.name}", throwable)
            } else {
                Log.e(
                    TAG,
                    "Uncaught exception on ${thread.name}: ${throwable.javaClass.name}",
                )
            }
            if (previous != null) {
                previous.uncaughtException(thread, throwable)
            } else {
                // Without a previous handler the process would linger on a
                // dead thread; terminate explicitly like the platform does.
                android.os.Process.killProcess(android.os.Process.myPid())
                System.exit(10)
            }
        }

        // Composition root: bind every :domain port to its implementation.
        startKoin {
            androidContext(this@TemplateApplication)
            modules(appModule(applicationContext))
        }
    }

    private companion object {
        const val TAG = "TemplateApp"
    }
}

/**
 * Logcat-backed [Logger] used until `:core:telemetry` lands.
 * [verboseEnabled] (set from `FLAG_DEBUGGABLE` in [TemplateApplication])
 * gates verbose/debug/info so release builds stay quiet at those levels,
 * and gates warn/error *throwables*: release logs carry the exception type
 * only, never a stack trace or message (paths/SQL can leak through both).
 */
object LogcatLogger : Logger {

    // Defaults to false (quiet) until Application.onCreate sets it from
    // FLAG_DEBUGGABLE before startKoin resolves the Logger singleton.
    @Volatile
    var verboseEnabled: Boolean = false

    override fun verbose(tag: String, message: String, throwable: Throwable?) {
        if (verboseEnabled) Log.v(tag, message, throwable)
    }

    override fun debug(tag: String, message: String, throwable: Throwable?) {
        if (verboseEnabled) Log.d(tag, message, throwable)
    }

    override fun info(tag: String, message: String, throwable: Throwable?) {
        if (verboseEnabled) Log.i(tag, message, throwable)
    }

    override fun warn(tag: String, message: String, throwable: Throwable?) {
        if (verboseEnabled) {
            Log.w(tag, message, throwable)
        } else {
            // Release: type only, no throwable — stack traces/messages can
            // embed private paths/SQL (same rule as the uncaught handler).
            Log.w(tag, message + throwableSuffix(throwable), null)
        }
    }

    override fun error(tag: String, message: String, throwable: Throwable?) {
        if (verboseEnabled) {
            Log.e(tag, message, throwable)
        } else {
            Log.e(tag, message + throwableSuffix(throwable), null)
        }
    }

    private fun throwableSuffix(throwable: Throwable?): String =
        throwable?.let { " (${it.javaClass.name})" } ?: ""
}
