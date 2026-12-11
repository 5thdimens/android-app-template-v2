package com.template.core.notifications

import android.content.Context
import androidx.annotation.StringRes

/**
 * Localisable copy carried through the notification queue.
 *
 * ViewModels (and any non-UI caller) build a [UiText]; the app-level host
 * resolves it against the merged app resources when rendering. This keeps
 * `:domain` / `:data` free of Android string resources: they keep returning
 * `AppError` with a `userFacingKey`, and the feature layer maps that key to
 * a [Res] (see the per-feature `*ToRes` helpers) before enqueueing.
 *
 * [args] are `getString` format arguments (kept as a list so instances stay
 * `equals`-friendly, unlike a raw `Array`).
 */
sealed interface UiText {

    /** Resolves against [context]'s merged resources. Never throws. */
    fun resolve(context: Context): String

    /** A string resource (feature-owned `R.string.*`) plus format args. */
    data class Res(
        @StringRes val id: Int,
        val args: List<Any?> = emptyList(),
    ) : UiText {
        constructor(@StringRes id: Int, vararg args: Any?) : this(id, args.toList())

        // A bad id is a programming error at the call site (compile-time int),
        // but resolve() must never crash the host mid-render: fall back to
        // this module's generic copy.
        override fun resolve(context: Context): String = try {
            context.getString(id, *args.toTypedArray())
        } catch (t: RuntimeException) {
            context.getString(R.string.notification_fallback_text)
        }
    }

    /** A quantity (`<plurals>`) string resource plus format args. */
    data class PluralRes(
        val id: Int,
        val quantity: Int,
        val args: List<Any?> = emptyList(),
    ) : UiText {
        constructor(id: Int, quantity: Int, vararg args: Any?) :
            this(id, quantity, args.toList())

        override fun resolve(context: Context): String = try {
            context.resources.getQuantityString(id, quantity, *args.toTypedArray())
        } catch (t: RuntimeException) {
            context.getString(R.string.notification_fallback_text)
        }
    }

    /** Already-resolved/dynamic copy (user input, counts formatted upstream). */
    data class Raw(val value: String) : UiText {
        override fun resolve(context: Context): String = value
    }

    companion object {
        fun raw(value: String): UiText = Raw(value)
    }
}

/** Convenience for dynamic strings: `"Saved".asUiText()`. */
fun String.asUiText(): UiText = UiText.Raw(this)
