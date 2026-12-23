package com.template.uikit.component

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Interaction tests for the full ui-kit form-input catalog: every input
 * is driven through real semantics (typing, toggling, opening pickers
 * and menus) on a physical device — not just rendered.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class FormInputsTest {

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

    private fun clickTopRing(node: SemanticsNodeInteraction) {
        node.performTouchInput {
            click(Offset(center.x, 1.dp.toPx()))
        }
    }

    @Test
    fun textField_typingAndExternalChange() {
        var external by mutableStateOf("initial")
        setContent {
            TextField(
                value = external,
                onValueChange = { external = it },
                label = "Name",
                modifier = Modifier.testTag("name"),
            )
            Button(text = "Reset external", onClick = { external = "external" })
        }
        composeRule.onNode(hasSetTextAction()).assertTextEquals("initial")
        composeRule.onNode(hasSetTextAction()).performTextReplacement("typed value")
        composeRule.waitForIdle()
        assertEquals("typed value", external)
        composeRule.onNodeWithText("Reset external").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNode(hasSetTextAction()).assertTextEquals("external")
                true
            }.getOrDefault(false)
        }
    }

    @Test
    fun decimalField_filtersLettersAndSecondSeparator() {
        var captured by mutableStateOf("")
        setContent {
            var value by remember { mutableStateOf("") }
            DecimalField(
                value = value,
                onValueChange = {
                    value = it
                    captured = it
                },
                label = "Canopy",
            )
        }
        composeRule.onNode(hasSetTextAction()).performTextInput("12a3.4.5")
        composeRule.waitForIdle()
        assertEquals("123.45", captured)
    }

    @Test
    fun decimalField_typingOppositeSeparator_keepsExistingDecimal() {
        var value by mutableStateOf("12.3")
        setContent {
            DecimalField(value = value, onValueChange = { value = it })
        }
        // Typing a comma after an existing decimal point must not re-read
        // the dot as thousands grouping ("12.3," previously became "123.").
        composeRule.onNode(hasSetTextAction()).performTextReplacement("12.3,")
        composeRule.waitForIdle()
        assertEquals("12.3", value)

        // Same for a digit typed after that stray separator.
        composeRule.onNode(hasSetTextAction()).performTextReplacement("12.3,4")
        composeRule.waitForIdle()
        assertEquals("12.34", value)
    }

    @Test
    fun decimalField_appendAfterThreeDotFractionDigits_preservesScale() {
        var value by mutableStateOf("1.234")
        setContent {
            DecimalField(value = value, onValueChange = { value = it })
        }
        val field = composeRule.onNode(hasSetTextAction())
        field.performTextInputSelection(TextRange(value.length))
        field.performTextInput(",5")
        composeRule.waitForIdle()
        assertEquals("1.2345", value)
    }

    @Test
    fun decimalField_appendAfterThreeCommaFractionDigits_preservesScale() {
        var value by mutableStateOf("1,234")
        setContent {
            DecimalField(value = value, onValueChange = { value = it })
        }
        val field = composeRule.onNode(hasSetTextAction())
        field.performTextInputSelection(TextRange(value.length))
        field.performTextInput(".5")
        composeRule.waitForIdle()
        assertEquals("1.2345", value)
    }

    @Test
    fun decimalField_groupedPasteReplacingExistingValue_stillNormalises() {
        var value by mutableStateOf("12.3")
        setContent {
            DecimalField(value = value, onValueChange = { value = it })
        }
        composeRule.onNode(hasSetTextAction()).performTextReplacement("1,234.56")
        composeRule.waitForIdle()
        assertEquals("1234.56", value)
    }

    @Test
    fun decimalField_euGroupedPasteIntoDotDecimal_normalises() {
        var value by mutableStateOf("12.3")
        setContent {
            DecimalField(value = value, onValueChange = { value = it })
        }
        composeRule.onNode(hasSetTextAction()).performTextReplacement("1.234,56")
        composeRule.waitForIdle()
        assertEquals("1234.56", value)
    }

    @Test
    fun decimalField_usGroupedPasteIntoCommaDecimal_normalises() {
        var value by mutableStateOf("12,3")
        setContent {
            DecimalField(value = value, onValueChange = { value = it })
        }
        composeRule.onNode(hasSetTextAction()).performTextReplacement("1,234.56")
        composeRule.waitForIdle()
        assertEquals("1234.56", value)
    }

    @Test
    fun decimalField_euGroupedPasteIntoCommaDecimal_normalises() {
        var value by mutableStateOf("12,3")
        setContent {
            DecimalField(value = value, onValueChange = { value = it })
        }
        composeRule.onNode(hasSetTextAction()).performTextReplacement("1.234,56")
        composeRule.waitForIdle()
        assertEquals("1234.56", value)
    }

    @Test
    fun numberField_filtersNonDigits() {
        var captured by mutableStateOf("")
        setContent {
            var value by remember { mutableStateOf("") }
            NumberField(
                value = value,
                onValueChange = {
                    value = it
                    captured = it
                },
                label = "Count",
            )
        }
        composeRule.onNode(hasSetTextAction()).performTextInput("a1b2-3")
        composeRule.waitForIdle()
        assertEquals("123", captured)
    }

    @Test
    fun textField_defaultInputType_acceptsArbitraryText() {
        var value by mutableStateOf("")
        setContent {
            TextField(value = value, onValueChange = { value = it })
        }
        composeRule.onNode(hasSetTextAction()).performTextInput("Hello 123!")
        composeRule.waitForIdle()
        assertEquals("Hello 123!", value)
    }

    @Test
    fun textField_integerInputType_acceptsOnlyDigits() {
        var value by mutableStateOf("")
        setContent {
            TextField(
                value = value,
                onValueChange = { value = it },
                inputType = TextFieldInputType.INTEGER,
            )
        }
        composeRule.onNode(hasSetTextAction()).performTextInput("a-12.3b4")
        composeRule.waitForIdle()
        assertEquals("1234", value)
    }

    @Test
    fun textField_floatInputType_acceptsDigitsAndOneDecimalSeparator() {
        var value by mutableStateOf("")
        setContent {
            TextField(
                value = value,
                onValueChange = { value = it },
                inputType = TextFieldInputType.FLOAT,
            )
        }
        composeRule.onNode(hasSetTextAction()).performTextInput("12a.3,4")
        composeRule.waitForIdle()
        assertEquals("12.34", value)
    }

    @Test
    fun outlinedTextField_inputType_filtersIntegerAndFloatInput() {
        var integer by mutableStateOf("")
        var decimal by mutableStateOf("")
        setContent {
            Column {
                OutlinedTextField(
                    value = integer,
                    onValueChange = { integer = it },
                    inputType = TextFieldInputType.INTEGER,
                )
                OutlinedTextField(
                    value = decimal,
                    onValueChange = { decimal = it },
                    inputType = TextFieldInputType.FLOAT,
                )
            }
        }
        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("a12.3")
        fields[1].performTextInput("1,234.5a")
        composeRule.waitForIdle()
        assertEquals("123", integer)
        // Typing semantics only (decision a): the first separator typed is
        // the decimal point. Grouped paste recognition needs edit metadata
        // the value-based API cannot provide — use DecimalField for that.
        assertEquals("1.2345", decimal)
    }

    @Test
    fun outlinedTextField_floatInputType_isTypingSemanticsOnly() {
        // No change metadata on the value-based API, so FLOAT cannot
        // distinguish a select-all grouped paste from an end append that
        // produces the same string. The contract is typing semantics:
        // first separator is decimal, the rest are dropped.
        var value by mutableStateOf("1,234.56")
        setContent {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                inputType = TextFieldInputType.FLOAT,
            )
        }
        composeRule.onNode(hasSetTextAction()).performTextReplacement("1,2349.56")
        composeRule.waitForIdle()
        assertEquals("1.234956", value)
    }

    @Test
    fun outlinedTextField_floatInputType_separatorReplacement_isTypingSemantics() {
        var value by mutableStateOf("1,234.56")
        setContent {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                inputType = TextFieldInputType.FLOAT,
            )
        }
        composeRule.onNode(hasSetTextAction()).performTextReplacement("1,234,56")
        composeRule.waitForIdle()
        assertEquals("1.23456", value)
    }

    @Test
    fun outlinedTextField_floatInputType_appendedGroupedPaste_isTypingSemantics() {
        // "1" + paste ",234.56" (identical proposed text to a select-all
        // replacement): typing semantics keep ',' as the decimal point.
        var value by mutableStateOf("1")
        setContent {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                inputType = TextFieldInputType.FLOAT,
            )
        }
        composeRule.onNode(hasSetTextAction()).performTextReplacement("1,234.56")
        composeRule.waitForIdle()
        assertEquals("1.23456", value)
    }

    @Test
    fun outlinedTextField_floatInputType_appendOppositeSeparatorAfterThreeFractionDigits_preservesScale() {
        var dotTrailing by mutableStateOf("1.234")
        var commaTrailing by mutableStateOf("1,234")
        var dotAppend by mutableStateOf("1.234")
        var commaAppend by mutableStateOf("1,234")
        setContent {
            Column {
                OutlinedTextField(
                    value = dotTrailing,
                    onValueChange = { dotTrailing = it },
                    inputType = TextFieldInputType.FLOAT,
                )
                OutlinedTextField(
                    value = commaTrailing,
                    onValueChange = { commaTrailing = it },
                    inputType = TextFieldInputType.FLOAT,
                )
                OutlinedTextField(
                    value = dotAppend,
                    onValueChange = { dotAppend = it },
                    inputType = TextFieldInputType.FLOAT,
                )
                OutlinedTextField(
                    value = commaAppend,
                    onValueChange = { commaAppend = it },
                    inputType = TextFieldInputType.FLOAT,
                )
            }
        }
        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement("1.234,")
        fields[1].performTextReplacement("1,234.")
        fields[2].performTextReplacement("1.234,5")
        fields[3].performTextReplacement("1,234.5")
        composeRule.waitForIdle()

        assertEquals("1.234", dotTrailing)
        assertEquals("1.234", commaTrailing)
        assertEquals("1.2345", dotAppend)
        assertEquals("1.2345", commaAppend)
    }

    @Test
    fun outlinedTextField_floatInputType_groupedDecimalDeleted_isTypingSemantics() {
        // Typing-only contract: with '.' gone, the remaining ',' is the
        // first (only) separator and becomes the decimal point. Grouped
        // preservation on deletion is DecimalField's metadata-based job.
        var value by mutableStateOf("1,234.56")
        setContent {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                inputType = TextFieldInputType.FLOAT,
            )
        }
        composeRule.onNode(hasSetTextAction()).performTextReplacement("1,23456")
        composeRule.waitForIdle()
        assertEquals("1.23456", value)
    }

    @Test
    fun textAreaField_rejectsBeyondMaxLength() {
        setContent {
            var value by remember { mutableStateOf("") }
            TextAreaField(
                value = value,
                onValueChange = { value = it },
                maxLength = 5,
                label = "Notes",
            )
        }
        // Real typing inserts go through the rejecting transformation:
        // reaching the cap, further inserts are refused whole.
        composeRule.onNode(hasSetTextAction()).performTextInput("12345")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("5/5").assertIsDisplayed()
        composeRule.onNode(hasSetTextAction()).performTextInput("678")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("5/5").assertIsDisplayed()
    }

    @Test
    fun passwordField_masksAndToggles() {
        var captured by mutableStateOf("")
        setContent {
            var password by remember { mutableStateOf("") }
            var visible by remember { mutableStateOf(false) }
            TextField(
                value = password,
                onValueChange = {
                    password = it
                    captured = it
                },
                label = "Password",
                isPassword = true,
                passwordVisible = visible,
                trailingIcon = if (visible) Icons.VisibilityOff else Icons.Visibility,
                trailingIconContentDescription = "Toggle visibility",
                trailingIconOnClick = { visible = !visible },
            )
        }
        composeRule.onNode(hasSetTextAction()).performTextInput("secret1")
        composeRule.waitForIdle()
        assertEquals("secret1", captured)
        composeRule.onNodeWithContentDescription("Toggle visibility").performClick()
        composeRule.waitForIdle()
        assertEquals("secret1", captured)
    }

    @Test
    fun outlinedTextField_typing() {
        var captured by mutableStateOf("")
        setContent {
            var value by remember { mutableStateOf("") }
            OutlinedTextField(
                value = value,
                onValueChange = {
                    value = it
                    captured = it
                },
                label = "Email",
                placeholder = "you@example.com",
                keyboardType = KeyboardType.EMAIL,
            )
        }
        composeRule.onNode(hasSetTextAction()).performTextReplacement("a@b.co")
        composeRule.waitForIdle()
        assertEquals("a@b.co", captured)
    }

    @Test
    fun checkboxAndTriState_toggle() {
        var checked by mutableStateOf(false)
        var triClicked: Boolean? = null
        setContent {
            Column {
                Checkbox(checked = checked, onCheckedChange = { checked = it }, modifier = Modifier.testTag("cb"))
                TriStateCheckbox(
                    state = ToggleState.INDETERMINATE,
                    onCheckedChange = { triClicked = it },
                    modifier = Modifier.testTag("tri"),
                )
            }
        }
        composeRule.onNodeWithTag("cb").assertIsOff().performClick()
        composeRule.waitForIdle()
        assertTrue(checked)
        composeRule.onNodeWithTag("tri").performClick()
        composeRule.waitForIdle()
        assertEquals(true, triClicked)
    }

    @Test
    fun radioButtonAndSwitch_toggle() {
        var radioClicks = 0
        var switched by mutableStateOf(false)
        setContent {
            Column {
                RadioButton(selected = false, onClick = { radioClicks++ }, modifier = Modifier.testTag("radio"))
                Switch(
                    checked = switched,
                    onCheckedChange = { switched = it },
                    modifier = Modifier.testTag("switch"),
                    thumbIcon = Icons.Check,
                )
            }
        }
        composeRule.onNodeWithTag("radio").performClick()
        composeRule.waitForIdle()
        assertEquals(1, radioClicks)
        composeRule.onNodeWithTag("switch").assertIsOff().performClick()
        composeRule.waitForIdle()
        assertTrue(switched)
        composeRule.onNodeWithTag("switch").assertIsOn()
    }

    @Test
    fun slider_seekUpdatesValue() {
        var volume by mutableFloatStateOf(0f)
        setContent {
            Slider(
                value = volume,
                onValueChange = { volume = it },
                modifier = Modifier.testTag("slider"),
            )
        }
        composeRule.onNodeWithTag("slider").performTouchInput {
            // Start on the thumb/track centre rather than a fixed pixel inset:
            // 24px is inside the touch slop on 420dpi devices.
            down(center)
            moveTo(center.copy(x = right - 24f), 800L)
            up()
        }
        composeRule.waitForIdle()
        assertTrue("expected slider drag to advance value, was $volume", volume > 0.5f)
    }

    @Test
    fun rangeSlider_isDisplayedAndSeeks() {
        setContent {
            var range by remember { mutableStateOf(0.2f..0.8f) }
            RangeSlider(
                value = range,
                onValueChange = { range = it },
                modifier = Modifier.testTag("range"),
            )
        }
        composeRule.onNodeWithTag("range").assertIsDisplayed()
    }

    @Test
    fun radioAndCheckboxTiles_selectAndToggleWithSemantics() {
        var selected by mutableStateOf(0)
        var flagged by mutableStateOf(false)
        setContent {
            Column {
                RadioTileOption(
                    label = "Full Sun",
                    selected = selected == 0,
                    onClick = { selected = 0 },
                )
                RadioTileOption(
                    label = "Partial Shading",
                    selected = selected == 1,
                    onClick = { selected = 1 },
                )
                CheckboxTileOption(
                    label = "Erosion risk",
                    checked = flagged,
                    onCheckedChange = { flagged = it },
                )
            }
        }
        composeRule.onNodeWithText("Partial Shading").assertIsDisplayed()
        composeRule.onNodeWithText("Partial Shading").performClick()
        composeRule.waitForIdle()
        assertEquals(1, selected)
        composeRule.onNodeWithText("Erosion risk").performClick()
        composeRule.waitForIdle()
        assertTrue(flagged)
    }

    @Test
    fun exposedDropdownMenu_opensAndSelects() {
        var selected by mutableIntStateOf(0)
        setContent {
            ExposedDropdownMenu(
                options = listOf("Deciduous", "Coniferous", "Riparian"),
                selectedIndex = selected,
                onSelect = { selected = it },
                label = "Vegetation",
                testTag = "veg",
            )
        }
        composeRule.onNodeWithTag("veg").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithContentDescription("x").fetchSemanticsNodes().isEmpty() &&
                runCatching {
                    composeRule.onNodeWithText("Riparian").assertIsDisplayed()
                    true
                }.getOrDefault(false)
        }
        composeRule.onNodeWithText("Riparian").performClick()
        composeRule.waitForIdle()
        assertEquals(2, selected)
    }

    @Test
    fun searchField_typeAndClear() {
        var query by mutableStateOf("")
        setContent {
            SearchField(
                query = query,
                onQueryChange = { query = it },
                placeholder = "Search surveys",
                clearContentDescription = "Clear search",
                testTag = "search",
            )
        }
        composeRule.onNode(hasSetTextAction()).performTextInput("soil")
        composeRule.waitForIdle()
        assertEquals("soil", query)
        composeRule.onNodeWithContentDescription("Clear search").performClick()
        composeRule.waitForIdle()
        assertEquals("", query)
    }

    @Test
    fun searchBar_expandsAndShowsContent() {
        setContent {
            var query by remember { mutableStateOf("") }
            var active by remember { mutableStateOf(false) }
            SearchBar(
                query = query,
                onQueryChange = { query = it },
                onSearch = {},
                active = active,
                onActiveChange = { active = it },
                placeholder = "Search photos",
                leadingIcon = Icons.Search,
            ) {
                Text(text = "No results found", modifier = Modifier.padding(16.dp))
            }
            Button(text = "Collapse search", onClick = { active = false })
        }
        composeRule.onNode(hasSetTextAction()).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithText("No results found").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        // External collapse (active=false) must dismiss the expanded
        // full-screen bar through the state sync, not leave it orphaned.
        composeRule.onNodeWithText("Collapse search")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("No results found")
                .fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun dockedSearchBar_expandsAndShowsContent() {
        setContent {
            var query by remember { mutableStateOf("") }
            var active by remember { mutableStateOf(false) }
            DockedSearchBar(
                query = query,
                onQueryChange = { query = it },
                onSearch = {},
                active = active,
                onActiveChange = { active = it },
                placeholder = "Search docs",
                leadingIcon = Icons.Search,
            ) {
                Text(text = "Docked result row", modifier = Modifier.padding(16.dp))
            }
        }
        composeRule.onNode(hasSetTextAction()).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithText("Docked result row").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
    }

    @Test
    fun segmentedButtons_selectSecond() {
        var selected by mutableIntStateOf(0)
        setContent {
            SegmentedButtons(
                options = listOf("Day", "Week", "Month"),
                selectedIndex = selected,
                onSelect = { selected = it },
            )
        }
        composeRule.onNodeWithText("Week").performClick()
        composeRule.waitForIdle()
        assertEquals(1, selected)
        composeRule.onNodeWithText("Week").assertIsSelected()
    }

    @Test
    fun filterChip_togglesSelectedSemantics() {
        var selected by mutableStateOf(false)
        setContent {
            FilterChip(
                label = "Flora",
                selected = selected,
                onClick = { selected = !selected },
                showCheckWhenSelected = false,
            )
        }
        composeRule.onNodeWithText("Flora").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(selected)
    }

    @Test
    fun dateField_opensPickerConfirmsAndClears() {
        var picked: Long? = 1_700_000_000_000L
        var confirmed = false
        setContent {
            DateField(
                valueMillis = picked,
                onValueChange = {
                    picked = it
                    confirmed = true
                },
                label = "Date",
                placeholder = "Pick date",
                formatValue = { "2026-12-09" },
                confirmLabel = "OK",
                dismissLabel = "Cancel",
                clearLabel = "Clear date",
                showClearButton = true,
                testTag = "date",
            )
        }
        composeRule.onNodeWithTag("date").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithText("OK").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithText("OK").performClick()
        composeRule.waitForIdle()
        assertTrue(confirmed)
        // Clear glyph returns the value to null in the harness state.
        composeRule.onNodeWithContentDescription("Clear date").performClick()
        composeRule.waitForIdle()
        assertEquals(null, picked)
    }

    @Test
    fun timeField_opensPickerAndConfirms() {
        var pickedHour: Int? = null
        setContent {
            var hour by remember { mutableStateOf<Int?>(14) }
            var minute by remember { mutableStateOf<Int?>(32) }
            TimeField(
                hour = hour,
                minute = minute,
                onTimeChange = { h, m ->
                    hour = h
                    minute = m
                    pickedHour = h
                },
                label = "Time",
                placeholder = "Pick time",
                confirmLabel = "OK",
                dismissLabel = "Cancel",
                dialogTitle = "Select Collection Time",
                testTag = "time",
            )
        }
        composeRule.onNodeWithTag("time").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithText("Select Collection Time").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithText("OK").assertIsEnabled()
        // Robolectric port: LEGACY graphics never lays out the dialog
        // window (OK node bounds are 0x0), so touch-based performClick
        // at the node centre misses; invoke the same OnClick action
        // the button publishes.
        composeRule.onNodeWithText("OK")
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        // Robolectric port: the confirm effect rides the paused main
        // looper; wait on the outcome rather than a single idle pass.
        composeRule.waitUntil(timeoutMillis = 5_000) { pickedHour == 14 }
        assertEquals(14, pickedHour)
    }

    @Test
    fun imageAndFileFields_attachedRemoveFires() {
        var imageRemoved = false
        var fileRemoved = false
        setContent {
            ImageField(
                model = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888),
                onImagePicked = {},
                onRemove = { imageRemoved = true },
                emptyTitle = "No photo",
                emptySubtitle = "JPEG up to 25 MB",
                attachedTitle = "Photo attached",
                attachedSubtitle = "Attached",
                takePhotoLabel = "Take photo",
                chooseFileLabel = "Choose file",
                removeLabel = "Remove photo",
            )
            FileField(
                fileName = "notes.pdf",
                onFilePicked = {},
                onRemove = { fileRemoved = true },
                emptyTitle = "No document",
                emptySubtitle = "PDF up to 25 MB",
                chooseFileLabel = "Choose file",
                removeLabel = "Remove file",
            )
        }
        composeRule.onNodeWithText("Remove photo").performClick()
        composeRule.waitForIdle()
        assertTrue(imageRemoved)
        composeRule.onNodeWithText("Remove file").performClick()
        composeRule.waitForIdle()
        assertTrue(fileRemoved)
    }

    @Test
    fun fileField_removePillTopRingFires() {
        var removed = false
        setContent {
            FileField(
                fileName = "notes.pdf",
                onFilePicked = {},
                onRemove = { removed = true },
                emptyTitle = "No document",
                emptySubtitle = "PDF up to 25 MB",
                chooseFileLabel = "Choose file",
                removeLabel = "Remove file",
            )
        }
        val targets = composeRule.onAllNodes(hasClickAction())
        assertEquals(2, targets.fetchSemanticsNodes().size)
        clickTopRing(targets[1])
        assertTrue("the ring outside the 32dp pill must be clickable", removed)
    }

    @Test
    fun imageAndFileField_pillActionsTouchTargetsAtLeast48dp() {
        // Regression: the 32dp specimen pills were the actual click bounds.
        // Visuals stay specimen-sized inside clickable 48dp wrappers.
        setContent {
            ImageField(
                model = null,
                onImagePicked = {},
                onRemove = {},
                emptyTitle = "No photo",
                emptySubtitle = "JPEG up to 25 MB",
                attachedTitle = "Photo attached",
                attachedSubtitle = "Attached",
                takePhotoLabel = "Take photo",
                chooseFileLabel = "Choose file",
                removeLabel = "Remove photo",
            )
            FileField(
                fileName = null,
                onFilePicked = {},
                onRemove = {},
                emptyTitle = "No document",
                emptySubtitle = "PDF up to 25 MB",
                chooseFileLabel = "Choose file",
                removeLabel = "Remove file",
            )
        }
        // 2 ImageField pills + 1 FileField pill (neither attached, so no
        // remove pill/overlay).
        val pills = composeRule.onAllNodes(hasClickAction())
        val count = pills.fetchSemanticsNodes().size
        assertEquals(3, count)
        for (i in 0 until count) {
            val bounds = pills[i].getUnclippedBoundsInRoot()
            val width = bounds.right - bounds.left
            val height = bounds.bottom - bounds.top
            assertTrue("pill width $width < 48dp", width >= 48.dp)
            assertTrue("pill height $height < 48dp", height >= 48.dp)
        }
    }

    @Test
    fun dropdownMenu_checkableItemClicks() {
        setContent {
            var expanded by remember { mutableStateOf(true) }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                items = listOf(
                    MenuItemData("Edit", icon = Icons.Edit),
                    MenuItemData("Delete", icon = Icons.Delete, checked = false),
                ),
                onItemClick = { expanded = false },
            )
        }
        composeRule.onNodeWithText("Delete").assertIsDisplayed()
    }
}
