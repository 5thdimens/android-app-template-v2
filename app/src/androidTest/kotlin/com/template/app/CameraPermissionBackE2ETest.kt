package com.template.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.FileInputStream
import java.util.regex.Pattern

/**
 * Back-cancelling the real system camera permission dialog (API 31+ allows Back)
 * must NOT be recorded as a permanent denial: the user stays on askable purpose
 * UI, no `requested_CAMERA` flag is persisted, and re-requesting still shows
 * the system dialog and can grant into a live preview.
 *
 * Precondition: camera not yet granted (fresh install / `pm clear`ed invocation;
 * runs in its own instrumentation process like `CameraPermissionDenyE2ETest`).
 */
@RunWith(AndroidJUnit4::class)
class CameraPermissionBackE2ETest {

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

    private val device: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun hasCameraPermission(): Boolean =
        InstrumentationRegistry.getInstrumentation().targetContext
            .checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun shell(command: String): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand(command)
        return try {
            FileInputStream(pfd.fileDescriptor).use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            pfd.close()
        }
    }

    private fun waitForText(text: String, timeoutMillis: Long = 20_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun clickRationaleConfirm() {
        waitForText("Cancel")
        composeRule.onNode(hasText("Continue") and hasAnyAncestor(isDialog()))
            .performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun backOnSystemDialog_staysAskable_andCanStillGrant() {
        assumeFalse("camera already granted; needs fresh install", hasCameraPermission())
        val pkg = composeRule.activity.packageName
        shell("pm revoke $pkg android.permission.CAMERA")

        waitForText("Your photos")
        composeRule.onNodeWithText("Take photo").performClick()
        waitForText("Camera access")
        composeRule.onNodeWithText("Continue").performClick()
        clickRationaleConfirm()

        // Real system permission dialog: wait for permission controller package,
        // then press system Back (cancels dialog without setting rationale).
        val dialogShown = device.wait(
            Until.hasObject(By.pkg("com.android.permissioncontroller")),
            20_000,
        ) || device.wait(Until.hasObject(By.text(Pattern.compile("Don.t allow|While using.*"))), 10_000)
        assertTrue("system permission dialog never appeared", dialogShown)
        device.pressBack()
        device.waitForIdle()

        // Must land on askable purpose UI (NotDetermined), NEVER permanent denial.
        waitForText("Camera access")
        assertFalse(
            "Back-cancel must not show permanent-denial screen",
            composeRule.onAllNodesWithText("Camera access turned off").fetchSemanticsNodes().isNotEmpty(),
        )
        assertFalse(hasCameraPermission())
        assertFalse(
            "Back-cancel must not persist requested_CAMERA=true",
            composeRule.activity
                .getSharedPreferences("permission_state", Context.MODE_PRIVATE)
                .getBoolean("requested_CAMERA", false),
        )

        // Ask again through the real dialog and tap Allow: recovers to preview.
        composeRule.onNodeWithText("Continue").performClick()
        clickRationaleConfirm()
        val allow = device.wait(
            Until.findObject(By.text(Pattern.compile("While using.*|Allow"))),
            20_000,
        )
        check(allow != null) { "System permission dialog did not reappear after Back-cancel" }
        val center = allow.visibleCenter
        device.click(center.x, center.y)
        device.waitForIdle()

        composeRule.waitUntil(timeoutMillis = 20_000) { hasCameraPermission() }
        waitForText("Capture", timeoutMillis = 30_000)
    }
}
