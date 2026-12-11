package com.template.core.notifications

import android.content.Context
import android.widget.Toast

/**
 * Shows platform toasts. Abstracted so [DefaultNotificationCenter] and host
 * logic stay unit-testable on the JVM (where `android.widget.Toast` is a
 * stub) and so the Android Toast details live in exactly one place.
 *
 * Callers must invoke from the main thread and pass already-resolved text.
 */
interface ToastPresenter {
    fun show(context: Context, text: String, duration: ToastDuration)
    fun cancel()
}

/**
 * Plain-text Android Toast (`android.widget.Toast.makeText`).
 *
 * - Text-only: no custom view (`setView` is deprecated and ignored for apps
 *   targeting API 30+ from the background), so duration is the only styling.
 * - A new toast cancels the previous one first — the platform otherwise
 *   queues toasts, stacking stale messages behind each other.
 * - Uses `applicationContext`: safe to call without holding an Activity.
 */
class AndroidToastPresenter : ToastPresenter {

    private var current: Toast? = null

    @Synchronized
    override fun show(context: Context, text: String, duration: ToastDuration) {
        current?.cancel()
        current = Toast.makeText(
            context.applicationContext,
            text,
            when (duration) {
                ToastDuration.SHORT -> Toast.LENGTH_SHORT
                ToastDuration.LONG -> Toast.LENGTH_LONG
            },
        ).also { it.show() }
    }

    @Synchronized
    override fun cancel() {
        current?.cancel()
        current = null
    }
}
