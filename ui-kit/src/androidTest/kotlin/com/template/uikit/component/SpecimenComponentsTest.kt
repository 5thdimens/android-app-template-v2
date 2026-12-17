package com.template.uikit.component

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.template.uikit.theme.Theme
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Behaviour coverage for the Stitch specimen components: snackbar pill
 * action/dismiss, single-action and destructive dialogs, OTP entry,
 * HEX colour entry, tag add/remove, numeric stepper bounds, and the
 * validated/success field state. Visual treatment is pixel-asserted in
 * `BreezeVisualParityTest`.
 */
@RunWith(AndroidJUnit4::class)
class SpecimenComponentsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun snackbar_actionPillAndDismiss_fire() {
        val actions = AtomicInteger(0)
        val dismissals = AtomicInteger(0)
        composeRule.setContent {
            Theme {
                Snackbar(
                    message = "Upload failed — GPS lock lost",
                    actionLabel = "Retry",
                    onAction = { actions.incrementAndGet() },
                    showDismiss = true,
                    onDismiss = { dismissals.incrementAndGet() },
                    dismissContentDescription = "Dismiss snackbar",
                    severity = SnackbarSeverity.ERROR,
                )
            }
        }
        composeRule.onNodeWithText("Retry").performClick()
        composeRule.onAllNodesWithContentDescription("Dismiss snackbar")[0].performClick()
        assertEquals(1, actions.get())
        assertEquals(1, dismissals.get())
    }

    @Test
    fun dialog_successSingleAction_confirmFires() {
        val confirms = AtomicInteger(0)
        composeRule.setContent {
            Theme {
                ConfirmDialog(
                    title = "Sector Templates Ready",
                    message = "Urban Ecosystem Baseline forms are now available offline.",
                    confirmLabel = "Got It",
                    onConfirm = { confirms.incrementAndGet() },
                    onDismiss = {},
                    variant = DialogVariant.SUCCESS,
                )
            }
        }
        composeRule.onNodeWithText("Got It").assertIsDisplayed()
        composeRule.onNodeWithText("Got It").performClick()
        assertEquals(1, confirms.get())
    }

    @Test
    fun dialog_errorFilledButtons_confirmAndDismissFire() {
        val confirms = AtomicInteger(0)
        val dismissals = AtomicInteger(0)
        composeRule.setContent {
            Theme {
                ConfirmDialog(
                    title = "Delete Survey #104?",
                    message = "This permanently removes the canopy density record.",
                    confirmLabel = "Delete",
                    onConfirm = { confirms.incrementAndGet() },
                    onDismiss = { dismissals.incrementAndGet() },
                    dismissLabel = "Keep",
                    variant = DialogVariant.ERROR,
                )
            }
        }
        composeRule.onNodeWithText("Keep").performClick()
        composeRule.onNodeWithText("Delete").performClick()
        assertEquals(1, confirms.get())
        assertEquals(1, dismissals.get())
    }

    @Test
    fun otpField_typingDigitEmitsAndAdvances() {
        val emitted = AtomicReference<String?>(null)
        composeRule.setContent {
            Theme {
                var value by remember { mutableStateOf("4829") }
                OtpField(
                    value = value,
                    onValueChange = { value = it; emitted.set(it) },
                    label = "OTP / Verification Code",
                )
            }
        }
        composeRule.onNodeWithText("4").performClick()
        composeRule.onNodeWithText("4").performTextInput("7")
        composeRule.waitForIdle()
        val result = emitted.get()
        assertTrue("expected emitted value starting with 7, was $result", result?.startsWith("7") == true)
        assertTrue("expected remaining digits 829 in $result", result?.contains("829") == true)
    }

    @Test
    fun colorField_textReplacementEmits() {
        val emitted = AtomicReference<String?>(null)
        composeRule.setContent {
            Theme {
                var value by remember { mutableStateOf("#F44C26") }
                ColorField(
                    value = value,
                    onValueChange = { value = it; emitted.set(it) },
                    label = "Color Marker Input",
                    suffixLabel = "HEX",
                )
            }
        }
        composeRule.onNodeWithText("#F44C26").performClick()
        composeRule.onNodeWithText("#F44C26").performTextReplacement("#159A49")
        composeRule.waitForIdle()
        assertEquals("#159A49", emitted.get())
        composeRule.onNodeWithText("HEX").assertIsDisplayed()
    }

    @Test
    fun tagInput_removeTagAndSubmitAdds() {
        composeRule.setContent {
            Theme {
                var tags by remember { mutableStateOf(listOf("Oak Canopy", "Sector 4")) }
                var text by remember { mutableStateOf("") }
                TagInput(
                    tags = tags,
                    onTagsChange = { tags = it },
                    text = text,
                    onTextChange = { text = it },
                    label = "Multi-Select Tags",
                    placeholder = "Add tag...",
                    removeTagContentDescription = "Remove tag",
                )
            }
        }
        composeRule.onAllNodesWithContentDescription("Remove tag")[0].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Oak Canopy").assertDoesNotExist()
        composeRule.onNodeWithText("Sector 4").assertIsDisplayed()

        composeRule.onNodeWithText("Add tag...").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("Riparian")
        composeRule.onNodeWithText("Riparian").performImeAction()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Riparian").assertIsDisplayed()
    }

    @Test
    fun numericStepper_incrementDecrementAndBounds() {
        val seen = AtomicReference<Int?>(null)
        composeRule.setContent {
            Theme {
                var count by remember { mutableIntStateOf(12) }
                NumericStepper(
                    value = count,
                    onValueChange = { count = it; seen.set(it) },
                    minValue = 12,
                    maxValue = 13,
                    decreaseContentDescription = "Decrease",
                    increaseContentDescription = "Increase",
                )
            }
        }
        composeRule.onNodeWithText("12").assertIsDisplayed()
        // At the min bound the decrease button is disabled: tap is a no-op.
        composeRule.onAllNodesWithContentDescription("Decrease")[0].performClick()
        assertEquals(null, seen.get())
        composeRule.onAllNodesWithContentDescription("Increase")[0].performClick()
        composeRule.waitForIdle()
        assertEquals(13, seen.get())
        composeRule.onNodeWithText("13").assertIsDisplayed()
        // At the max bound increase is disabled too.
        composeRule.onAllNodesWithContentDescription("Increase")[0].performClick()
        assertEquals(13, seen.get())
    }

    @Test
    fun successTextField_rendersValueAndHelper() {
        composeRule.setContent {
            Theme {
                Column {
                    TextField(
                        value = "PLOT-04-B",
                        onValueChange = {},
                        label = "Validated / Success",
                        isSuccess = true,
                        supportingText = "Plot identifier verified in registry",
                    )
                    DecimalField(
                        value = "74.5",
                        onValueChange = {},
                        label = "Canopy Cover",
                    )
                }
            }
        }
        composeRule.onNodeWithText("PLOT-04-B").assertIsDisplayed()
        composeRule.onNodeWithText("Plot identifier verified in registry").assertIsDisplayed()
        composeRule.onNodeWithText("74.5").assertIsDisplayed()
    }
}
