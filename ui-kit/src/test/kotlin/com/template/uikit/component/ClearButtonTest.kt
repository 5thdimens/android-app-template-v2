package com.template.uikit.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The field clear (×) affordance across the catalog. It is opt-in
 * (`showClearButton = true`) on every non-search field and hidden by
 * default there; search surfaces keep it by default. When shown while
 * a field has content (and is enabled/editable), tapping it clears
 * back to the empty value — `""` for text fields, `null` for
 * date/time, `""` query for search surfaces, and the `-1` sentinel
 * for the exposed dropdown.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class ClearButtonTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun awaitNode(description: String, block: () -> Unit) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                block()
                true
            }.getOrDefault(false)
        }
    }

    // ---------- Text fields ----------

    @Test
    fun textField_clearShowsWithTextAndClearsToEmpty() {
        var text by mutableStateOf("hello")
        composeRule.setContent {
            Theme {
                TextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = "Type here",
                    clearContentDescription = "Clear text",
                    showClearButton = true,
                )
            }
        }
        composeRule.onNodeWithContentDescription("Clear text").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Clear text").performClick()
        assertEquals("", text)
        composeRule.onNodeWithContentDescription("Clear text").assertDoesNotExist()
        composeRule.onNodeWithText("Type here").assertIsDisplayed()
    }

    @Test
    fun textField_clearHiddenWhenEmptyDisabledReadOnlyOrOptedOut() {
        composeRule.setContent {
            Theme {
                androidx.compose.foundation.layout.Column {
                    TextField(
                        value = "",
                        onValueChange = {},
                        placeholder = "Empty",
                        clearContentDescription = "Clear empty",
                        showClearButton = true,
                    )
                    TextField(
                        value = "abc",
                        onValueChange = {},
                        enabled = false,
                        clearContentDescription = "Clear disabled",
                        showClearButton = true,
                    )
                    TextField(
                        value = "abc",
                        onValueChange = {},
                        readOnly = true,
                        clearContentDescription = "Clear readonly",
                        showClearButton = true,
                    )
                    TextField(
                        value = "abc",
                        onValueChange = {},
                        showClearButton = false,
                        clearContentDescription = "Clear opted out",
                    )
                }
            }
        }
        composeRule.onNodeWithContentDescription("Clear empty").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Clear disabled").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Clear readonly").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Clear opted out").assertDoesNotExist()
    }

    @Test
    fun decimalAndNumberFields_clearClears() {
        var decimal by mutableStateOf("12.5")
        var number by mutableStateOf("42")
        composeRule.setContent {
            Theme {
                androidx.compose.foundation.layout.Column {
                    DecimalField(
                        value = decimal,
                        onValueChange = { decimal = it },
                        clearContentDescription = "Clear decimal",
                        showClearButton = true,
                    )
                    NumberField(
                        value = number,
                        onValueChange = { number = it },
                        clearContentDescription = "Clear number",
                        showClearButton = true,
                    )
                }
            }
        }
        composeRule.onNodeWithContentDescription("Clear decimal").performClick()
        assertEquals("", decimal)
        composeRule.onNodeWithContentDescription("Clear number").performClick()
        assertEquals("", number)
    }

    @Test
    fun textAreaField_clearClears() {
        var text by mutableStateOf("long notes here")
        composeRule.setContent {
            Theme {
                TextAreaField(
                    value = text,
                    onValueChange = { text = it },
                    clearContentDescription = "Clear notes",
                    showClearButton = true,
                )
            }
        }
        composeRule.onNodeWithContentDescription("Clear notes").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Clear notes").performClick()
        assertEquals("", text)
        composeRule.onNodeWithContentDescription("Clear notes").assertDoesNotExist()
    }

    @Test
    fun outlinedTextField_clearClearsAndCoexistsWithTrailingGlyph() {
        var text by mutableStateOf("outlined value")
        composeRule.setContent {
            Theme {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    trailingIcon = Icons.Search,
                    trailingIconContentDescription = "Trailing glyph",
                    clearContentDescription = "Clear outlined",
                    showClearButton = true,
                )
            }
        }
        composeRule.onNodeWithContentDescription("Trailing glyph").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Clear outlined").performClick()
        assertEquals("", text)
        composeRule.onNodeWithContentDescription("Clear outlined").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Trailing glyph").assertIsDisplayed()
    }

    // ---------- Date / time ----------

    @Test
    fun dateField_clearClearsToNullWithoutOpeningPicker() {
        var picked: Long? = 1_700_000_000_000L
        var current by mutableStateOf<Long?>(picked)
        composeRule.setContent {
            Theme {
                DateField(
                    valueMillis = current,
                    onValueChange = { picked = it; current = it },
                    placeholder = "Pick date",
                    formatValue = { "09 Dec 2023" },
                    confirmLabel = "OK",
                    clearLabel = "Clear date",
                    showClearButton = true,
                )
            }
        }
        composeRule.onNodeWithContentDescription("Clear date").performClick()
        assertNull(picked)
        composeRule.onNodeWithContentDescription("Clear date").assertDoesNotExist()
        // The clear tap must not have opened the picker dialog.
        composeRule.onNodeWithText("OK").assertDoesNotExist()
    }

    @Test
    fun dateField_showClearButtonFalse_hidesClear() {
        composeRule.setContent {
            Theme {
                DateField(
                    valueMillis = 1_700_000_000_000L,
                    onValueChange = {},
                    placeholder = "Pick date",
                    formatValue = { "09 Dec 2023" },
                    confirmLabel = "OK",
                    clearLabel = "Clear hidden date",
                    showClearButton = false,
                )
            }
        }
        composeRule.onNodeWithContentDescription("Clear hidden date").assertDoesNotExist()
    }

    @Test
    fun timeField_clearDeliversNullPairWithoutOpeningPicker() {
        var hour by mutableStateOf<Int?>(14)
        var minute by mutableStateOf<Int?>(32)
        composeRule.setContent {
            Theme {
                TimeField(
                    hour = hour,
                    minute = minute,
                    onTimeChange = { h, m -> hour = h; minute = m },
                    placeholder = "Pick time",
                    confirmLabel = "OK",
                    clearLabel = "Clear time",
                    showClearButton = true,
                )
            }
        }
        composeRule.onNodeWithContentDescription("Clear time").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Clear time").performClick()
        assertNull(hour)
        assertNull(minute)
        composeRule.onNodeWithContentDescription("Clear time").assertDoesNotExist()
        composeRule.onNodeWithText("OK").assertDoesNotExist()
    }

    // ---------- Search surfaces ----------

    @Test
    fun searchField_clearClearsQuery_andOptOutHides() {
        var query by mutableStateOf("surveys")
        composeRule.setContent {
            Theme {
                androidx.compose.foundation.layout.Column {
                    SearchField(
                        query = query,
                        onQueryChange = { query = it },
                        placeholder = "Search",
                        clearContentDescription = "Clear search",
                    )
                    SearchField(
                        query = "hidden",
                        onQueryChange = {},
                        placeholder = "Search hidden",
                        clearContentDescription = "Clear hidden search",
                        showClearButton = false,
                    )
                }
            }
        }
        composeRule.onNodeWithContentDescription("Clear hidden search").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Clear search").performClick()
        assertEquals("", query)
        composeRule.onNodeWithContentDescription("Clear search").assertDoesNotExist()
    }

    @Test
    fun searchBars_clearClearsQuery() {
        var fullQuery by mutableStateOf("alpha")
        var dockedQuery by mutableStateOf("beta")
        var fullActive by mutableStateOf(false)
        var dockedActive by mutableStateOf(false)
        composeRule.setContent {
            Theme {
                androidx.compose.foundation.layout.Column {
                    SearchBar(
                        query = fullQuery,
                        onQueryChange = { fullQuery = it },
                        onSearch = {},
                        active = fullActive,
                        onActiveChange = { fullActive = it },
                        placeholder = "Search full",
                        clearContentDescription = "Clear full search",
                    ) {}
                    DockedSearchBar(
                        query = dockedQuery,
                        onQueryChange = { dockedQuery = it },
                        onSearch = {},
                        active = dockedActive,
                        onActiveChange = { dockedActive = it },
                        placeholder = "Search docked",
                        clearContentDescription = "Clear docked search",
                    ) {}
                }
            }
        }
        composeRule.onNodeWithContentDescription("Clear full search").performClick()
        assertEquals("", fullQuery)
        composeRule.onNodeWithContentDescription("Clear docked search").performClick()
        assertEquals("", dockedQuery)
    }

    // ---------- Dropdown ----------

    @Test
    fun exposedDropdown_clearForwardsMinusOneAndEmptiesField() {
        var selected by mutableStateOf(1)
        composeRule.setContent {
            Theme {
                ExposedDropdownMenu(
                    options = listOf("Alpha", "Beta", "Gamma"),
                    selectedIndex = selected,
                    onSelect = { selected = it },
                    placeholder = "Pick one",
                    clearLabel = "Clear selection",
                    showClearButton = true,
                )
            }
        }
        composeRule.onNodeWithText("Beta").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Clear selection").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Clear selection").performClick()
        assertEquals(-1, selected)
        composeRule.onNodeWithContentDescription("Clear selection").assertDoesNotExist()
        composeRule.onNodeWithText("Pick one").assertIsDisplayed()
        composeRule.onNodeWithText("Beta").assertDoesNotExist()
    }

    @Test
    fun exposedDropdown_clearHiddenWhenNothingSelectedOrDisabled() {
        composeRule.setContent {
            Theme {
                androidx.compose.foundation.layout.Column {
                    ExposedDropdownMenu(
                        options = listOf("Alpha", "Beta"),
                        selectedIndex = -1,
                        onSelect = {},
                        placeholder = "None",
                        clearLabel = "Clear none",
                        showClearButton = true,
                    )
                    ExposedDropdownMenu(
                        options = listOf("Alpha", "Beta"),
                        selectedIndex = 0,
                        onSelect = {},
                        enabled = false,
                        clearLabel = "Clear disabled dropdown",
                        showClearButton = true,
                    )
                }
            }
        }
        composeRule.onNodeWithContentDescription("Clear none").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Clear disabled dropdown").assertDoesNotExist()
    }

    @Test
    fun fieldInputs_clearHiddenByDefault_searchKeepsClear() {
        composeRule.setContent {
            Theme {
                androidx.compose.foundation.layout.Column {
                    TextField(
                        value = "abc",
                        onValueChange = {},
                        placeholder = "Plain field",
                        clearContentDescription = "Clear plain default",
                    )
                    DecimalField(
                        value = "12.5",
                        onValueChange = {},
                        clearContentDescription = "Clear decimal default",
                    )
                    DateField(
                        valueMillis = 1_700_000_000_000L,
                        onValueChange = {},
                        placeholder = "Pick date",
                        formatValue = { "09 Dec 2023" },
                        confirmLabel = "OK",
                        clearLabel = "Clear date default",
                    )
                    SearchField(
                        query = "surveys",
                        onQueryChange = {},
                        placeholder = "Search",
                        clearContentDescription = "Clear search default",
                    )
                }
            }
        }
        composeRule.onNodeWithContentDescription("Clear plain default").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Clear decimal default").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Clear date default").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Clear search default").assertIsDisplayed()
    }

    @Test
    fun nullableActionDescriptions_fallBackToLocalisedLabels() {
        composeRule.setContent {
            Theme {
                androidx.compose.foundation.layout.Column {
                    SearchField(
                        query = "surveys",
                        onQueryChange = {},
                        clearContentDescription = null,
                    )
                    DateField(
                        valueMillis = 1_700_000_000_000L,
                        onValueChange = {},
                        formatValue = { "09 Dec 2023" },
                        confirmLabel = "OK",
                        showClearButton = true,
                        clearLabel = null,
                    )
                    InputChip(
                        label = "tag",
                        selected = false,
                        onClick = {},
                        trailingIcon = Icons.Close,
                        trailingIconOnClick = {},
                        trailingIconContentDescription = null,
                    )
                }
            }
        }
        composeRule.onAllNodesWithContentDescription("Clear").assertCountEquals(2)
        composeRule.onNodeWithContentDescription("Chip action").assertIsDisplayed()
    }
}
