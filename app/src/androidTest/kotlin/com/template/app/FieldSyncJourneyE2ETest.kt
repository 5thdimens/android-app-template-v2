package com.template.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end FieldSync journey against the real app on a physical device:
 *
 *   sign in ─▶ templates empty state ─▶ download templates ─▶ list ─▶
 *   search filter ─▶ submission detail ─▶ guidelines tab ─▶
 *   new-survey validation
 *
 * Session and templates are in-memory in this slice, so every fresh
 * process starts signed-out with no templates — no device preconditions
 * beyond an awake/unlocked screen. (A Google "save password" system
 * prompt may overlay after sign-in on some devices; semantics-level
 * clicks in this test are unaffected by it.)
 */
@RunWith(AndroidJUnit4::class)
class FieldSyncJourneyE2ETest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun signIn_download_openDetail_search_guidelines_andValidation_journey() {
        // 1. Sign in (local fake session; text input via semantics avoids IME races)
        composeRule.onNodeWithText("FieldSync Authentication").assertIsDisplayed()
        val textFields = composeRule.onAllNodes(hasSetTextAction())
        // Stitch mock prefills demo credentials; replace (not append).
        textFields[0].performTextReplacement("elena@example.com")
        textFields[1].performTextReplacement("secret1")
        composeRule.onNodeWithText("Sign in").performClick()

        // 2. Templates empty state, then download seeds the design records
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("No Survey Templates Downloaded")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Download Templates").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Canopy Density Transect 4A")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Active Sector Submissions").assertIsDisplayed()

        // 3. Open the first survey: mock-identical attributes are shown
        composeRule.onNodeWithText("Canopy Density Transect 4A").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("45.5152 N").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("45.5152 N").assertIsDisplayed()
        composeRule.onNodeWithText("2026-12-09 14:22 UTC").assertIsDisplayed()
        composeRule.onNodeWithText("Pseudotsuga menziesii").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Back").performClick()

        // 4. Live search narrows the list, clearing restores it
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Canopy Density Transect 4A")
                .fetchSemanticsNodes().isNotEmpty()
        }
        val searchField = composeRule.onAllNodes(hasSetTextAction())[0]
        searchField.performTextInput("Soil")
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Soil Moisture Core #12").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithText("Canopy Density Transect 4A")
                    .fetchSemanticsNodes().isEmpty()
        }
        searchField.performTextReplacement("")
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Canopy Density Transect 4A")
                .fetchSemanticsNodes().isNotEmpty()
        }

        // 5. Guidelines tab
        composeRule.onNodeWithText("Guidelines").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Coordinate Precision Standards")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Coordinate Precision Standards").assertIsDisplayed()
        composeRule.onNodeWithText("Surveys").performClick()

        // 6. New Survey: Queue Sync on an empty form surfaces inline errors
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("New Survey").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("New Survey").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Grid Sector 4, Phase 2 Entry")
                .fetchSemanticsNodes().isNotEmpty()
        }
        // The action bar scrolls with the form (stitch layout): swipe the
        // scrollable form itself until Queue Sync is on screen, then tap.
        repeat(4) {
            composeRule.onNode(hasScrollAction())
                .performTouchInput { swipeUp() }
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithText("Queue Sync").assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Survey Location Name is required")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Please enter a Survey Location Name.").assertIsDisplayed()

        // 7. Back to the list, still intact
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Canopy Density Transect 4A")
                .fetchSemanticsNodes().isNotEmpty()
        }
    }
}
