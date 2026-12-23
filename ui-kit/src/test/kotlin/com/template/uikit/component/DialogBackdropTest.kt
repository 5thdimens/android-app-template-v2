package com.template.uikit.component

import android.app.Dialog
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies blur-behind window wiring on a real dialog window. Window
 * background blur is independent, setter-only state and is deliberately
 * left untouched by [applyDialogBackdrop].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class DialogBackdropTest {

    @Test
    fun restore_clearsAddedBlurButKeepsOriginalRadiusDimAndNewFlags() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val dialog = Dialog(activity)
                dialog.setContentView(View(activity))
                dialog.show()
                val window = dialog.window!!
                window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                window.setDimAmount(0.48f)
                val originalAttrs = window.attributes
                originalAttrs.blurBehindRadius = 5
                window.attributes = originalAttrs
                val originalFlags = window.attributes.flags

                val handle = applyDialogBackdrop(window, 12)

                assertTrue(
                    window.attributes.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND != 0,
                )
                assertEquals(12, window.attributes.blurBehindRadius)
                assertEquals(0.35f, window.attributes.dimAmount, 0.0001f)

                // Simulate unrelated window configuration changed while visible.
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                handle.restore()

                val restored = window.attributes
                assertEquals(
                    originalFlags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND,
                    restored.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND,
                )
                assertFalse(restored.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND != 0)
                assertEquals(5, restored.blurBehindRadius)
                assertEquals(0.48f, restored.dimAmount, 0.0001f)
                assertTrue(restored.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                dialog.dismiss()
            }
        }
    }

    @Test
    fun restore_preservesPreexistingBlurFlagRadiusDimAndNewFlags() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val dialog = Dialog(activity)
                dialog.setContentView(View(activity))
                dialog.show()
                val window = dialog.window!!
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.setDimAmount(0.62f)
                val originalAttrs = window.attributes
                originalAttrs.blurBehindRadius = 7
                window.attributes = originalAttrs

                val handle = applyDialogBackdrop(window, 12)
                assertEquals(12, window.attributes.blurBehindRadius)
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                handle.restore()

                val restored = window.attributes
                assertTrue(restored.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND != 0)
                assertEquals(7, restored.blurBehindRadius)
                assertEquals(0.62f, restored.dimAmount, 0.0001f)
                assertTrue(restored.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                dialog.dismiss()
            }
        }
    }
}
