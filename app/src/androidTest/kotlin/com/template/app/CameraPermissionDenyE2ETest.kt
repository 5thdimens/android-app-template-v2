package com.template.app

import android.Manifest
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
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.FileInputStream
import java.util.regex.Pattern

/**
 * Camera-permission denial edge on the real app: purpose screen -> in-app
 * rationale confirm -> system denial (retryable) -> second denial
 * (permanent) -> Settings deep link -> grant -> preview recovers.
 *
 * Precondition: camera not yet granted (fresh install / `pm clear` before
 * the class runs); skipped otherwise, like the location journey. A grant
 * lasts for the whole instrumentation process, so when another camera class
 * ran first in the same process this class must be run in its own cleared
 * invocation (see README "Build & test").
 */
@RunWith(AndroidJUnit4::class)
class CameraPermissionDenyE2ETest {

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

    private fun clickSystemDeny() {
        val pattern = Pattern.compile("Don.t allow")
        val button = device.wait(Until.findObject(By.text(pattern)), 20_000)
        check(button != null) { "System camera permission deny button did not appear" }
        val center = button.visibleCenter
        device.click(center.x, center.y)
        device.waitForIdle()
    }

    /**
     * Confirms the in-app rationale dialog. The purpose screen underneath has
     * its own "Continue" button, so the dialog button is selected by its
     * dialog ancestry instead of by text order.
     */
    private fun clickRationaleConfirm() {
        waitForText("Cancel")
        composeRule.onNode(hasText("Continue") and hasAnyAncestor(isDialog()))
            .performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun denyTwice_openSettings_grant_recoversPreview() {
        assumeFalse(
            "camera already granted; needs a fresh install for the denial path",
            hasCameraPermission(),
        )
        waitForText("Your photos")
        composeRule.onNodeWithText("Take photo").performClick()

        // 1. Purpose screen -> in-app rationale confirm -> system deny.
        waitForText("Camera access")
        composeRule.onNodeWithText("Continue").performClick()
        clickRationaleConfirm()
        clickSystemDeny()
        waitForText("Camera permission needed")
        waitForText("Try again")

        // 2. Retry -> second denial is permanent (Settings deep link).
        composeRule.onNodeWithText("Try again").performClick()
        clickRationaleConfirm()
        clickSystemDeny()
        waitForText("Camera access turned off")
        waitForText("Open Settings")

        // 3. Open app Settings, grant from the shell, return to the app.
        composeRule.onNodeWithText("Open Settings").performClick()
        check(device.wait(Until.hasObject(By.pkg("com.android.settings")), 15_000)) {
            "Open Settings did not land in com.android.settings"
        }
        shell("pm grant ${composeRule.activity.packageName} android.permission.CAMERA")
        device.pressBack()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            hasCameraPermission() && device.currentPackageName == composeRule.activity.packageName
        }

        // The ON_RESUME refresh must recover into the preview without a re-entry.
        waitForText("Capture", timeoutMillis = 30_000)
        waitForText("Flash: Off", timeoutMillis = 60_000)
    }
}
