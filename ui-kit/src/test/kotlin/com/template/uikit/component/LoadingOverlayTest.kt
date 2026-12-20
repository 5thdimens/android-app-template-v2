package com.template.uikit.component

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.template.uikit.theme.Theme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression/integration coverage for [LoadingOverlay] against the
 * Stitch "Syncing Loading" screen (FieldSync project 9404398787114819956):
 * translucent scrim + centred 280dp-max card, 44dp spinner ring,
 * `title-lg`/`body-sm` copy, polite live-region announcement, and a
 * real `visible` switch — hidden means no semantics, no touch
 * blocking, and the wrapped content is fully interactive; shown
 * means the wrapped content is blurred, removed from the
 * accessibility tree (Stitch `aria-hidden`), and receives no
 * touches. (This suite runs on API 31+ devices, where the blur
 * RenderEffect is active; semantics/touch behaviour is API-level
 * independent.)
 *
 * The clock is manual (`autoAdvance = false`) because the spinner's
 * indeterminate animation is infinite and would never let
 * `waitForIdle()` settle; tests advance past the Breeze fade
 * durations (enter 220ms / exit 150ms) explicitly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class LoadingOverlayTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun manualClock() {
        composeRule.mainClock.autoAdvance = false
    }

    private var clicks = 0

    private fun setOverlayContent(visible: Boolean) {
        composeRule.setContent {
            Theme {
                LoadingOverlay(
                    visible = visible,
                    title = "Syncing Sector Data",
                    message = "Uploading 12 pending records from Grid Sector 4",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Button(
                        text = "Underlying action",
                        onClick = { clicks++ },
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }
        }
        // Complete the 220ms enter fade/blur-in (a no-op advance when hidden).
        composeRule.mainClock.advanceTimeBy(300)
    }

    private fun touchUnderlyingButton() {
        composeRule.onNodeWithText("Underlying action").performTouchInput { click() }
        composeRule.mainClock.advanceTimeBy(100)
    }

    /** Touch at the exact screen centre, where the button sits. Used
     * while visible, when the button's semantics are cleared and it
     * cannot be located by text — coordinates still dispatch. */
    private fun touchScreenCentre() {
        composeRule.onRoot().performTouchInput { click() }
        composeRule.mainClock.advanceTimeBy(100)
    }

    @Test
    fun visible_showsSpinnerTitleMessage_andAnnouncesPoliteLiveRegion() {
        setOverlayContent(visible = true)

        composeRule
            .onNodeWithText("Syncing Sector Data", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(
                "Uploading 12 pending records from Grid Sector 4",
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
        // Stitch role="status": the merged overlay announces title + message.
        composeRule
            .onNodeWithContentDescription(
                "Syncing Sector Data. Uploading 12 pending records from Grid Sector 4",
            )
            .assertExists()
        // Stitch `aria-hidden="true"` on the background: while visible,
        // the wrapped content's semantics are cleared entirely.
        composeRule.onNodeWithText("Underlying action").assertDoesNotExist()

        // Spinner: indeterminate progress semantics at the Stitch 44dp size.
        val spinner = composeRule.onNode(
            hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate),
            useUnmergedTree = true,
        )
        spinner.assertIsDisplayed()
        val spinnerBounds = spinner.getUnclippedBoundsInRoot()
        val spinnerWidth = (spinnerBounds.right - spinnerBounds.left).value
        assertTrue(
            "spinner ring must be 44dp wide, was $spinnerWidth",
            spinnerWidth > 43f && spinnerWidth < 45f,
        )

        // Card content is centred on screen.
        val rootBounds = composeRule.onRoot(useUnmergedTree = true).getUnclippedBoundsInRoot()
        val titleBounds = composeRule
            .onNodeWithText("Syncing Sector Data", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val rootWidth = (rootBounds.right - rootBounds.left).value
        val rootCenterX = rootWidth / 2f + rootBounds.left.value
        val titleCenterX = (titleBounds.left.value + titleBounds.right.value) / 2f
        assertTrue(
            "title centre $titleCenterX must be near screen centre $rootCenterX",
            kotlin.math.abs(titleCenterX - rootCenterX) < rootWidth * 0.05f + 1f,
        )
        val rootHeight = (rootBounds.bottom - rootBounds.top).value
        val rootCenterY = rootHeight / 2f + rootBounds.top.value
        val titleCenterY = (titleBounds.top.value + titleBounds.bottom.value) / 2f
        assertTrue(
            "title centreY $titleCenterY must be near screen centreY $rootCenterY",
            kotlin.math.abs(titleCenterY - rootCenterY) < rootHeight * 0.05f + 1f,
        )
    }

    @Test
    fun invisible_overlayAbsent_andContentInteractive() {
        setOverlayContent(visible = false)

        composeRule
            .onNodeWithText("Syncing Sector Data", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule
            .onNode(
                hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate),
                useUnmergedTree = true,
            )
            .assertDoesNotExist()

        touchUnderlyingButton()
        assertTrue("underlying button must receive touches while hidden", clicks == 1)
    }

    @Test
    fun visible_blocksTouches_andHidingRestoresThem() {
        var visible by mutableStateOf(true)
        clicks = 0
        composeRule.setContent {
            Theme {
                LoadingOverlay(
                    visible = visible,
                    title = "Syncing Sector Data",
                    message = "Uploading 12 pending records from Grid Sector 4",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Button(
                        text = "Underlying action",
                        onClick = { clicks++ },
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(300)

        // The button has no semantics while visible, so dispatch the
        // touch by coordinates at the screen centre where it sits.
        touchScreenCentre()
        assertFalse("overlay must block touches to content beneath", clicks > 0)

        composeRule.runOnIdle { visible = false }
        // Complete the 150ms exit fade.
        composeRule.mainClock.advanceTimeBy(300)
        composeRule
            .onNodeWithText("Syncing Sector Data", useUnmergedTree = true)
            .assertDoesNotExist()

        touchUnderlyingButton()
        assertTrue("content must be interactive again after hide", clicks == 1)
    }

    @Test
    fun hiding_keepsContentOutOfA11yUntilExitCompletes() {
        var visible by mutableStateOf(true)
        clicks = 0
        composeRule.setContent {
            Theme {
                LoadingOverlay(
                    visible = visible,
                    title = "Syncing Sector Data",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Button(
                        text = "Underlying action",
                        onClick = { clicks++ },
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(300)

        composeRule.runOnIdle { visible = false }
        // Mid-exit (100ms < 150ms exit fade): touches are still blocked,
        // so semantics must still be hidden — the two never disagree.
        composeRule.mainClock.advanceTimeBy(100)
        composeRule.onNodeWithText("Underlying action").assertDoesNotExist()

        // Past the exit duration the content re-enters the a11y tree.
        composeRule.mainClock.advanceTimeBy(200)
        composeRule.onNodeWithText("Underlying action").assertExists()
    }
}
