package com.template.uikit.component

import android.app.Dialog
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies the alert-dialog blurred backdrop window wiring on a real
 * dialog window: FLAG_BLUR_BEHIND is applied, the API 31+ background blur
 * radius is set, and restore() returns the window to its original flags.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class DialogBackdropTest {

    @Test
    fun applyDialogBackdrop_setsBlurFlagAndRestores() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            var flagApplied = false
            var flagRestored = true
            var radiusApplied = false
            scenario.onActivity { activity ->
                val dialog = Dialog(activity)
                dialog.setContentView(View(activity))
                dialog.show()
                val window = dialog.window!!
                val originalFlags = window.attributes.flags
                val handle = applyDialogBackdrop(window, 12)

                flagApplied = (window.attributes.flags and
                    WindowManager.LayoutParams.FLAG_BLUR_BEHIND) != 0
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    radiusApplied = window.attributes.blurBehindRadius == 12
                } else {
                    radiusApplied = true
                }

                handle.restore()
                flagRestored = (window.attributes.flags and
                    WindowManager.LayoutParams.FLAG_BLUR_BEHIND) ==
                    (originalFlags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                dialog.dismiss()
            }
            assertTrue("FLAG_BLUR_BEHIND must be applied", flagApplied)
            assertTrue("API 31+ blur radius must be set", radiusApplied)
            assertTrue("restore must restore original blur flag", flagRestored)
        }
    }
}
