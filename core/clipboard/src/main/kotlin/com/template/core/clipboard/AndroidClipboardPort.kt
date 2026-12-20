package com.template.core.clipboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import com.template.core.foundation.clipboard.ClipboardPort

/**
 * [ClipboardPort] backed by the platform [ClipboardManager].
 *
 * The manager is resolved once from the application context (system
 * services are singletons per context classloader) and every operation
 * is contained: platform exceptions (rare `SecurityException`s from OEM
 * clipboard policies, binder failures) map to the port's `false`/`null`
 * results — see the port contract. `ClipData` is always plain text; no
 * URIs/intents are ever placed on the clipboard (nothing leaves the
 * device and no grants are created).
 *
 * Reads are deliberately narrower than the platform's coercion:
 * [getText]/[hasText] return only a clip item's direct text and never
 * invoke [ClipData.Item.coerceToText], which resolves `content://` URIs
 * through external providers and reads their streams on the caller
 * thread. Clips placed by other apps that carry no direct text (URI- or
 * intent-only) therefore read as "no text".
 *
 * Read restrictions are the platform's, not ours: since Android 10,
 * [getText]/[hasText] return nothing while the app is unfocused. Writes
 * are always accepted from a foreground app.
 */
class AndroidClipboardPort(context: Context) : ClipboardPort {

    private val appContext = context.applicationContext
    private val clipboard: ClipboardManager? =
        appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager

    override fun copyText(text: String, label: String?): Boolean {
        val manager = clipboard ?: return false
        return try {
            manager.setPrimaryClip(ClipData.newPlainText(label ?: DEFAULT_LABEL, text))
            true
        } catch (t: Exception) {
            false
        }
    }

    override fun getText(): String? = directText()

    override fun hasText(): Boolean = directText() != null

    /**
     * The first clip item's direct text, or null when there is no clip, the
     * clip has no items, the item carries no direct text, or the text is
     * empty. Only [ClipData.Item.getText] is read: unlike
     * [ClipData.Item.coerceToText] this never resolves `content://`
     * providers or opens external streams on the caller thread, so a
     * URI/intent-only clip reads as "no text". An empty plain-text clip
     * (copyText("") or the API 26–27 clear() fallback) therefore reads as
     * "no text", exactly like a cleared clipboard on API 28+ — the device
     * test for the empty copy caught hasText() reporting true for it.
     */
    private fun directText(): String? {
        val manager = clipboard ?: return null
        return try {
            val clip = manager.primaryClip?.takeIf { it.itemCount > 0 } ?: return null
            clip.getItemAt(0).text?.toString()?.takeIf { it.isNotEmpty() }
        } catch (t: Exception) {
            null
        }
    }

    override fun clear() {
        val manager = clipboard ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                manager.clearPrimaryClip()
            } else {
                // API 26-27: no clear API; an empty plain-text clip is the
                // closest equivalent (its direct text reads as empty).
                manager.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        } catch (t: Exception) {
            // Clearing is best-effort by contract (see ClipboardPort).
        }
    }

    private companion object {
        const val DEFAULT_LABEL = "text"
    }
}
