package com.template.uikit.component

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.template.uikit.theme.Theme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Host activity for recreation tests: sets content in [onCreate] like a
 * real app activity, so `scenario.recreate()` runs the genuine
 * save-instance-state → restore path. (AndroidComposeTestRule binds
 * content only to its first activity instance and loses hierarchy
 * tracking across recreation on device — diagnostic-probed in pass 64 —
 * so recreation is driven through this manual scenario while assertions
 * stay on compose semantics, which resolve across all roots.)
 */
class RecreationHostActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { content() }
    }

    companion object {
        var content: @Composable () -> Unit = {}
    }
}

/**
 * Pass-64 recreation survival: saveable component state (expanded text,
 * open time picker) across a real activity recreation on device.
 */
@RunWith(AndroidJUnit4::class)
class UiKitRecreateDeviceTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun expandableText_expandedState_survivesRecreate() {
        val longText = "word ".repeat(120).trim()
        RecreationHostActivity.content = {
            Theme {
                ExpandableText(
                    text = longText,
                    expandLabel = "Read more",
                    collapseLabel = "Read less",
                )
            }
        }
        ActivityScenario.launch(RecreationHostActivity::class.java).use { scenario ->
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Read more").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Read less").assertExists()
            scenario.recreate()
            composeRule.waitUntil(timeoutMillis = 15_000) {
                runCatching { composeRule.onNodeWithText("Read less").fetchSemanticsNode() }
                    .isSuccess
            }
            composeRule.onNodeWithText("Read less").assertExists()
        }
    }

    @Test
    fun timeField_openPicker_survivesRecreate() {
        RecreationHostActivity.content = {
            Theme {
                var hour by remember { mutableStateOf<Int?>(9) }
                var minute by remember { mutableStateOf<Int?>(15) }
                TimeField(
                    hour = hour,
                    minute = minute,
                    onTimeChange = { h, m -> hour = h; minute = m },
                    confirmLabel = "OK",
                    is24Hour = true,
                )
            }
        }
        ActivityScenario.launch(RecreationHostActivity::class.java).use { scenario ->
            composeRule.waitForIdle()
            composeRule.onNodeWithText("09:15").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("OK").assertExists()
            scenario.recreate()
            composeRule.waitUntil(timeoutMillis = 15_000) {
                runCatching { composeRule.onNodeWithText("OK").fetchSemanticsNode() }
                    .isSuccess
            }
            composeRule.onNodeWithText("OK").assertExists()
        }
    }
}
