package com.template.core.foundation.error

import java.util.Locale
import java.util.UUID

/**
 * Unified error taxonomy (blueprint §3.4A). Every failure is normalised into
 * one of these shapes before it reaches the UI.
 *
 * [code] is machine-readable and stable, [message] is a safe internal
 * description (PII-free — never embed raw throwable messages, paths or SQL in
 * it), [correlationId] is a fresh random id per error instance for log
 * correlation. It deliberately lives in the class *body*, not the primary
 * constructor, so data-class `equals`/`hashCode` (which decide whether two
 * `Failure`s are "the same") are not poisoned by a random UUID per instance.
 */
sealed interface AppError {
    val code: String
    val message: String
    val correlationId: String
    val cause: Throwable?
    val metadata: Map<String, Any>

    /** Rule violations / validation / domain state conflicts. */
    data class Business(
        override val code: String,
        override val message: String,
        /** Key the UI maps to a localised, user-facing string. */
        val userFacingKey: String,
        val recoverable: Boolean = true,
        override val cause: Throwable? = null,
        override val metadata: Map<String, Any> = emptyMap(),
    ) : AppError {
        override val correlationId: String = newCorrelationId()
    }

    /** Timeouts, HTTP 4xx/5xx, offline, TLS, serialization. */
    data class Network(
        override val code: String,
        override val message: String,
        val httpStatus: Int? = null,
        val endpoint: String? = null,
        val isRetryable: Boolean = false,
        override val cause: Throwable? = null,
        override val metadata: Map<String, Any> = emptyMap(),
    ) : AppError {
        override val correlationId: String = newCorrelationId()
    }

    /** DB corruption, disk full, OS permission revoked, uncaught crash. */
    data class System(
        override val code: String,
        override val message: String,
        val subsystem: Subsystem,
        val isFatal: Boolean = false,
        override val cause: Throwable? = null,
        override val metadata: Map<String, Any> = emptyMap(),
    ) : AppError {
        override val correlationId: String = newCorrelationId()
    }

    /** Catch-all — always log it, never swallow it. */
    data class Unknown(
        override val code: String = "ERR_UNKNOWN",
        override val message: String,
        override val cause: Throwable? = null,
        override val metadata: Map<String, Any> = emptyMap(),
    ) : AppError {
        override val correlationId: String = newCorrelationId()
    }

    enum class Subsystem {
        PERSISTENCE, FILES, MEDIA, CAMERA, PERMISSIONS, LOCATION, BACKGROUND_JOBS, OS_RUNTIME, UNKNOWN,
    }

    companion object {
        fun newCorrelationId(): String = UUID.randomUUID().toString()

        fun fromThrowable(
            throwable: Throwable,
            subsystem: Subsystem = Subsystem.UNKNOWN,
            metadata: Map<String, Any> = emptyMap(),
        ): AppError = System(
            code = "ERR_SYSTEM_${throwable.javaClass.simpleName.uppercase(Locale.ROOT)}",
            // Message is the class name only: throwable messages can embed
            // absolute private paths, SQL or user data and must never leak
            // into a "PII-free" field (cause still carries the throwable
            // for debug builds / logcat in-process diagnostics).
            message = throwable.javaClass.simpleName,
            subsystem = subsystem,
            cause = throwable,
            metadata = metadata,
        )
    }
}
