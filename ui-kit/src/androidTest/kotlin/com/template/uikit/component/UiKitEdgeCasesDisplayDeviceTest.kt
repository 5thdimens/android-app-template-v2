package com.template.uikit.component

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.template.uikit.theme.Theme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pass-64 on-device edge sweep, display/dialog/state families: real
 * window behavior (back press, scrim taps, sheet gestures), activity
 * recreation of saveable component state, swipe gestures, and
 * out-of-range caller values.
 */
@RunWith(AndroidJUnit4::class)
class UiKitEdgeCasesDisplayDeviceTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun confirmDialog_backPressDisabled_backDoesNotDismiss_cancelStillWorks() {
        var confirmed = false
        var dismissed = false
        composeRule.setContent {
            Theme {
                ConfirmDialog(
                    title = "Delete everything?",
                    message = "This cannot be undone.",
                    confirmLabel = "Delete",
                    dismissLabel = "Cancel",
                    onConfirm = { confirmed = true },
                    onDismiss = { dismissed = true },
                    dismissOnBackPress = false,
                )
            }
        }
        composeRule.onNodeWithText("Delete everything?").assertIsDisplayed()
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Delete everything?").assertExists()
        assertFalse(dismissed)
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()
        assertTrue("explicit cancel must still resolve", dismissed)
        assertFalse(confirmed)
    }

    @Test
    fun confirmDialog_clickOutsideDisabled_scrimTapDoesNotDismiss() {
        var dismissed = false
        composeRule.setContent {
            Theme {
                ConfirmDialog(
                    title = "Hold on",
                    message = "Wait for the upload.",
                    confirmLabel = "OK",
                    onConfirm = { dismissed = true },
                    onDismiss = { dismissed = true },
                    dismissOnClickOutside = false,
                )
            }
        }
        composeRule.onNodeWithText("Hold on").assertIsDisplayed()
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.click(device.displayWidth / 2, device.displayHeight / 12)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Hold on").assertExists()
        assertFalse("scrim tap must not dismiss when disabled", dismissed)
    }

    @Test
    fun modalBottomSheet_gesturesDisabled_swipeDownDoesNotDismiss() {
        var dismissed = false
        composeRule.setContent {
            Theme {
                val state = rememberBottomSheetState()
                LaunchedEffect(state) { state.show() }
                ModalBottomSheet(
                    state = state,
                    onDismissRequest = { dismissed = true },
                    gesturesEnabled = false,
                ) {
                    Text(text = "sheet body content", modifier = Modifier.testTag("sheetBody"))
                }
            }
        }
        composeRule.onNodeWithTag("sheetBody").assertIsDisplayed()
        composeRule.onNodeWithTag("sheetBody").performTouchInput { swipeDown() }
        composeRule.waitForIdle()
        assertFalse("gesture-locked sheet must not dismiss on swipe", dismissed)
        composeRule.onNodeWithTag("sheetBody").assertExists()
    }

    @Test
    fun dateRangePickerDialog_opensOnDevice() {
        var show by mutableStateOf(false)
        composeRule.setContent {
            Theme {
                Column {
                    Text(text = "open range", modifier = Modifier.testTag("openRange"))
                    if (show) {
                        DateRangePickerDialog(
                            confirmLabel = "OK",
                            onConfirm = { _, _ -> show = false },
                            onDismiss = { show = false },
                            state = rememberDateRangePickerState(),
                        )
                    }
                }
            }
        }
        composeRule.onNodeWithTag("openRange").performClick()
        composeRule.runOnIdle { show = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("OK").assertExists()
    }

    // expandableText recreation survival: see UiKitRecreateDeviceTest.

    @Test
    fun avatar_degenerateNames_noCrash() {
        composeRule.setContent {
            Theme {
                Column {
                    Avatar(name = "")
                    Avatar(name = "😀 smile")
                    Avatar(name = "   ")
                    Avatar(name = "a")
                }
            }
        }
        composeRule.onRoot().assertExists()
    }

    @Test
    fun ratingBar_nanRatingAndHugeMaxStars_clampedNoCrash() {
        composeRule.setContent {
            Theme {
                RatingBar(rating = Float.NaN, maxStars = 100_000)
            }
        }
        composeRule.waitForIdle()
        val stars = composeRule.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.Selected, true) or
                SemanticsMatcher.expectValue(SemanticsProperties.Selected, false),
        ).fetchSemanticsNodes().size
        assertTrue("stars must clamp to <=100, saw $stars", stars <= 100)
        composeRule.onRoot().assertExists()
    }

    @Test
    fun horizontalPagerAndDots_zeroAndHugeCounts_noCrash() {
        composeRule.setContent {
            Theme {
                Column {
                    HorizontalPager(pageCount = 0) { page ->
                        Text(text = "page $page")
                    }
                    CarouselDots(pageCount = 0, selectedIndex = 0)
                    CarouselDots(pageCount = 100_000, selectedIndex = 999_999)
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("page 0").assertCountEquals(0)
    }

    @Test
    fun skeletonListAndStepper_hugeCountsAndBadIndex_noCrash() {
        composeRule.setContent {
            Theme {
                Column {
                    SkeletonList(itemCount = 100_000)
                    Stepper(steps = listOf("One", "Two"), currentIndex = 99)
                    Stepper(steps = listOf("Only"), currentIndex = -5)
                }
            }
        }
        composeRule.waitForIdle()
        // Stepper silences the label Text semantics by design (published
        // once via the circle's contentDescription "N. label").
        composeRule.onNodeWithContentDescription("1. One").assertExists()
        composeRule.onNodeWithContentDescription("1. Only").assertExists()
    }

    @Test
    fun loadingOverlay_overlayContent_hiddenFromSemantics() {
        composeRule.setContent {
            Theme {
                LoadingOverlay(visible = true, title = "Working") {
                    Text(text = "hidden content")
                }
            }
        }
        composeRule.waitForIdle()
        val inTree = composeRule.onAllNodesWithText("hidden content")
            .fetchSemanticsNodes().isNotEmpty()
        assertFalse("covered content must leave the a11y tree while overlay shows", inTree)
        composeRule.onNodeWithText("Working").assertExists()
    }

    @Test
    fun swipeToDismiss_disabled_swipeDoesNotDismiss_enabledDoes() {
        var dismissed = 0
        composeRule.setContent {
            Theme {
                Column {
                    SwipeToDismissBox(
                        onDismissed = { dismissed++ },
                        enabled = false,
                        modifier = Modifier.testTag("lockedRow"),
                    ) {
                        Text(text = "locked row")
                    }
                    SwipeToDismissBox(
                        onDismissed = { dismissed++ },
                        modifier = Modifier.testTag("freeRow"),
                    ) {
                        Text(text = "free row")
                    }
                }
            }
        }
        composeRule.onNodeWithTag("lockedRow").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertEquals("disabled row must not dismiss", 0, dismissed)
        composeRule.onNodeWithTag("freeRow").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertEquals("enabled row must dismiss on swipe", 1, dismissed)
    }

    @Test
    fun networkBanner_offlineShows_onlineHidden() {
        var status by mutableStateOf(NetworkStatusKind.OFFLINE)
        composeRule.setContent {
            Theme {
                Column {
                    NetworkStatusBanner(status = status, message = "You are offline")
                }
            }
        }
        composeRule.onNodeWithText("You are offline").assertExists()
        composeRule.runOnIdle { status = NetworkStatusKind.ONLINE_WIFI }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("You are offline").assertCountEquals(0)
    }

    @Test
    fun image_nullAndUnsupportedModels_placeholderNoCrash() {
        composeRule.setContent {
            Theme {
                Column {
                    Image(model = null, contentDescription = "none", modifier = Modifier.testTag("imgNone"))
                    Image(model = 12345, contentDescription = "bogus", modifier = Modifier.testTag("imgBogus"))
                    ZoomableImage(
                        model = 12345,
                        contentDescription = "bogus zoom",
                        modifier = Modifier.testTag("zoomBogus"),
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("imgNone").assertExists()
        composeRule.onNodeWithTag("imgBogus").assertExists()
        composeRule.onNodeWithTag("zoomBogus").assertExists()
    }

    @Test
    fun zoomableImage_bitmapModel_doubleTapNoCrash() {
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.RED)
        }
        composeRule.setContent {
            Theme {
                Box(modifier = Modifier.fillMaxSize()) {
                    ZoomableImage(
                        model = bitmap,
                        contentDescription = "red square",
                        modifier = Modifier.fillMaxSize().testTag("zoom"),
                    )
                }
            }
        }
        composeRule.onNodeWithTag("zoom").assertIsDisplayed()
        composeRule.onNodeWithTag("zoom").performTouchInput { doubleClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("zoom").assertExists()
    }

    @Test
    fun snackbarHostState_indefiniteAction_surfacesResult() {
        var resultText by mutableStateOf("pending")
        composeRule.setContent {
            Theme {
                val hostState = rememberSnackbarHostState()
                SnackbarHost(state = hostState)
                LaunchedEffect(Unit) {
                    val result = hostState.show(
                        message = "Saved",
                        actionLabel = "Undo",
                        duration = SnackbarDuration.INDEFINITE,
                    )
                    resultText = result.name
                }
            }
        }
        composeRule.onNodeWithText("Saved").assertIsDisplayed()
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitForIdle()
        assertEquals("ACTION_PERFORMED", resultText)
    }
}
