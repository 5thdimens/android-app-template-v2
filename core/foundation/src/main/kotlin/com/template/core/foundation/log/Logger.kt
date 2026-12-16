package com.template.core.foundation.log

/**
 * Logging port (blueprint §3.4B). Concrete sinks (Logcat, file, remote)
 * live in `:core:telemetry` / `:app`; domain and features only see this.
 * Implementations must scrub PII before dispatching to a sink.
 */
interface Logger {
    fun verbose(tag: String, message: String, throwable: Throwable? = null)
    fun debug(tag: String, message: String, throwable: Throwable? = null)
    fun info(tag: String, message: String, throwable: Throwable? = null)
    fun warn(tag: String, message: String, throwable: Throwable? = null)
    fun error(tag: String, message: String, throwable: Throwable? = null)

    /**
     * Records a lightweight navigation/lifecycle breadcrumb (no log line).
     * Concrete telemetry keeps a bounded ring of these so a crash report
     * carries the recent context. Default is a no-op for simple loggers.
     */
    fun breadcrumb(event: String) = Unit
}

object NoOpLogger : Logger {
    override fun verbose(tag: String, message: String, throwable: Throwable?) = Unit
    override fun debug(tag: String, message: String, throwable: Throwable?) = Unit
    override fun info(tag: String, message: String, throwable: Throwable?) = Unit
    override fun warn(tag: String, message: String, throwable: Throwable?) = Unit
    override fun error(tag: String, message: String, throwable: Throwable?) = Unit
}
