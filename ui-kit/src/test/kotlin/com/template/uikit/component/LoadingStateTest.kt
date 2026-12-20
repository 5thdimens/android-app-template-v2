package com.template.uikit.component

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.template.uikit.theme.Theme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression coverage for [LoadingState] accessibility semantics: the
 * message must be published exactly once — by the visible message Text —
 * not twice (container contentDescription + child Text), which is what
 * TalkBack announced before the container-level description was removed.
 *
 * The clock is manual (`autoAdvance = false`) because the indeterminate
 * spinner animates forever and would never let `waitForIdle()` settle
 * (same reason as LoadingOverlayTest); semantics assertions do not need
 * the clock advanced.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class LoadingStateTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun manualClock() {
        composeRule.mainClock.autoAdvance = false
    }

    @Test
    fun message_publishedExactlyOnce_noContainerDuplicate() {
        composeRule.setContent {
            Theme {
                LoadingState(message = "Loading sector data")
            }
        }
        // The visible Text still publishes the message…
        composeRule.onNodeWithText("Loading sector data").assertExists()
        // …and no node may carry it as a contentDescription (the old
        // container-level semantics duplicated the announcement).
        composeRule.onAllNodesWithContentDescription("Loading sector data")
            .assertCountEquals(0)
    }

    @Test
    fun noMessage_rendersSpinnerWithoutLabel() {
        composeRule.setContent {
            Theme {
                LoadingState()
            }
        }
        composeRule.onNode(
            hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate),
            useUnmergedTree = true,
        ).assertExists()
    }
}
