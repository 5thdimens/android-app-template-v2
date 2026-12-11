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
    else -> R.string.media_error_generic
}

/** Error → localisable notification copy (business key, else generic). */
fun AppError.toUiText(): UiText = UiText.Res(messageKeyToRes(userFacingKeyOrGeneric()))

/** User-facing key → notification copy, for failures raised as bare keys. */
fun String.toMediaUiText(): UiText = UiText.Res(messageKeyToRes(this))

/** Shared by feature ViewModels: business errors carry a localised key, others fall back to generic. */
fun AppError.userFacingKeyOrGeneric(): String =
    (this as? AppError.Business)?.userFacingKey
        ?: when ((this as? AppError.System)?.code) {
            // Recoverable camera conditions get their own copy instead of
            // collapsing into the generic failure message.
            "ERR_CAMERA_BUSY" -> "media_error_camera_busy"
            "ERR_CAMERA_CAPTURE_TIMEOUT" -> "media_error_camera_timeout"
            else -> "media_error_generic"
        }
