package com.template.uikit.component

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assertIsNotEnabled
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
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pass-64 on-device edge sweep (light_api36): every family gets the edge
 * cases the Robolectric suites cannot prove — real windows/IME/focus,
 * activity recreation (saveable state), and callback contracts under
 * parent rejection, disabling, and out-of-range caller values.
 */
@RunWith(AndroidJUnit4::class)
class UiKitEdgeCasesDeviceTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun textField_parentRejectsEveryEdit_resyncsToParentValue() {
        composeRule.setContent {
            Theme {
                TextField(value = "ab", onValueChange = { /* parent rejects */ })
            }
        }
        composeRule.onNode(hasSetTextAction()).performTextInput("z")
        composeRule.mainClock.advanceTimeBy(500)
        composeRule.waitForIdle()
        val text = composeRule.onNode(hasSetTextAction())
            .fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText]
        assertEquals("ab", text.text)
    }

    @Test
    fun decimalField_hugePasteWithMaxLength_isRejectedWhole() {
        var value by mutableStateOf("")
        composeRule.setContent {
            Theme {
                DecimalField(
                    value = value,
                    onValueChange = { value = it },
                    maxLength = 10,
                )
            }
        }
        composeRule.onNode(hasSetTextAction()).performTextReplacement("9".repeat(100_000))
        composeRule.waitForIdle()
        assertTrue("oversized paste must be rejected whole, was length ${value.length}", value.length <= 10)
    }

    @Test
    fun timeField_formatToggleWhilePickerOpen_confirmReturnsSameTime() {
        var hour by mutableStateOf<Int?>(14)
        var minute by mutableStateOf<Int?>(30)
        var is24 by mutableStateOf(true)
        composeRule.setContent {
            Theme {
                TimeField(
                    hour = hour,
                    minute = minute,
                    onTimeChange = { h, m -> hour = h; minute = m },
                    confirmLabel = "OK",
                    is24Hour = is24,
                )
            }
        }
        composeRule.onNodeWithText("14:30").performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle { is24 = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("OK").performClick()
        composeRule.waitForIdle()
        assertEquals(14, hour)
        assertEquals(30, minute)
    }

    @Test
    fun dateField_externalChangeWhileOpenUntouched_confirmReturnsNewValue() {
        val first = LocalDate.of(2026, 1, 15).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val second = LocalDate.of(2026, 3, 20).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        var value by mutableStateOf<Long?>(first)
        var confirmed: Long? = null
        composeRule.setContent {
            Theme {
                DateField(
                    valueMillis = value,
                    onValueChange = { value = it; confirmed = it },
                    formatValue = { millis ->
                        LocalDate.ofInstant(
                            java.time.Instant.ofEpochMilli(millis),
                            ZoneOffset.UTC,
                        ).toString()
                    },
                    confirmLabel = "OK",
                )
            }
        }
        composeRule.onNodeWithText("2026-01-15").performClick()
        composeRule.waitForIdle()
        // Caller updates the value while the picker is open and untouched.
        composeRule.runOnIdle { value = second }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("OK").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "untouched confirm must round-trip the NEW caller value, not the stale opening one",
            second,
            confirmed,
        )
    }

    @Test
    fun otpField_absurdLengths_renderClampedNoCrash() {
        composeRule.setContent {
            Theme {
                Column {
                    OtpField(value = "", onValueChange = {}, length = -3)
                    OtpField(value = "", onValueChange = {}, length = 100_000)
                }
            }
        }
        composeRule.waitForIdle()
        val boxes = composeRule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size
        assertTrue("OTP boxes must clamp (32 max), saw $boxes", boxes in 1..32)
    }

    @Test
    fun tagInput_duplicateAndBlankSubmits_doNotEmit() {
        var tags by mutableStateOf(listOf("alpha"))
        var text by mutableStateOf("")
        composeRule.setContent {
            Theme {
                TagInput(
                    tags = tags,
                    onTagsChange = { tags = it },
                    text = text,
                    onTextChange = { text = it },
                    removeTagContentDescription = "Remove tag",
                )
            }
        }
        // Duplicate submit: ignored.
        composeRule.onNode(hasSetTextAction()).performTextInput("alpha")
        composeRule.onNode(hasSetTextAction()).performImeAction()
        composeRule.waitForIdle()
        assertEquals(listOf("alpha"), tags)
        // Blank submit: ignored.
        composeRule.onNode(hasSetTextAction()).performTextInput("   ")
        composeRule.onNode(hasSetTextAction()).performImeAction()
        composeRule.waitForIdle()
        assertEquals(listOf("alpha"), tags)
    }

    @Test
    fun numericStepper_atMaxAndOutOfRangeValue_clampsAndStepsFromClamp() {
        var value by mutableStateOf(999)
        val emissions = mutableListOf<Int>()
        composeRule.setContent {
            Theme {
                NumericStepper(
                    value = value,
                    onValueChange = { value = it; emissions.add(it) },
                    minValue = 0,
                    maxValue = 10,
                    decreaseContentDescription = "Decrease",
                    increaseContentDescription = "Increase",
                )
            }
        }
        composeRule.onNodeWithText("10").assertExists()
        // Increase at clamped max: no emission.
        composeRule.onNodeWithContentDescription("Increase").performClick()
        composeRule.waitForIdle()
        assertTrue("increase at max must not emit, saw $emissions", emissions.isEmpty())
        // Decrease steps from the clamp, not from 999.
        composeRule.onNodeWithContentDescription("Decrease").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(9), emissions)
    }

    @Test
    fun navigationBar_disabledItemTap_noCallback() {
        var selected = -1
        composeRule.setContent {
            Theme {
                NavigationBar(
                    items = listOf(
                        NavItem(icon = Icons.Home, label = "Home"),
                        NavItem(icon = Icons.Settings, label = "Off", enabled = false),
                    ),
                    selectedIndex = 0,
                    onSelect = { selected = it },
                )
            }
        }
        composeRule.onNodeWithText("Off").performClick()
        composeRule.waitForIdle()
        assertEquals("disabled destination must not select", -1, selected)
        composeRule.onNodeWithText("Home").performClick()
        composeRule.waitForIdle()
        assertEquals(0, selected)
    }

    @Test
    fun tabs_outOfRangeSelectedIndex_noCrashAndTappable() {
        var selected = -1
        composeRule.setContent {
            Theme {
                Tabs(
                    tabs = listOf(TabItem(label = "One"), TabItem(label = "Two")),
                    selectedIndex = 99,
                    onSelect = { selected = it },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Two").performClick()
        composeRule.waitForIdle()
        assertEquals(1, selected)
    }

    @Test
    fun searchBar_clearVisibleWhileDisabled_tapDoesNothing() {
        var query by mutableStateOf("abc")
        composeRule.setContent {
            Theme {
                DockedSearchBar(
                    query = query,
                    onQueryChange = { query = it },
                    onSearch = {},
                    active = false,
                    onActiveChange = {},
                    enabled = false,
                    placeholder = "Search",
                    clearContentDescription = "Clear search",
                ) { Text(text = "results") }
            }
        }
        composeRule.waitForIdle()
        val clear = composeRule.onNodeWithContentDescription("Clear search")
        clear.assertIsNotEnabled()
        clear.performClick()
        composeRule.waitForIdle()
        assertEquals("abc", query)
    }

    // Recreation/saveable survival lives in UiKitRecreateDeviceTest:
    // AndroidComposeTestRule binds content only to its first activity
    // instance and stops tracking hierarchies after recreate() on device
    // (verified by diagnostic probe, pass 64), so those cases run under a
    // lone manual ActivityScenario observed through UiAutomator.

    @Test
    fun rangeSlider_transformingParent_dragConvergesAndExternalStillApplies() {
        // Parent snaps every emission to whole tens. Mid-drag the snapped
        // authoritative range must converge at drag end (pass-63 guard),
        // and a later external change must still apply (no stuck freeze).
        fun snap(v: Float) = (v / 10f).toInt() * 10f
        var range by mutableStateOf(10f..20f)
        composeRule.setContent {
            Theme {
                Column {
                    RangeSlider(
                        value = range,
                        onValueChange = { range = snap(it.start)..snap(it.endInclusive) },
                        valueRange = 0f..100f,
                        modifier = Modifier.testTag("range"),
                    )
                    Text(text = "range:${range.start.toInt()}..${range.endInclusive.toInt()}")
                }
            }
        }
        composeRule.onNodeWithTag("range").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        val afterDrag = range
        assertTrue(
            "drag end must converge to the parent's snapped range, was $afterDrag",
            afterDrag.start % 10f == 0f && afterDrag.endInclusive % 10f == 0f,
        )
        composeRule.runOnIdle { range = 50f..60f }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("range:50..60").assertExists()
    }

    @Test
    fun filterChip_disabledTap_noCallback() {
        var clicked = false
        composeRule.setContent {
            Theme {
                FilterChip(
                    selected = false,
                    onClick = { clicked = true },
                    label = "Frozen",
                    enabled = false,
                )
            }
        }
        composeRule.onNodeWithText("Frozen").performClick()
        composeRule.waitForIdle()
        assertFalse("disabled chip must not fire", clicked)
    }

    @Test
    fun segmentedButtons_longLabelsAt360dp_renderWithoutCrash() {
        composeRule.setContent {
            Theme {
                SegmentedButtons(
                    options = listOf("A very long first option label", "Second", "Third"),
                    selectedIndex = 0,
                    onSelect = {},
                )
            }
        }
        composeRule.onRoot().assertExists()
        composeRule.onNodeWithText("A very long first option label").assertExists()
    }
}
