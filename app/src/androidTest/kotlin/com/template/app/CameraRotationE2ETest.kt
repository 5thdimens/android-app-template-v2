package com.template.app

import android.Manifest
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.template.core.foundation.result.Result
import com.template.core.notifications.NotificationCenter
import com.template.domain.media.port.MediaRepositoryPort
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/**
 * Camera lifecycle edge: a configuration change (rotation) while the CameraX
 * preview is bound recreates the activity; the screen must rebind the preview
 * and a capture after the rotation must still land on the detail screen.
 */
@RunWith(AndroidJUnit4::class)
class CameraRotationE2ETest {

    @get:Rule
    val composeRule: AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity> =
        AndroidComposeTestRule(
            ActivityScenarioRule<MainActivity>(
                Intent(
                    ApplicationProvider.getApplicationContext(),
                    MainActivity::class.java,
                ).putExtra(MainActivity.EXTRA_START_AT, MainActivity.START_AT_MEDIA),
            ),
        ) { rule ->
            var activity: MainActivity? = null
            rule.scenario.onActivity { activity = it }
            activity!!
        }

    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(
            instrumentation.targetContext.packageName,
            Manifest.permission.CAMERA,
        )
        runBlocking {
            clearMedia()
            GlobalContext.get().get<NotificationCenter>().clear()
        }
    }

    @After
    fun tearDown() {
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).unfreezeRotation()
        runBlocking {
            clearMedia()
            GlobalContext.get().get<NotificationCenter>().clear()
        }
    }

    private suspend fun clearMedia() {
        val repository = GlobalContext.get().get<MediaRepositoryPort>()
        val items = (repository.observeLibrary().first() as? Result.Success)?.value.orEmpty()
        items.forEach { repository.delete(it.id) }
    }

    private suspend fun mediaCount(): Int {
        val repository = GlobalContext.get().get<MediaRepositoryPort>()
        return (repository.observeLibrary().first() as? Result.Success)?.value?.size ?: -1
    }

    private fun waitForText(text: String, timeoutMillis: Long = 30_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForEnabledCapture(timeoutMillis: Long = 60_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            runCatching {
                composeRule.onNodeWithText("Capture").assertIsEnabled()
                true
            }.getOrDefault(false)
        }
    }

    @Test
    fun rotateWhilePreviewBound_thenCaptureStillLandsOnDetail() {
        waitForText("Your photos")
        composeRule.onNodeWithText("Take photo").performClick()
        waitForText("Capture")
        waitForEnabledCapture()

        // Freezing to landscape forces a configuration change: the activity
        // recreates and CameraX unbinds/rebinds on the new composition.
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            .setOrientationLeft()
        composeRule.waitForIdle()

        waitForText("Capture", timeoutMillis = 60_000)
        waitForEnabledCapture()

        // Semantics click avoids any snackbar overlay swallowing the touch.
        composeRule.onNodeWithText("Capture")
            .performSemanticsAction(SemanticsActions.OnClick)
        waitForText("Photo", timeoutMillis = 90_000)
        composeRule.onNodeWithText("Camera").assertExists()
        // The rotated capture produced exactly one stored photo.
        composeRule.waitUntil(timeoutMillis = 15_000) {
            runBlocking { mediaCount() == 1 }
        }
    }
}
