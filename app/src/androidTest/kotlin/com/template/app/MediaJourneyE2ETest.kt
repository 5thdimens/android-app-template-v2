package com.template.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasContentDescription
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

    /** Thumbnail count tolerant of pre-existing library content. */
    private fun thumbnailCount(): Int =
        composeRule.onAllNodes(hasContentDescription("Photo thumbnail", substring = true))
            .fetchSemanticsNodes().size

    @Test
    fun capture_and_delete_journey() {
        // 1. Library home (empty after the documented pm-clear precondition;
        //    assertions below are relative so a non-pristine start is also OK)
        composeRule.onNodeWithText("Your photos").assertIsDisplayed()
        composeRule.onNodeWithText("Take photo").assertIsDisplayed()
        composeRule.onNodeWithText("Pick image").assertIsDisplayed()
        val initialThumbnails = thumbnailCount()

        // 2. Open in-app camera (permission pre-granted)
        composeRule.onNodeWithText("Take photo").performClick()
        composeRule.onNodeWithText("Camera").assertIsDisplayed()
        // Permission resolution now completes on the IO dispatcher (prefs
        // load is never a blocking main-thread read), which Compose idle
        // synchronization does not track: wait for the granted UI instead
        // of asserting immediately after the click settles.
        // The Capture node exists as soon as permission resolves — but it is
        // only *enabled* once prefs first emit, which is also when the
        // preview attaches. Wait for an enabled Flash button (enabling
        // requires the same prefsLoaded gate) so the tap below cannot race
        // the NOT_BOUND window.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Flash: Off").fetchSemanticsNodes().isNotEmpty() &&
                runCatching {
                    composeRule.onNodeWithText("Flash: Off").assertIsEnabled()
                    true
                }.getOrDefault(false)
        }
        composeRule.onNodeWithText("Capture").assertIsDisplayed()
        composeRule.onNodeWithText("Flash: Off").assertIsDisplayed()
        composeRule.onNodeWithText("Switch camera").assertIsDisplayed()

        // 3. Capture a photo -> detail screen with metadata + Delete
        composeRule.onNodeWithText("Capture").performClick()
        composeRule.waitUntil(timeoutMillis = 20_000) {
            composeRule.onAllNodesWithText("Delete").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Delete").assertIsDisplayed()
        // Metadata row: source label + a formatted size (KB/MB/GB by device)
        composeRule.onNodeWithText("Camera").assertIsDisplayed()
        val sizeNodes = composeRule.onAllNodes(
            hasText("MB", substring = true),
        ).fetchSemanticsNodes() + composeRule.onAllNodes(
            hasText("KB", substring = true),
        ).fetchSemanticsNodes() + composeRule.onAllNodes(
            hasText("GB", substring = true),
        ).fetchSemanticsNodes()
        assertTrue("expected a formatted size on the detail screen", sizeNodes.isNotEmpty())

        // 4. Back -> grid gained exactly one thumbnail
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            thumbnailCount() == initialThumbnails + 1
        }

        // 5. Open the new photo (grid is newest-first) and delete it
        composeRule.onAllNodes(hasContentDescription("Photo thumbnail", substring = true))[0]
            .performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Delete").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.onNodeWithText("Delete this photo?").assertIsDisplayed()
        val deleteMatches = composeRule.onAllNodesWithText("Delete")
        val confirmIndex = deleteMatches.fetchSemanticsNodes().size - 1
        assertTrue("expected dialog confirm button", confirmIndex >= 1)
        deleteMatches[confirmIndex].performClick()

        // 6. Thumbnail count returns to the initial value
        composeRule.waitUntil(timeoutMillis = 10_000) {
            thumbnailCount() == initialThumbnails
        }
        if (initialThumbnails == 0) {
            composeRule.onNodeWithText("No photos yet").assertIsDisplayed()
        }
    }
}
