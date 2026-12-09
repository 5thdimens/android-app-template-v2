package com.template.feature.media.common

import androidx.annotation.StringRes
import com.template.core.foundation.error.AppError
import com.template.feature.media.R

/** Resolves a `userFacingKey` carried through UI state back to a string resource. */
@StringRes
fun messageKeyToRes(key: String): Int = when (key) {
    "media_error_unsupported_type" -> R.string.media_error_unsupported_type
    "media_error_too_large" -> R.string.media_error_too_large
    "media_error_unreadable" -> R.string.media_error_unreadable
    "media_error_not_found" -> R.string.media_error_not_found
    else -> R.string.media_error_generic
}

/** Shared by feature ViewModels: business errors carry a localised key, others fall back to generic. */
fun AppError.userFacingKeyOrGeneric(): String =
    (this as? AppError.Business)?.userFacingKey ?: "media_error_generic"
