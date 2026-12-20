package com.template.app

import android.Manifest
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end media journey against the real app shell on a physical device:
 *
 *   empty library ─▶ camera (real CameraX preview) ─▶ capture ─▶ detail ─▶
 *   back to grid (1 thumbnail) ─▶ reopen ─▶ delete with confirmation ─▶
 *   empty library again
 *
 * The shell starts at SignIn in production; this harness launches
 * [MainActivity] with the debug-only [MainActivity.EXTRA_START_AT_MEDIA]
 * extra so the journey exercises the real Nav3 host, Koin graph, Room and
 * private file store.
 *
 * Preconditions (see README "Connected-test preconditions for :app"):
 * device awake/unlocked and `svc power stayon true`, then
 * `adb shell pm clear com.template.app` and
 * `adb shell pm grant com.template.app android.permission.CAMERA`.
 */
@RunWith(AndroidJUnit4::class)
class MediaJourneyE2ETest {

    @get:Rule
    val composeRule: AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity> =
        AndroidComposeTestRule(
            ActivityScenarioRule<MainActivity>(
            Intent(
                ApplicationProvider.getApplicationContext(),
                MainActivity::class.java,
            ).putExtra(MainActivity.EXTRA_START_AT_MEDIA, true),
        ),
    ) { rule ->
        var activity: MainActivity? = null
        rule.scenario.onActivity { activity = it }
        activity!!
    }

    private fun waitForEnabledText(text: String, timeoutMillis: Long = 20_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            try {
                composeRule.onNodeWithText(text).assertIsEnabled()
                true
            } catch (e: AssertionError) {
                false
            }
        }
    }

    private fun waitForText(text: String, timeoutMillis: Long = 20_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Before
    fun grantCameraPermission() {
        // AGP's connected install may uninstall/reinstall the app package
        // (wiping a manual `pm grant`), so grant in-test instead of
        // depending on harness preconditions surviving the install.
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .grantRuntimePermission(context.packageName, Manifest.permission.CAMERA)
        // The app process (and its NotificationCenter singleton queue)
        // outlives individual test activities in a suite run: a previous
        // test's still-showing snackbar would render over this screen's
        // Capture button and swallow the tap. Drain the queue first.
        runCatching {
            org.koin.core.context.GlobalContext.get()
                .get<com.template.core.notifications.NotificationCenter>()
                .clear()
        }
    }

    @Test
    fun capture_detail_delete_journey() {
        // 1. Empty library home (precondition: cleared app data). The
        // empty state arrives asynchronously from Room, so wait for it
        // instead of asserting on the first frame.
        waitForText("No photos yet")
        composeRule.onNodeWithText("Your photos").assertIsDisplayed()
        composeRule.onNodeWithText("No photos yet").assertIsDisplayed()
        composeRule.onNodeWithText("Take photo").assertIsDisplayed()
        composeRule.onNodeWithText("Pick image").assertIsDisplayed()

        // 2. Camera screen: wait until prefs loaded + preview bound enough
        //    that Capture/Flash are enabled (permission pre-granted).
        composeRule.onNodeWithText("Take photo").performClick()
        waitForText("Capture")
        waitForEnabledText("Capture")
        composeRule.onNodeWithText("Capture").assertIsDisplayed()
        // Flash control present (default mode label from persisted config).
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Switch camera")
                .fetchSemanticsNodes().isNotEmpty()
        }

        // 3. Capture -> detail (source = Camera, metadata, Delete action).
        //    Sync on the detail title "Photo": "Camera" also matches the
        //    camera screen's own top-bar title and would race the capture.
        composeRule.onNodeWithText("Capture").performClick()
        // Generous bound: on the software-rendered emulator the first
        // CameraX provider init (validator retry) + bind + capture +
        // JPEG validation can exceed the default 20s under suite load.
        waitForText("Photo", timeoutMillis = 60_000)
        composeRule.onNodeWithText("Camera").assertIsDisplayed()
        composeRule.onNodeWithText("Delete").performScrollTo().assertIsDisplayed()

        // 4. Back -> grid shows exactly the new thumbnail.
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithContentDescription("Photo thumbnail", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Photo thumbnail", substring = true)
            .assertIsDisplayed()

        // 5. Reopen the photo and delete it (host dialog confirmation).
        composeRule.onNodeWithContentDescription("Photo thumbnail", substring = true)
            .performClick()
        waitForText("Photo")
        composeRule.onNodeWithText("Delete").performScrollTo().performClick()
        waitForText("Delete this photo?")
        composeRule.onNodeWithText("Delete this photo?").assertIsDisplayed()
        // Dialog confirm is composed by NotificationHost above NavDisplay,
        // after the screen's own Delete button in semantics order.
        composeRule.onAllNodesWithText("Delete").onLast().performClick()

        // 6. Empty library again (deleted latch popped back home).
        waitForText("No photos yet")
        composeRule.onNodeWithText("No photos yet").assertIsDisplayed()
        composeRule.onNodeWithText("Your photos").assertIsDisplayed()
    }
}
