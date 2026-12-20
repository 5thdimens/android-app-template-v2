package com.template.uikit.component

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.template.uikit.theme.Theme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression: the EmptyState illustration slot is the Stitch spec
 * frame (240x128dp, object-cover, object-TOP — see the "No Surveys
 * Yet" screen in the Stitch project, whose original 1200x896
 * illustration carries its subject in the upper portion, so the
 * top-anchored crop shows it complete). The slot aspect is pinned
 * here; the shipped asset must be that Stitch original.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class EmptyStateTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun portraitBitmap(): Bitmap {
        val bitmap = Bitmap.createBitmap(237, 284, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply { color = Color.RED }
        canvas.drawRect(0f, 0f, 237f, 40f, paint) // top band: cropped away by the old slot
        canvas.drawRect(0f, 244f, 237f, 284f, paint) // bottom band: ditto
        return bitmap
    }

    @Test
    fun illustration_rendersStitchSlot240x128() {
        composeRule.setContent {
            Theme {
                EmptyState(
                    title = "No templates yet",
                    message = "Download to begin",
                    imageModel = portraitBitmap(),
                    imageContentDescription = "Empty templates illustration",
                )
            }
        }

        val node = composeRule.onNodeWithContentDescription("Empty templates illustration")
        node.assertIsDisplayed()
        val bounds: DpRect = node.getUnclippedBoundsInRoot()
        // Stitch slot: 240x128dp landscape frame (w-60 h-32).
        val slotWidth = bounds.right - bounds.left
        val slotHeight = bounds.bottom - bounds.top
        assertTrue(
            "illustration slot must be 240x128 landscape, was ${slotWidth}x${slotHeight}",
            slotWidth > slotHeight * 1.8f && slotWidth < slotHeight * 2.1f,
        )
        composeRule.onNodeWithText("No templates yet").assertIsDisplayed()
        composeRule.onNodeWithText("Download to begin").assertIsDisplayed()
    }

    @Test
    fun noIllustration_titleStillRendersWithoutImageSlot() {
        composeRule.setContent {
            Theme {
                EmptyState(title = "Photo gone", message = "It was deleted")
            }
        }

        composeRule.onNodeWithText("Photo gone").assertIsDisplayed()
        composeRule.onNodeWithText("It was deleted").assertIsDisplayed()
    }
}
