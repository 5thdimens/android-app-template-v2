package com.template.core.foundation.clipboard

/**
 * Clipboard port (blueprint shared kernel): copy/read/clear plain text.
 *
 * The implementation (`AndroidClipboardPort` in `:core:clipboard`) wraps
 * the platform clipboard so features/ViewModels
 * never touch `ClipboardManager`/`ClipData` or a `Context`.
 *
 * Contract: **never throws**. Platform failures (including the Android
 * 10+ clipboard-access restrictions, under which reads return nothing
 * while the app is unfocused) surface as `false`/`null` results — callers
 * decide how to present them (e.g. an error snackbar via
 * `:core:notifications`), the port itself stays silent and synchronous.
 * All operations are cheap binder calls and safe to invoke from the main
 * thread; they are also thread-safe.
 */
interface ClipboardPort {

    /**
     * Replaces the clipboard contents with plain [text]. [label] is the
     * clip label shown by some OEM clipboard UIs; purely descriptive.
     * Returns true iff the platform accepted the write.
     */
    fun copyText(text: String, label: String? = null): Boolean

    /**
     * The clipboard's plain-text item, or null when empty/unreadable
     * (see class docs). Deliberately direct-text only: `Uri`/html-only
     * clips read as empty (no `coerceToText`, so no external content
     * provider is resolved behind the caller's back). An empty-text
     * clip counts as empty: null here, false in [hasText].
     */
    fun getText(): String?

    /** True iff readable non-empty text is present. */
    fun hasText(): Boolean

    /** Empties the clipboard. Never throws. */
    fun clear()
}
