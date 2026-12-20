package com.template.uikit.component

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.template.uikit.theme.Theme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Variant matrix for snackbar + dialog (default/info/success/warning/error):
 * every variant renders its copy and its actions fire. Visual treatment
 * (tints/glyphs) is screenshot-verified; behavior is asserted here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class VariantTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun snackbarVariants_allRender() {
        composeRule.setContent {
            Theme {
                Column {
                    Snackbar(message = "variant-default")
                    Snackbar(message = "variant-info", severity = SnackbarSeverity.INFO)
                    Snackbar(message = "variant-success", severity = SnackbarSeverity.SUCCESS)
                    Snackbar(message = "variant-warning", severity = SnackbarSeverity.WARNING)
                    Snackbar(message = "variant-error", severity = SnackbarSeverity.ERROR)
                }
            }
        }
        for (variant in SnackbarSeverity.entries) {
            val label = when (variant) {
                SnackbarSeverity.DEFAULT -> "variant-default"
                SnackbarSeverity.INFO -> "variant-info"
                SnackbarSeverity.SUCCESS -> "variant-success"
                SnackbarSeverity.WARNING -> "variant-warning"
                SnackbarSeverity.ERROR -> "variant-error"
            }
            composeRule.onNodeWithText(label).assertIsDisplayed()
        }
    }

    private fun dialogVariant_renderAndConfirmFires(variant: DialogVariant) {
        var confirms = 0
        var dismissals = 0
        composeRule.setContent {
            Theme {
                ConfirmDialog(
                    title = "Variant title",
                    message = "Variant message",
                    confirmLabel = "Confirm",
                    dismissLabel = "Cancel",
                    variant = variant,
                    onConfirm = { confirms++ },
                    onDismiss = { dismissals++ },
                )
            }
        }
        composeRule.onNodeWithText("Variant title").assertIsDisplayed()
        composeRule.onNodeWithText("Variant message").assertIsDisplayed()
        composeRule.onNodeWithText("Confirm").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").assertIsDisplayed()

        composeRule.onNodeWithText("Confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(1, confirms)
        assertEquals(0, dismissals)
    }

    @Test fun dialogVariant_default() = dialogVariant_renderAndConfirmFires(DialogVariant.DEFAULT)
    @Test fun dialogVariant_info() = dialogVariant_renderAndConfirmFires(DialogVariant.INFO)
    @Test fun dialogVariant_success() = dialogVariant_renderAndConfirmFires(DialogVariant.SUCCESS)
    @Test fun dialogVariant_warning() = dialogVariant_renderAndConfirmFires(DialogVariant.WARNING)
    @Test fun dialogVariant_error() = dialogVariant_renderAndConfirmFires(DialogVariant.ERROR)
}
