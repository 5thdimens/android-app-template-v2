package com.template.app

import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.template.core.foundation.clipboard.ClipboardPort
import com.template.domain.permission.model.AppPermission
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.io.FileInputStream
import java.util.regex.Pattern

/**
 * Debug Core Lab journey on the real Koin graph and platform adapters:
 * network state and its settings deep link, clipboard copy/read/clear with
 * Unicode, the in-app notification queue (toast, snackbar, action, dialog),
 * the location permission request, one fix, live updates and the
 * provider-off error.
 *
 * Preconditions: device awake (`svc power stayon true`), location permission
 * not yet granted for a clean request path
 * (`adb shell pm revoke com.template.app android.permission.ACCESS_FINE_LOCATION`),
 * and the host feeding the emulator GPS while the suite runs
 * (`adb emu geo fix -122.6784 45.5152`, repeatedly).
 */
@RunWith(AndroidJUnit4::class)
class CoreLabE2ETest {

    @get:Rule
    val composeRule: AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity> =
        AndroidComposeTestRule(
            ActivityScenarioRule<MainActivity>(
                Intent(
                    ApplicationProvider.getApplicationContext(),
                    MainActivity::class.java,
                ).putExtra(MainActivity.EXTRA_START_AT, MainActivity.START_AT_CORE_LAB),
            ),
        ) { rule ->
            var activity: MainActivity? = null
            rule.scenario.onActivity { activity = it }
            activity!!
        }

    private val device: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Before
    fun setUp() {
        shell("cmd location set-location-enabled true")
    }

    @After
    fun tearDown() {
        shell("cmd location set-location-enabled true")
        runBlocking {
            GlobalContext.get().get<ClipboardPort>().clear()
        }
    }

    private fun shell(command: String): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand(command)
        return try {
            FileInputStream(pfd.fileDescriptor).use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            pfd.close()
        }
    }

    private fun waitForText(text: String, timeoutMillis: Long = 15_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForTextContaining(text: String, timeoutMillis: Long = 45_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodes(hasText(text, substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForTextGone(text: String, timeoutMillis: Long = 15_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun tap(text: String) {
        composeRule.onNodeWithText(text).performScrollTo().performClick()
    }

    /** Snackbar and dialog buttons sit outside the page's scroll container. */
    private fun tapOverlay(text: String) {
        composeRule.onNodeWithText(text).performClick()
    }

    private fun clickSystemDialog(vararg labels: String) {
        val pattern = Pattern.compile(labels.joinToString("|") { Pattern.quote(it) })
        val button = device.wait(Until.findObject(By.text(pattern)), 20_000)
        check(button != null) { "System dialog button ${labels.toList()} did not appear" }
        button.click()
        device.waitForIdle()
    }

    private fun hasLocationPermission(): Boolean = InstrumentationRegistry.getInstrumentation()
        .targetContext
        .checkSelfPermission(AppPermission.LOCATION_FINE.androidName) ==
        PackageManager.PERMISSION_GRANTED

    @Test
    fun network_reportsState_andSettingsDeepLinkReturnsToApp() {
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodes(hasText("Connected:", substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
        tap("Open network settings")
        check(device.wait(Until.hasObject(By.pkg("com.android.settings")), 15_000)) {
            "Open network settings did not leave the app"
        }
        device.pressBack()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            device.currentPackageName == composeRule.activity.packageName
        }
        waitForText("Core Lab")
    }

    @Test
    fun clipboard_copyReadClear_roundTripsUnicodeText() {
        tap("Copy sample text")
        waitForText("Has text: yes")

        tap("Read clipboard")
        waitForText("Read: Core Lab sample: héllo 世界 🙂")

        tap("Clear clipboard")
        waitForText("Has text: no")
        waitForTextGone("Read: Core Lab sample: héllo 世界 🙂")
    }

    @Test
    fun notifications_toastSnackbarActionAndDialogResultsSurface() {
        // Toast windows sit outside the active-window hierarchy UiAutomator
        // queries, so assert the platform toast queue entry instead.
        tap("Show toast")
        composeRule.waitUntil(timeoutMillis = 10_000) {
            shell("dumpsys notification").contains("text=Core Lab toast")
        }

        tap("Show info snackbar")
        waitForText("Core Lab snackbar")
        // The info snackbar sits over the bottom controls until it expires;
        // wait it out so the next tap reaches its own button.
        waitForTextGone("Core Lab snackbar")

        tap("Show snackbar with action")
        waitForText("Core Lab snackbar with action")
        tapOverlay("Undo")
        waitForText("Result: action tapped")

        tap("Show confirm dialog")
        waitForText("Core Lab dialog")
        tapOverlay("Confirm")
        waitForText("Result: confirmed")

        tap("Show confirm dialog")
        waitForText("Core Lab dialog")
        tapOverlay("Dismiss")
        waitForText("Result: dismissed")
    }

    @Test
    fun location_permissionRequest_fixLiveUpdatesAndProviderOffError() {
        if (!hasLocationPermission()) {
            tap("Request location permission")
            clickSystemDialog("While using the app", "Allow")
            composeRule.waitUntil(timeoutMillis = 15_000) {
                hasLocationPermission()
            }
        }
        waitForText("Permission: granted")

        tap("Get one fix")
        waitForTextContaining("Fix: 45.5152")

        tap("Start live updates")
        waitForText("Stop live updates")
        composeRule.waitUntil(timeoutMillis = 60_000) {
            composeRule.onAllNodes(
                hasText("Fix: 45.5152", substring = true) and hasTestTag("corelab_live_fix"),
            ).fetchSemanticsNodes().isNotEmpty()
        }
        tap("Stop live updates")
        waitForText("Start live updates")

        shell("cmd location set-location-enabled false")
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitForText("GPS provider: off")

        tap("Get one fix")
        waitForText("Last error: ERR_LOCATION_PROVIDER_OFF")

        shell("cmd location set-location-enabled true")
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitForText("GPS provider: on")
    }
}
