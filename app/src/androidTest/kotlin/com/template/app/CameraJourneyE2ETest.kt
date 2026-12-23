package com.template.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.template.core.notifications.NotificationCenter
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.port.CameraPreferencesPort
import com.template.domain.media.port.MediaRepositoryPort
import com.template.core.foundation.result.Result
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/**
 * Camera surface E2E on API 37. On a fresh install (camera not granted) it
 * drives the in-app purpose screen + rationale confirm + real system
 * permission allow; it then exercises flash cycling, the no-front-camera
 * lens flip (emulator has rear only) with friendly recovery, and a real
 * capture with a single thumbnail. If camera was already granted by an
 * earlier suite test, only the permission-dialog steps are skipped.
 */
@RunWith(AndroidJUnit4::class)
class CameraJourneyE2ETest {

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

    @Before
    fun setUp() {
        runBlocking {
            val koin = GlobalContext.get()
            koin.get<NotificationCenter>().clear()
            clearMedia()
            koin.get<CameraPreferencesPort>().updateConfig(CameraConfig())
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            val koin = GlobalContext.get()
            clearMedia()
            koin.get<CameraPreferencesPort>().updateConfig(CameraConfig())
            koin.get<NotificationCenter>().clear()
        }
    }

    private suspend fun clearMedia() {
        val repo = GlobalContext.get().get<MediaRepositoryPort>()
        val items = (repo.observeLibrary().first() as? Result.Success)?.value.orEmpty()
        items.forEach { repo.delete(it.id) }
    }

    private fun hasCameraPermission(): Boolean =
        InstrumentationRegistry.getInstrumentation().targetContext
            .checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun waitForText(text: String, timeoutMillis: Long = 20_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForEnabledText(text: String, timeoutMillis: Long = 20_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            runCatching {
                composeRule.onNodeWithText(text).assertIsEnabled()
                true
            }.getOrDefault(false)
        }
    }

    /** Compose text nodes expose click on an ancestor; raw center tap matches a user. */
    private fun UiDevice.tapObject(object2: UiObject2) {
        val center = object2.visibleCenter
        click(center.x, center.y)
        waitForIdle()
    }

    @Test
    fun cameraPermission_allow_flashCycle_noFrontRecovery_andCapture() {
        waitForText("Your photos")
        waitForText("Take photo")
        composeRule.onNodeWithText("Take photo").performClick()

        if (!hasCameraPermission()) {
            // Purpose screen -> rationale confirm dialog -> system dialog.
            // Real UiAutomator clicks mirror the user touch path on device.
            waitForText("Camera access")
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            device.waitForIdle()
            val purposeContinue = device.wait(Until.findObject(By.text("Continue")), 10_000)
            check(purposeContinue != null) { "Camera purpose Continue button did not appear" }
            device.tapObject(purposeContinue)
            // A Compose test clock only pumps frames during its own actions/waits.
            composeRule.waitForIdle()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithText("Cancel").fetchSemanticsNodes().isNotEmpty()
            }
            val confirm = device.wait(Until.findObject(By.text("Continue")), 10_000)
            check(confirm != null) { "In-app camera rationale confirm button missing" }
            device.tapObject(confirm)
            composeRule.waitForIdle()

            val allow = device.wait(
                Until.findObject(By.text("While using the app")),
                20_000,
            )
            check(allow != null) { "System camera permission dialog did not appear" }
            device.tapObject(allow)
            composeRule.waitUntil(timeoutMillis = 20_000) { hasCameraPermission() }
            composeRule.waitForIdle()
        }

        waitForText("Capture")
        waitForEnabledText("Capture", timeoutMillis = 30_000)
        waitForText("Flash: Off")

        // Flash preference cycles Off -> On -> Auto -> Off and settles.
        composeRule.onNodeWithText("Flash: Off").performClick()
        waitForText("Flash: On")
        composeRule.onNodeWithText("Flash: On").performClick()
        waitForText("Flash: Auto")
        composeRule.onNodeWithText("Flash: Auto").performClick()
        waitForText("Flash: Off")

        // Emulator has only the rear camera: flip surfaces specific copy and
        // rolls back to the working rear preview (Capture re-enables).
        composeRule.onNodeWithText("Switch camera").performClick()
        waitForText("That camera isn't available on this device.")
        waitForEnabledText("Capture", timeoutMillis = 30_000)
        composeRule.onNodeWithText("Flash: Off").assertIsDisplayed()

        // Real capture -> detail -> back to grid with exactly one thumbnail.
        // Semantics click avoids the just-shown lens error snackbar overlaying
        // the bottom Capture control and swallowing the touch.
        composeRule.onNodeWithText("Capture")
            .performSemanticsAction(SemanticsActions.OnClick)
        waitForText("Photo", timeoutMillis = 60_000)
        composeRule.onNodeWithText("Camera").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithContentDescription("Photo thumbnail", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        val thumbCount = composeRule.onAllNodesWithContentDescription(
            "Photo thumbnail",
            substring = true,
        ).fetchSemanticsNodes().size
        check(thumbCount == 1) { "Expected exactly one captured thumbnail, found $thumbCount" }
    }
}
