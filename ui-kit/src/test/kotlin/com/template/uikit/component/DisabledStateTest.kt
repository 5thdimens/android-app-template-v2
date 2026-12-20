package com.template.uikit.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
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
 * Disabled-state matrix for the ui-kit catalog (pass 14): every
 * interactive component must (a) not be clickable/ editable while
 * disabled, (b) publish disabled semantics, and (c) collapse any open
 * popup/dialog when disabled flips mid-flight. Zero `enabled=false`
 * cases existed in the previous suites.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class DisabledStateTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** Matches the inner text-field node carrying [text] as editable text. */
    private fun hasEditableTextValue(text: String) = SemanticsMatcher.expectValue(
        SemanticsProperties.EditableText,
        androidx.compose.ui.text.AnnotatedString(text),
    )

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

    @Test
    fun textField_disabled_fieldAndTrailingToggleAreNotClickable() {
        var toggles = 0
        setContent {
            TextField(
                value = "secret",
                onValueChange = {},
                label = "Password",
                enabled = false,
                isPassword = true,
                passwordVisible = false,
                trailingIcon = Icons.Visibility,
                trailingIconContentDescription = "Toggle visibility",
                trailingIconOnClick = { toggles++ },
                modifier = Modifier.testTag("pw"),
            )
        }
        // The tag sits on the field-shell container; disabled semantics
        // live on the inner editable node.
        composeRule.onNode(hasEditableTextValue("secret")).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Toggle visibility").assertIsNotEnabled()
        runCatching {
            composeRule.onNodeWithContentDescription("Toggle visibility").performClick()
        }
        composeRule.waitForIdle()
        assertEquals(0, toggles)
    }

    @Test
    fun textField_rejectedEdit_resyncsToParentValue() {
        // Parent never adopts edits: the field must not diverge from the
        // authoritative value (pass-13 adapter left it showing rejected text).
        setContent {
            TextField(
                value = "ab",
                onValueChange = { /* reject everything */ },
                label = "Code",
            )
        }
        composeRule.onNode(hasSetTextAction()).performTextInput("X")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNode(hasSetTextAction()).assertTextEquals("ab")
                true
            }.getOrDefault(false)
        }
    }

    @Test
    fun searchField_disabled_isNotEditableAndClearIsDisabled() {
        var query by mutableStateOf("soil")
        setContent {
            SearchField(
                query = query,
                onQueryChange = { query = it },
                enabled = false,
                placeholder = "Search",
                clearContentDescription = "Clear search",
                testTag = "search",
            )
        }
        composeRule.onNode(hasEditableTextValue("soil")).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Clear search").assertIsNotEnabled()
        runCatching { composeRule.onNode(hasSetTextAction()).performTextInput("x") }
        composeRule.waitForIdle()
        assertEquals("soil", query)
    }

    @Test
    fun exposedDropdown_disablingWhileOpen_collapsesMenu() {
        var enabled by mutableStateOf(true)
        setContent {
            Column {
                ExposedDropdownMenu(
                    options = listOf("Deciduous", "Coniferous", "Riparian"),
                    selectedIndex = 0,
                    onSelect = {},
                    enabled = enabled,
                    label = "Vegetation",
                    testTag = "veg",
                )
                Button(text = "Disable menu", onClick = { enabled = false })
            }
        }
        composeRule.onNodeWithTag("veg").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithText("Riparian").assertExists()
                true
            }.getOrDefault(false)
        }
        // Semantics click (not touch): a touch outside the popup would
        // dismiss it anyway and mask the disable-collapse behavior.
        composeRule.onNodeWithText("Disable menu")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Riparian").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNode(hasEditableTextValue("Deciduous")).assertIsNotEnabled()
    }

    @Test
    fun exposedDropdown_disabled_doesNotExpand() {
        setContent {
            ExposedDropdownMenu(
                options = listOf("Deciduous", "Coniferous", "Riparian"),
                selectedIndex = 0,
                onSelect = {},
                enabled = false,
                label = "Vegetation",
                testTag = "veg",
            )
        }
        composeRule.onNode(hasEditableTextValue("Deciduous")).assertIsNotEnabled()
        runCatching { composeRule.onNodeWithTag("veg").performClick() }
        composeRule.waitForIdle()
        assertTrue(
            composeRule.onAllNodesWithText("Riparian").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun dateField_disabled_noPickerOpenerAndAutoClose() {
        var enabled by mutableStateOf(true)
        setContent {
            Column {
                DateField(
                    valueMillis = 1_700_000_000_000L,
                    onValueChange = {},
                    enabled = enabled,
                    label = "Date",
                    formatValue = { "2026-12-09" },
                    confirmLabel = "OK",
                    testTag = "date",
                )
                Button(text = "Disable date", onClick = { enabled = false })
            }
        }
        composeRule.onNodeWithTag("date").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithText("OK").assertExists()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithText("Disable date")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("OK").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun circleIconButton_disabled_doesNotFire() {
        var clicks = 0
        setContent {
            CircleIconButton(
                onClick = { clicks++ },
                icon = Icons.Search,
                contentDescription = "Search",
                enabled = false,
                testTag = "disc",
            )
        }
        composeRule.onNodeWithTag("disc").assertIsNotEnabled()
        runCatching { composeRule.onNodeWithTag("disc").performClick() }
        composeRule.waitForIdle()
        assertEquals(0, clicks)
    }

    @Test
    fun filterChipCustomBranch_disabled_doesNotToggle() {
        var selected by mutableStateOf(true)
        setContent {
            FilterChip(
                label = "Flora",
                selected = selected,
                onClick = { selected = !selected },
                enabled = false,
                showCheckWhenSelected = false,
            )
        }
        // clickable(role) merges descendants: the text node IS the chip node.
        composeRule.onNodeWithText("Flora").assertIsNotEnabled()
        runCatching { composeRule.onNodeWithText("Flora").performClick() }
        composeRule.waitForIdle()
        assertTrue(selected)
    }

    @Test
    fun radioTile_disabled_doesNotFire() {
        var clicks = 0
        setContent {
            RadioTileOption(
                label = "Full Sun",
                selected = false,
                onClick = { clicks++ },
                enabled = false,
            )
        }
        composeRule.onNodeWithText("Full Sun").assertIsNotEnabled()
        runCatching { composeRule.onNodeWithText("Full Sun").performClick() }
        composeRule.waitForIdle()
        assertEquals(0, clicks)
    }

    @Test
    fun floatingActionButton_disabled_doesNotFire() {
        var clicks = 0
        setContent {
            FloatingActionButton(
                onClick = { clicks++ },
                icon = Icons.Add,
                contentDescription = "Add item",
                enabled = false,
                modifier = Modifier.testTag("fab"),
            )
        }
        composeRule.onNodeWithTag("fab").assertIsNotEnabled()
        runCatching { composeRule.onNodeWithTag("fab").performClick() }
        composeRule.waitForIdle()
        assertEquals(0, clicks)
    }

    @Test
    fun extendedFloatingActionButton_disabled_doesNotFire() {
        var clicks = 0
        setContent {
            ExtendedFloatingActionButton(
                text = "Compose",
                onClick = { clicks++ },
                enabled = false,
                icon = Icons.Add,
                iconContentDescription = "Add",
                modifier = Modifier.testTag("extfab"),
            )
        }
        composeRule.onNodeWithTag("extfab").assertIsNotEnabled()
        runCatching { composeRule.onNodeWithTag("extfab").performClick() }
        composeRule.waitForIdle()
        assertEquals(0, clicks)
    }

    @Test
    fun confirmDialog_confirmDisabled_doesNotFire() {
        var confirms = 0
        setContent {
            ConfirmDialog(
                title = "Delete photo?",
                message = "This cannot be undone.",
                confirmLabel = "Delete",
                onConfirm = { confirms++ },
                onDismiss = {},
                confirmEnabled = false,
            )
        }
        composeRule.onNodeWithText("Delete").assertIsNotEnabled()
        runCatching { composeRule.onNodeWithText("Delete").performClick() }
        composeRule.waitForIdle()
        assertEquals(0, confirms)
    }

    @Test
    fun card_disabled_clickableAndPlainPaths() {
        var clicks = 0
        setContent {
            Card(
                onClick = { clicks++ },
                onClickLabel = "Open photo",
                enabled = false,
                modifier = Modifier.testTag("clickableCard"),
            ) {
                Text(text = "Photo one", modifier = Modifier.padding(12.dp))
            }
            Card(
                enabled = false,
                modifier = Modifier.testTag("plainCard"),
            ) {
                Text(text = "Static", modifier = Modifier.padding(12.dp))
            }
        }
        composeRule.onNodeWithTag("clickableCard").assertIsNotEnabled()
        composeRule.onNodeWithTag("plainCard").assertIsNotEnabled()
        runCatching { composeRule.onNodeWithTag("clickableCard").performClick() }
        composeRule.waitForIdle()
        assertEquals(0, clicks)
    }

    @Test
    fun navigationBar_selectedSemanticsAndDisabledItem() {
        var selected by mutableIntStateOf(0)
        setContent {
            NavigationBar(
                items = listOf(
                    NavItem(icon = Icons.Home, label = "Home"),
                    NavItem(icon = Icons.Search, label = "Search", enabled = false),
                ),
                selectedIndex = selected,
                onSelect = { selected = it },
            )
        }
        // selectable merges descendants: the text node IS the tab node,
        // carrying the selected/disabled semantics (not just color).
        composeRule.onNodeWithText("Home").assertIsSelected()
        composeRule.onNodeWithText("Search").assertIsNotEnabled()
        runCatching { composeRule.onNodeWithText("Search").performClick() }
        composeRule.waitForIdle()
        assertEquals(0, selected)
    }

    @Test
    fun listItem_disabled_publishesDisabledSemantics() {
        setContent {
            ListItem(
                headline = "Archived survey",
                supporting = "Read only",
                enabled = false,
                modifier = Modifier.testTag("row"),
            )
        }
        composeRule.onNodeWithTag("row").assertIsNotEnabled()
    }

    @Test
    fun segmentedButtons_disabled_doesNotSelect() {
        var selected by mutableIntStateOf(0)
        setContent {
            SegmentedButtons(
                options = listOf("Day", "Week", "Month"),
                selectedIndex = selected,
                onSelect = { selected = it },
                enabled = false,
            )
        }
        composeRule.onNodeWithText("Week").assertIsNotEnabled()
        runCatching { composeRule.onNodeWithText("Week").performClick() }
        composeRule.waitForIdle()
        assertEquals(0, selected)
    }
}
