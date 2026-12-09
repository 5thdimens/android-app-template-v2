package com.template.domain.camera.model

import com.template.core.foundation.error.AppError

/**
 * Live state of the in-app camera, observed by feature ViewModels.
 * The preview itself is bound by the UI; this describes capture readiness.
 */
sealed interface CameraState {
    /** Not bound yet (no preview attached). */
    data object Unbound : CameraState

    /** Preview use cases are bound and capture is available. */
    data class Bound(val config: CameraConfig) : CameraState

    /** A capture is in flight; further captures are rejected until it settles. */
    data class Capturing(val config: CameraConfig) : CameraState

    /** Binding/capture failed; [error] is safe to surface (never a stack trace). */
    data class Failed(val error: AppError) : CameraState
}
