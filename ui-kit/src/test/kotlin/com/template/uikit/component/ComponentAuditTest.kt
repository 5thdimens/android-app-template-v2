package com.template.uikit.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.template.uikit.theme.Theme
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * Component-level state-management and edge-input audit: invalid time
 * values, avatar semantics, disabled-while-expanded search bars,
 * vetoed swipe-to-dismiss, inverted range sliders, and concurrent
 * SnackbarHostState callers with severity pinning.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class ComponentAuditTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun timeField_invalidHourMinute_rendersPlaceholderWithoutCrashing() {
        composeRule.setContent {
            Theme {
                TimeField(
                    hour = 25,
                    minute = 99,
                    onTimeChange = { _, _ -> },
                    label = "Time",
                    placeholder = "Pick a valid time",
                    confirmLabel = "OK",
                )
            }
        }
        composeRule.onNodeWithText("Pick a valid time").assertIsDisplayed()
    }

    @Test
    fun timeField_validTime_renders24HourValue() {
        composeRule.setContent {
            Theme {
                TimeField(
                    hour = 23,
                    minute = 59,
                    onTimeChange = { _, _ -> },
                    is24Hour = true,
                    confirmLabel = "OK",
                )
            }
        }
        composeRule.onNodeWithText("23:59").assertIsDisplayed()
    }

    @Test
    fun avatar_withContentDescription_doesNotExposeDecorativeInitials() {
        composeRule.setContent {
            Theme {
                Avatar(name = "Elena Vance", contentDescription = "Elena Vance")
            }
        }
        composeRule.onNodeWithContentDescription("Elena Vance").assertIsDisplayed()
        composeRule.onNodeWithText("EV").assertDoesNotExist()
    }

    @Test
    fun searchBar_disabledWhileExpanded_collapsesAndReportsInactive() {
        composeRule.mainClock.autoAdvance = false
        var active by mutableStateOf(true)
        var enabled by mutableStateOf(true)
        var sawInactive = false
        composeRule.setContent {
            Theme {
                DockedSearchBar(
                    query = "",
                    onQueryChange = {},
                    onSearch = {},
                    active = active,
                    onActiveChange = {
                        active = it
                        if (!it) sawInactive = true
                    },
                    enabled = enabled,
                    placeholder = "Search",
                ) {
                    Text(text = "Expanded results")
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.onNodeWithText("Expanded results").assertIsDisplayed()

        composeRule.runOnIdle { enabled = false }

        composeRule.mainClock.advanceTimeBy(5_000)
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.waitForIdle()
        assertFalse(active)
        composeRule.onNodeWithText("Expanded results").assertDoesNotExist()
    }

    @Test
    fun swipeToDismiss_vetoedSwipe_doesNotFireAndSettles() {
        val dismissed = AtomicInteger(0)
        composeRule.setContent {
            Theme {
                SwipeToDismissBox(
                    onDismissed = { dismissed.incrementAndGet() },
                    confirmOnDismiss = { false },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("veto_row"),
                ) {
                    Text(text = "Cannot dismiss", modifier = Modifier.testTag("veto_content"))
                }
            }
        }
        composeRule.onNodeWithTag("veto_row").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertEquals(0, dismissed.get())
        composeRule.onNodeWithTag("veto_content").assertIsDisplayed()
    }

    @Test
    fun otpField_multiDigitInput_distributesAcrossBoxes() {
        var otp by mutableStateOf("")
        composeRule.setContent {
            Theme {
                OtpField(
                    value = otp,
                    onValueChange = { otp = it },
                    length = 4,
                )
            }
        }
        composeRule.onAllNodes(hasSetTextAction())[0].performClick()
        composeRule.onAllNodes(hasSetTextAction())[0].performTextInput("1234")
        composeRule.waitForIdle()
        assertEquals("1234", otp)
    }

    @Test
    fun rangeSlider_invertedInput_rendersWithoutCrash() {
        composeRule.setContent {
            Theme {
                RangeSlider(
                    value = 0.8f..0.2f,
                    onValueChange = {},
                    modifier = Modifier.testTag("range"),
                )
            }
        }
        composeRule.onNodeWithTag("range").assertIsDisplayed()
    }

    @Test
    fun snackbarHostState_serializesConcurrentShowsAndPinsSeverity() {
        val results = mutableListOf<SnackbarResult>()
        var stateRef: SnackbarHostState? = null
        composeRule.setContent {
            Theme {
                val state = rememberSnackbarHostState()
                stateRef = state
                LaunchedEffect(state) {
                    launch {
                        results += state.show(
                            message = "First",
                            actionLabel = "Undo",
                            duration = SnackbarDuration.INDEFINITE,
                            severity = SnackbarSeverity.ERROR,
                        )
                    }
                    launch {
                        results += state.show(
                            message = "Second",
                            duration = SnackbarDuration.INDEFINITE,
                            severity = SnackbarSeverity.INFO,
                        )
                    }
                }
                Box {
                    SnackbarHost(state = state)
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            stateRef?.currentSeverity == SnackbarSeverity.ERROR
        }
        composeRule.onNodeWithText("First").assertIsDisplayed()
        assertEquals(SnackbarSeverity.ERROR, stateRef!!.currentSeverity)

        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            results.size == 1 &&
                stateRef?.currentSeverity == SnackbarSeverity.INFO &&
                runCatching {
                    composeRule.onNodeWithText("Second").assertIsDisplayed()
                    true
                }.getOrDefault(false)
        }
        composeRule.onNodeWithText("Second").assertIsDisplayed()
        assertEquals(SnackbarSeverity.INFO, stateRef!!.currentSeverity)
        assertEquals(SnackbarResult.ACTION_PERFORMED, results[0])

        composeRule.runOnIdle { stateRef!!.dismissCurrent() }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            results.size == 2 && stateRef?.currentSeverity == SnackbarSeverity.DEFAULT
        }
        assertEquals(SnackbarResult.DISMISSED, results[1])
        assertTrue(stateRef!!.currentSeverity == SnackbarSeverity.DEFAULT)
    }
}
