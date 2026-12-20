package com.template.uikit.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.template.uikit.theme.Theme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Two-way state-sync contract for input components: external value changes
 * must repaint the internal component state, internal edits must report
 * out, and a rejecting parent must converge the UI back to its value.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class InputStateSyncTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setContent(content: @androidx.compose.runtime.Composable () -> Unit) {
        composeRule.setContent {
            Theme {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                ) { content() }
            }
        }
    }

    private fun waitUntilTextEquals(expected: String) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNode(hasSetTextAction()).assertTextEquals(expected)
                true
            }.getOrDefault(false)
        }
    }

    @Test
    fun textField_externalClear_restoresPlaceholder() {
        var value by mutableStateOf("abc")
        setContent {
            TextField(
                value = value,
                onValueChange = { value = it },
                label = "Name",
                placeholder = "Name hint",
            )
            Button(text = "Clear external", onClick = { value = "" })
        }
        composeRule.onNode(hasSetTextAction()).assertTextEquals("abc")
        composeRule.onNodeWithText("Clear external").performClick()
        waitUntilTextEquals("")
        composeRule.onNodeWithText("Name hint").assertIsDisplayed()
    }

    @Test
    fun searchField_externalQuery_setsTextAndShowsClear() {
        var query by mutableStateOf("")
        setContent {
            SearchField(
                query = query,
                onQueryChange = { query = it },
                placeholder = "Search surveys",
                clearContentDescription = "Clear search",
            )
            Button(text = "Set query", onClick = { query = "soil" })
        }
        composeRule.onNodeWithText("Search surveys").assertIsDisplayed()
        composeRule.onNodeWithText("Set query").performClick()
        waitUntilTextEquals("soil")
        composeRule.onNodeWithContentDescription("Clear search").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Clear search").performClick()
        composeRule.waitForIdle()
        assertEquals("", query)
        waitUntilTextEquals("")
    }

    @Test
    fun slider_externalValue_movesThumb() {
        var volume by mutableFloatStateOf(0.2f)
        setContent {
            Slider(
                value = volume,
                onValueChange = { volume = it },
                modifier = Modifier.testTag("slider_ext"),
            )
            Button(text = "Set 90", onClick = { volume = 0.9f })
        }
        composeRule.onNodeWithTag("slider_ext")
            .assertRangeInfoEquals(ProgressBarRangeInfo(0.2f, 0f..1f))
        composeRule.onNodeWithText("Set 90").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("slider_ext")
                    .assertRangeInfoEquals(ProgressBarRangeInfo(0.9f, 0f..1f))
                true
            }.getOrDefault(false)
        }
    }

    @Test
    fun slider_rejectingParent_thumbReturnsToValueAfterDrag() {
        // Parent never adopts drags: after release the thumb must converge
        // back to the authoritative value (drag-end resync), not stay put.
        var callbacks = 0
        setContent {
            Slider(
                value = 0.2f,
                onValueChange = { callbacks++ /* rejected */ },
                modifier = Modifier.testTag("slider_reject"),
            )
        }
        composeRule.onNodeWithTag("slider_reject").performTouchInput {
            down(center)
            moveTo(center.copy(x = right - 24f), 800L)
            up()
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("slider_reject")
                    .assertRangeInfoEquals(ProgressBarRangeInfo(0.2f, 0f..1f))
                true
            }.getOrDefault(false)
        }
        assertTrue("drag must reach onValueChange before resync", callbacks > 0)
    }

    @Test
    fun exposedDropdown_externalSelection_updatesAnchorText() {
        var selected by mutableIntStateOf(0)
        setContent {
            ExposedDropdownMenu(
                options = listOf("Deciduous", "Coniferous", "Riparian"),
                selectedIndex = selected,
                onSelect = { selected = it },
                label = "Vegetation",
                testTag = "veg_sync",
            )
            Button(text = "Select Riparian", onClick = { selected = 2 })
        }
        // Read-only anchor: plain text semantics (no SetText action).
        composeRule.onNodeWithText("Deciduous").assertIsDisplayed()
        composeRule.onNodeWithText("Select Riparian").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithText("Riparian").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
    }

    @Test
    fun dateField_externalValueChange_updatesTextAndClear() {
        var picked by mutableStateOf<Long?>(1_000L)
        setContent {
            DateField(
                valueMillis = picked,
                onValueChange = { picked = it },
                label = "Date",
                placeholder = "Pick date",
                formatValue = { "D-$it" },
                confirmLabel = "OK",
                clearLabel = "Clear date",
                showClearButton = true,
            )
            Button(text = "Set 2000", onClick = { picked = 2_000L })
        }
        composeRule.onNodeWithText("D-1000").assertIsDisplayed()
        composeRule.onNodeWithText("Set 2000").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithText("D-2000").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithContentDescription("Clear date").performClick()
        composeRule.waitForIdle()
        assertEquals(null, picked)
        composeRule.onNodeWithText("Pick date").assertIsDisplayed()
    }

    @Test
    fun switchCheckboxSegmented_externalChangesReflectSemantics() {
        var switched by mutableStateOf(false)
        var checked by mutableStateOf(true)
        var segment by mutableIntStateOf(0)
        setContent {
            Column {
                Switch(
                    checked = switched,
                    onCheckedChange = { switched = it },
                    modifier = Modifier.testTag("switch_sync"),
                )
                Checkbox(
                    checked = checked,
                    onCheckedChange = { checked = it },
                    modifier = Modifier.testTag("checkbox_sync"),
                )
                SegmentedButtons(
                    options = listOf("Day", "Week", "Month"),
                    selectedIndex = segment,
                    onSelect = { segment = it },
                )
                Button(
                    text = "Flip external",
                    onClick = {
                        switched = true
                        checked = false
                        segment = 2
                    },
                )
            }
        }
        composeRule.onNodeWithTag("switch_sync").assertIsOff()
        composeRule.onNodeWithTag("checkbox_sync").assertIsOn()
        composeRule.onNodeWithText("Day").assertIsSelected()
        composeRule.onNodeWithText("Flip external").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("switch_sync").assertIsOn()
        composeRule.onNodeWithTag("checkbox_sync").assertIsOff()
        composeRule.onNodeWithText("Month").assertIsSelected()
        composeRule.onNodeWithText("Day").assertIsNotSelected()
    }

    @Test
    fun filterChip_externalSelectionReflectsSemantics() {
        var selected by mutableStateOf(false)
        setContent {
            Column {
                FilterChip(
                    label = "Flora",
                    selected = selected,
                    onClick = { selected = !selected },
                    showCheckWhenSelected = false,
                )
                Button(text = "Select Flora", onClick = { selected = true })
            }
        }
        // Checkbox-role chips publish ToggleableState (what TalkBack
        // reads), not the Selected property.
        composeRule.onNodeWithText("Flora").assertIsOff()
        composeRule.onNodeWithText("Select Flora").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Flora").assertIsOn()
        assertTrue(selected)
    }

    @Test
    fun textAreaField_externalChange_updatesTextAndCounter() {
        var value by mutableStateOf("")
        setContent {
            TextAreaField(
                value = value,
                onValueChange = { value = it },
                maxLength = 280,
                label = "Notes",
            )
            Button(text = "Load note", onClick = { value = "hello" })
        }
        composeRule.onNodeWithText("Load note").performClick()
        waitUntilTextEquals("hello")
        composeRule.onNodeWithText("5/280").assertIsDisplayed()
    }
}
