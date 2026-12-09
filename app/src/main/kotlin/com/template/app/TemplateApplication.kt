package com.template.app

import android.app.Application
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

        // Install the trap before DI setup so a wiring failure is logged too.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            // Logcat sink only for now — no PII is logged by app code paths.
            Log.e(TAG, "Uncaught exception on ${thread.name}", throwable)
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

/** Logcat-backed [Logger] used until `:core:telemetry` lands. Debug builds only in practice. */
object LogcatLogger : Logger {
    override fun verbose(tag: String, message: String, throwable: Throwable?) =
        Log.v(tag, message, throwable).let { }
    override fun debug(tag: String, message: String, throwable: Throwable?) =
        Log.d(tag, message, throwable).let { }
    override fun info(tag: String, message: String, throwable: Throwable?) =
        Log.i(tag, message, throwable).let { }
    override fun warn(tag: String, message: String, throwable: Throwable?) =
        Log.w(tag, message, throwable).let { }
    override fun error(tag: String, message: String, throwable: Throwable?) =
        Log.e(tag, message, throwable).let { }
}
