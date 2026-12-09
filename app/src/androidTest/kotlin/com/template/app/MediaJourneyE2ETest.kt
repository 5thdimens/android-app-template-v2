package com.template.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end journey against the real app + real Room DB + real CameraX on a
 * physical device:
 *
 *   empty library ─▶ camera ─▶ capture ─▶ detail ─▶ back to grid ─▶
 *   open photo ─▶ delete (confirm) ─▶ empty library
 *
 * Preconditions (device state, set by the runner before invoking):
 *   adb shell pm clear com.template.app
 *   adb shell pm grant com.template.app android.permission.CAMERA
 *   device awake/unlocked with screen on (svc power stayon true recommended)
 */
@RunWith(AndroidJUnit4::class)
class MediaJourneyE2ETest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun capture_and_delete_journey() {
        // 1. Empty library home
        composeRule.onNodeWithText("Your photos").assertIsDisplayed()
        composeRule.onNodeWithText("No photos yet").assertIsDisplayed()
        composeRule.onNodeWithText("Take photo").assertIsDisplayed()
        composeRule.onNodeWithText("Pick image").assertIsDisplayed()

        // 2. Open in-app camera (permission pre-granted)
        composeRule.onNodeWithText("Take photo").performClick()
        composeRule.onNodeWithText("Camera").assertIsDisplayed()
        composeRule.onNodeWithText("Capture").assertIsDisplayed()
        composeRule.onNodeWithText("Flash: Off").assertIsDisplayed()
        composeRule.onNodeWithText("Switch camera").assertIsDisplayed()

        // 3. Capture a photo -> detail screen with metadata + Delete
        composeRule.onNodeWithText("Capture").performClick()
        composeRule.waitUntil(timeoutMillis = 20_000) {
            composeRule.onAllNodesWithText("Delete").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Delete").assertIsDisplayed()
        // Metadata row: source label + a size like "1.2 MB"
        composeRule.onNodeWithText("Camera").assertIsDisplayed()
        // Size label like "1.2 MB" (contains "MB"; no other node does)
        val sizeNodes = composeRule.onAllNodes(
            hasText("MB", substring = true),
        ).fetchSemanticsNodes()
        assertTrue("expected a formatted size on the detail screen", sizeNodes.isNotEmpty())

        // 4. Back -> grid shows exactly one thumbnail
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithContentDescription("Photo thumbnail")
                .fetchSemanticsNodes().size == 1
        }
        composeRule.onAllNodesWithContentDescription("Photo thumbnail")
            .fetchSemanticsNodes().also { assertTrue(it.size == 1) }

        // 5. Open the photo again and delete it (with confirmation)
        composeRule.onAllNodesWithContentDescription("Photo thumbnail")[0].performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Delete").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.onNodeWithText("Delete this photo?").assertIsDisplayed()
        val deleteMatches = composeRule.onAllNodesWithText("Delete")
        val confirmIndex = deleteMatches.fetchSemanticsNodes().size - 1
        assertTrue("expected dialog confirm button", confirmIndex >= 1)
        deleteMatches[confirmIndex].performClick()

        // 6. Library is empty again
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("No photos yet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("No photos yet").assertIsDisplayed()
    }
}
