package com.template.uikit.component

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActionScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction as UiImeAction
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Focused regressions for the latest input-component audit findings. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class InputComponentAuditTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private class RecordingKeyboardActionScope : KeyboardActionScope {
        val actions = mutableListOf<UiImeAction>()

        override fun defaultKeyboardAction(imeAction: UiImeAction) {
            actions += imeAction
        }
    }

    private fun hasEditableTextValue(text: String) = SemanticsMatcher.expectValue(
        SemanticsProperties.EditableText,
        AnnotatedString(text),
    )

    @Test
    fun outlinedKeyboardActions_eachCallbackAlsoRunsActualDefault() {
        var callbacks = 0
        val actions = outlinedKeyboardActions { callbacks++ }
        val scope = RecordingKeyboardActionScope()

        actions.onDone?.invoke(scope)
        actions.onGo?.invoke(scope)
        actions.onNext?.invoke(scope)
        actions.onPrevious?.invoke(scope)
        actions.onSearch?.invoke(scope)
        actions.onSend?.invoke(scope)

        assertEquals(6, callbacks)
        assertEquals(
            listOf(
                UiImeAction.Done,
                UiImeAction.Go,
                UiImeAction.Next,
                UiImeAction.Previous,
                UiImeAction.Search,
                UiImeAction.Send,
            ),
            scope.actions,
        )
    }

    @Test
    fun outlinedKeyboardActions_nullCallbackRetainsFoundationDefault() {
        assertTrue(outlinedKeyboardActions(null) === KeyboardActions.Default)
    }

    @Test
    fun outlinedTextField_nextAndPrevious_preserveCallbackAndFocusMovement() {
        var callbacks = 0
        composeRule.setContent {
            Theme {
                Column {
                    OutlinedTextField(
                        value = "first",
                        onValueChange = {},
                        imeAction = ImeAction.NEXT,
                        onImeAction = { callbacks++ },
                    )
                    OutlinedTextField(
                        value = "second",
                        onValueChange = {},
                        imeAction = ImeAction.PREVIOUS,
                        onImeAction = { callbacks++ },
                    )
                }
            }
        }
        val fields = composeRule.onAllNodes(hasSetTextAction())
        assertEquals(2, fields.fetchSemanticsNodes().size)

        fields[0].performClick()
        fields[0].performImeAction()
        composeRule.waitForIdle()
        assertEquals(1, callbacks)
        fields[1].assertIsFocused()

        fields[1].performImeAction()
        composeRule.waitForIdle()
        assertEquals(2, callbacks)
        fields[0].assertIsFocused()
    }

    @Test
    fun blankTrailingDescription_usesFallbackButNullStaticIconStaysDecorative() {
        composeRule.setContent {
            Theme {
                Column {
                    TextField(
                        value = "",
                        onValueChange = {},
                        trailingIcon = Icons.Visibility,
                        trailingIconContentDescription = "  ",
                        trailingIconOnClick = {},
                    )
                    OutlinedTextField(
                        value = "",
                        onValueChange = {},
                        trailingIcon = Icons.Visibility,
                        trailingIconContentDescription = "\t",
                        trailingIconOnClick = {},
                    )
                    TextField(
                        value = "",
                        onValueChange = {},
                        trailingIcon = Icons.Visibility,
                        trailingIconContentDescription = " ",
                    )
                    OutlinedTextField(
                        value = "",
                        onValueChange = {},
                        trailingIcon = Icons.Visibility,
                        trailingIconContentDescription = " ",
                    )
                    TextField(
                        value = "",
                        onValueChange = {},
                        trailingIcon = Icons.Visibility,
                    )
                    OutlinedTextField(
                        value = "",
                        onValueChange = {},
                        trailingIcon = Icons.Visibility,
                    )
                }
            }
        }
        composeRule.onAllNodesWithContentDescription("Text field action")
            .assertCountEquals(4)
    }

    @Test
    fun textField_visibleLabelAndPlaceholder_shareInputSemanticsAndPreserveValue() {
        var value by mutableStateOf("")
        composeRule.setContent {
            Theme {
                TextField(
                    value = value,
                    onValueChange = { value = it },
                    label = "Visible name",
                    placeholder = "Visible hint",
                )
            }
        }
        val field = composeRule.onNode(
            hasSetTextAction() and hasContentDescription("Visible name"),
        )
        var semantics = field.fetchSemanticsNode()
        assertEquals("Visible hint", semantics.config[SemanticsProperties.HintText])
        assertEquals("", semantics.config[SemanticsProperties.EditableText].text)

        field.performTextInput("actual value")
        composeRule.waitForIdle()
        semantics = field.fetchSemanticsNode()
        assertEquals("actual value", semantics.config[SemanticsProperties.EditableText].text)
        assertEquals("Visible hint", semantics.config[SemanticsProperties.HintText])
        assertTrue(
            semantics.config[SemanticsProperties.ContentDescription]
                .contains("Visible name"),
        )
    }

    @Test
    fun searchField_visiblePlaceholder_isHintOnActualInput() {
        composeRule.setContent {
            Theme {
                SearchField(
                    query = "",
                    onQueryChange = {},
                    placeholder = "Search surveys",
                )
            }
        }
        val semantics = composeRule.onNode(hasSetTextAction()).fetchSemanticsNode()
        assertEquals("Search surveys", semantics.config[SemanticsProperties.HintText])
        assertEquals("", semantics.config[SemanticsProperties.EditableText].text)
    }

    @Test
    fun dockedSearchBar_visiblePlaceholder_isHintOnActualInput() {
        composeRule.setContent {
            Theme {
                DockedSearchBar(
                    query = "",
                    onQueryChange = {},
                    onSearch = {},
                    active = false,
                    onActiveChange = {},
                    placeholder = "Search docs",
                ) {
                    Text(text = "results")
                }
            }
        }
        val semantics = composeRule.onNode(hasSetTextAction()).fetchSemanticsNode()
        assertEquals("Search docs", semantics.config[SemanticsProperties.HintText])
        assertEquals("", semantics.config[SemanticsProperties.EditableText].text)
    }

    @Test
    fun exposedDropdownMenu_visibleLabelAndPlaceholder_shareAnchorSemantics() {
        composeRule.setContent {
            Theme {
                ExposedDropdownMenu(
                    options = listOf("Riparian"),
                    selectedIndex = -1,
                    onSelect = {},
                    label = "Vegetation",
                    placeholder = "Pick vegetation",
                )
            }
        }
        val semantics = composeRule.onNode(
            hasEditableTextValue("") and hasContentDescription("Vegetation"),
        ).fetchSemanticsNode()
        assertEquals("Pick vegetation", semantics.config[SemanticsProperties.HintText])
        assertEquals("", semantics.config[SemanticsProperties.EditableText].text)
    }

    @Test
    fun searchBar_disabledCollapseCanceledByActiveAdoption_stillCollapses() {
        composeRule.mainClock.autoAdvance = false
        var active by mutableStateOf(true)
        var enabled by mutableStateOf(true)
        var inactiveReports = 0
        composeRule.setContent {
            Theme {
                DockedSearchBar(
                    query = "",
                    onQueryChange = {},
                    onSearch = {},
                    active = active,
                    onActiveChange = { if (!it) inactiveReports++ },
                    enabled = enabled,
                    placeholder = "Search docs",
                ) {
                    Text(text = "search results")
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.runOnIdle { enabled = false }
        // Let the disabled effect start collapsing, then adopt active=false
        // mid-animation. The effect key change cancels the animation; the
        // restarted disabled effect must still drive the bar to collapsed.
        composeRule.mainClock.advanceTimeBy(48)
        composeRule.runOnIdle { active = false }
        composeRule.mainClock.advanceTimeBy(5_000)
        composeRule.waitForIdle()

        assertTrue("the disabled bar must report inactive", inactiveReports > 0)
        assertTrue(
            "the disabled bar must finish collapsing even after effect cancellation",
            composeRule.onAllNodesWithText("search results").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun searchBar_reEnabledMidCollapse_stillCollapses() {
        composeRule.mainClock.autoAdvance = false
        var active by mutableStateOf(true)
        var enabled by mutableStateOf(true)
        composeRule.setContent {
            Theme {
                DockedSearchBar(
                    query = "",
                    onQueryChange = {},
                    onSearch = {},
                    active = active,
                    onActiveChange = {},
                    enabled = enabled,
                    placeholder = "Search docs",
                ) {
                    Text(text = "search results")
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.runOnIdle { enabled = false }
        // Disable starts the collapse; the parent adopts active=false
        // mid-animation; then the bar is re-enabled BEFORE the collapse
        // finishes (fast save). Re-enabling must not strand the bar
        // half-expanded with active=false.
        composeRule.mainClock.advanceTimeBy(48)
        composeRule.runOnIdle { active = false }
        composeRule.mainClock.advanceTimeBy(48)
        composeRule.runOnIdle { enabled = true }
        composeRule.mainClock.advanceTimeBy(5_000)
        composeRule.waitForIdle()

        assertTrue(
            "re-enabling mid-collapse must still finish collapsing",
            composeRule.onAllNodesWithText("search results").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun colorField_labelAndPlaceholder_shareInputSemantics() {
        composeRule.setContent {
            Theme {
                ColorField(
                    value = "",
                    onValueChange = {},
                    label = "Color Marker",
                    placeholder = "#RRGGBB",
                )
            }
        }
        val semantics = composeRule.onNode(
            hasEditableTextValue("") and hasContentDescription("Color Marker"),
        ).fetchSemanticsNode()
        assertEquals("#RRGGBB", semantics.config[SemanticsProperties.HintText])
    }

    @Test
    fun searchBar_rejectionCleanup_doesNotClearUnrelatedInputFocus() {
        composeRule.mainClock.autoAdvance = false
        var expansionReported = false
        composeRule.setContent {
            Theme {
                Column {
                    DockedSearchBar(
                        query = "",
                        onQueryChange = {},
                        onSearch = {},
                        active = false,
                        // Report the expansion but reject it: active stays false.
                        onActiveChange = { expansionReported = it },
                        placeholder = "Search docs",
                    ) {
                        Text(text = "search results")
                    }
                    BasicTextField(
                        state = rememberTextFieldState("other"),
                        modifier = Modifier,
                    )
                }
            }
        }

        composeRule.onNode(hasSetTextAction() and hasEditableTextValue(""))
            .performClick()
        // Finish the expansion animation and stop as soon as the collector
        // reports it, before the one-second rejection grace window elapses.
        composeRule.mainClock.advanceTimeUntil(5_000) { expansionReported }
        assertTrue("the search expansion must reach the rejection path", expansionReported)

        val otherInput = composeRule.onNode(
            hasSetTextAction() and hasEditableTextValue("other"),
        )
        otherInput.requestFocus()
        otherInput.assertIsFocused()

        // Exhaust the one-second adoption grace period and collapse animation.
        composeRule.mainClock.advanceTimeBy(1_800)
        composeRule.waitForIdle()
        assertTrue(
            "the rejected bar must actually collapse",
            composeRule.onAllNodesWithText("search results")
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        otherInput.assertIsFocused()
    }
}
