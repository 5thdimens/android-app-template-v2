package com.template.uikit.component

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.SemanticsNodeInteraction

/**
 * Host-side replacement for `SemanticsNodeInteraction.captureToImage()`
 * (Robolectric migration, pass 29): captureToImage waits for a window
 * frame-commit callback that never fires without a real frame loop
 * under Robolectric, so draw the host AndroidComposeView
 * synchronously into a bitmap instead. Callers must run under
 * `@GraphicsMode(NATIVE)` — LEGACY graphics rasterizes almost nothing,
 * which would make pixel asserts silently vacuous.
 */
internal fun captureComposeRoot(activity: Activity): Bitmap {
    val composeView = activity.window.decorView.findComposeView()
        ?: error("AndroidComposeView not found in decor hierarchy")
    val bitmap = Bitmap.createBitmap(
        composeView.width.coerceAtLeast(1),
        composeView.height.coerceAtLeast(1),
        Bitmap.Config.ARGB_8888,
    )
    composeView.draw(Canvas(bitmap))
    return bitmap
}

/** Crops [rootBitmap] (from [captureComposeRoot]) to this node's bounds. */
internal fun SemanticsNodeInteraction.captureNodeBitmap(rootBitmap: Bitmap): Bitmap {
    val b = fetchSemanticsNode().boundsInRoot
    val left = b.left.toInt().coerceIn(0, rootBitmap.width - 1)
    val top = b.top.toInt().coerceIn(0, rootBitmap.height - 1)
    val right = b.right.toInt().coerceIn(left + 1, rootBitmap.width)
    val bottom = b.bottom.toInt().coerceIn(top + 1, rootBitmap.height)
    return Bitmap.createBitmap(rootBitmap, left, top, right - left, bottom - top)
}

// AndroidComposeView is internal to Compose UI, so match by class name
// and work through the plain View API (draw/width/height).
private fun View.findComposeView(): View? {
    if (javaClass.name.contains("AndroidComposeView")) return this
    if (this is ViewGroup) {
        for (i in 0 until childCount) {
            getChildAt(i).findComposeView()?.let { return it }
        }
    }
    return null
}
