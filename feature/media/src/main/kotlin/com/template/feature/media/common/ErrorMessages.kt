package com.template.feature.media.common

import androidx.annotation.StringRes
import com.template.core.foundation.error.AppError
import com.template.core.notifications.UiText
import com.template.feature.media.R

/** Resolves a `userFacingKey` carried through UI state back to a string resource. */
@StringRes
fun messageKeyToRes(key: String): Int = when (key) {
    "media_error_unsupported_type" -> R.string.media_error_unsupported_type
    "media_error_too_large" -> R.string.media_error_too_large
    "media_error_unreadable" -> R.string.media_error_unreadable
    "media_error_not_found" -> R.string.media_error_not_found
    "media_error_camera_busy" -> R.string.media_error_camera_busy
    "media_error_camera_timeout" -> R.string.media_error_camera_timeout
    "media_error_camera_unavailable" -> R.string.media_error_camera_unavailable
    "media_error_camera_in_use" -> R.string.media_error_camera_in_use
    "media_error_storage_full" -> R.string.media_error_storage_full
    "location_error_permission_denied" -> R.string.media_error_location_permission_denied
    "location_error_provider_off" -> R.string.media_error_location_provider_off
    "location_error_no_fix" -> R.string.media_error_location_no_fix
    "location_error_timeout" -> R.string.media_error_location_timeout
    else -> R.string.media_error_generic
}

/**
 * Banner copy for a failed camera bind, chosen by the failure code so
 * "no usable camera", "in use by another app" and a plain bind failure are
 * distinguishable instead of one generic message.
 */
@StringRes
fun cameraFailureMessageRes(code: String?): Int = when (code) {
    "ERR_CAMERA_UNAVAILABLE" -> R.string.camera_no_usable_camera
    "ERR_CAMERA_IN_USE" -> R.string.camera_in_use
    "ERR_CAMERA_BIND_FAILED" -> R.string.camera_bind_failed
    else -> R.string.camera_unavailable
}

/** Error → localisable notification copy (business key, else generic). */
fun AppError.toUiText(): UiText = UiText.Res(messageKeyToRes(userFacingKeyOrGeneric()))

/** User-facing key → notification copy, for failures raised as bare keys. */
fun String.toMediaUiText(): UiText = UiText.Res(messageKeyToRes(this))

/**
 * Shared by feature ViewModels: business errors carry a localised key,
 * others fall back to generic — except recoverable conditions keyed by
 * error *code* (camera busy/timeout are System errors; the location
 * timeout is a Network error, which carries no userFacingKey).
 */
fun AppError.userFacingKeyOrGeneric(): String =
    (this as? AppError.Business)?.userFacingKey
        ?: when (
            (this as? AppError.System)?.code
                ?: (this as? AppError.Network)?.code
        ) {
            "ERR_CAMERA_BUSY" -> "media_error_camera_busy"
            "ERR_CAMERA_CAPTURE_TIMEOUT" -> "media_error_camera_timeout"
            "ERR_CAMERA_UNAVAILABLE" -> "media_error_camera_unavailable"
            "ERR_CAMERA_IN_USE" -> "media_error_camera_in_use"
            "ERR_FILE_STORAGE_FULL" -> "media_error_storage_full"
            "ERR_LOCATION_TIMEOUT" -> "location_error_timeout"
            else -> "media_error_generic"
        }
