package com.template.core.foundation.error

import java.util.UUID

/**
 * Unified error taxonomy (blueprint §3.4A). Every failure is normalised into
 * one of these shapes before it reaches the UI.
 *
 * [code] is machine-readable and stable, [message] is a safe internal
 * description (PII-free), [correlationId] ties UI action -> use case -> infra.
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
        override val correlationId: String = newCorrelationId(),
    ) : AppError

    /** Timeouts, HTTP 4xx/5xx, offline, TLS, serialization. */
    data class Network(
        override val code: String,
        override val message: String,
        val httpStatus: Int? = null,
        val endpoint: String? = null,
        val isRetryable: Boolean = false,
        override val cause: Throwable? = null,
        override val metadata: Map<String, Any> = emptyMap(),
        override val correlationId: String = newCorrelationId(),
    ) : AppError

    /** DB corruption, disk full, OS permission revoked, uncaught crash. */
    data class System(
        override val code: String,
        override val message: String,
        val subsystem: Subsystem,
        val isFatal: Boolean = false,
        override val cause: Throwable? = null,
        override val metadata: Map<String, Any> = emptyMap(),
        override val correlationId: String = newCorrelationId(),
    ) : AppError

    /** Catch-all — always log it, never swallow it. */
    data class Unknown(
        override val code: String = "ERR_UNKNOWN",
        override val message: String,
        override val cause: Throwable? = null,
        override val metadata: Map<String, Any> = emptyMap(),
        override val correlationId: String = newCorrelationId(),
    ) : AppError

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
            code = "ERR_SYSTEM_${throwable.javaClass.simpleName.uppercase()}",
            message = throwable.message ?: throwable.javaClass.simpleName,
            subsystem = subsystem,
            cause = throwable,
            metadata = metadata,
        )
    }
}
