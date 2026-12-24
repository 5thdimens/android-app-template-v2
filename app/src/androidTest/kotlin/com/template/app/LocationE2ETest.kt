package com.template.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.template.core.notifications.NotificationCenter
import com.template.domain.survey.port.SessionPort
import com.template.domain.survey.port.SurveyRepositoryPort
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.io.FileInputStream

/**
 * Real location-permission + LocationManager journey on the New Survey
 * form. Run on a fresh app install (location permission not yet granted)
 * with the emulator GPS feed active (`adb emu geo fix -122.6784 45.5152`
 * repeatedly): the first tap exercises the in-app rationale, the system
 * permission dialog, a real fix autofilling the GPS field, and the
 * provider-off Settings recovery state.
 */
@RunWith(AndroidJUnit4::class)
class LocationE2ETest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun setUp() {
        shell("cmd location set-location-enabled true")
        runBlocking {
            val koin = GlobalContext.get()
            koin.get<SurveyRepositoryPort>().clearAllSurveys()
            koin.get<SessionPort>().signOut()
            koin.get<NotificationCenter>().clear()
        }
    }

    @After
    fun tearDown() {
        shell("cmd location set-location-enabled true")
        runBlocking {
            val koin = GlobalContext.get()
            koin.get<SurveyRepositoryPort>().clearAllSurveys()
            koin.get<SessionPort>().signOut()
            koin.get<NotificationCenter>().clear()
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

    private fun waitForTextGone(text: String, timeoutMillis: Long = 15_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun gpsField() = composeRule.onNode(
        hasSetTextAction() and hasAnyAncestor(hasTestTag("survey_gps_input")),
    )

    private fun hasLocationPermission(): Boolean {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ).any {
            context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun clickSystemPermissionDeny() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val pattern = java.util.regex.Pattern.compile("Don.t allow")
        val button = device.wait(Until.findObject(By.text(pattern)), 20_000)
        check(button != null) { "System permission deny button did not appear" }
        button.click()
        device.waitForIdle()
    }

    @Test
    fun useCurrentLocation_denyTwice_openSettings_allow_autofill_andProviderOffRecovery() {
        waitForText("FieldSync Authentication")
        composeRule.onNodeWithText("Sign in").performClick()
        waitForText("No Survey Templates Downloaded")
        composeRule.onNodeWithText("Download Templates").performClick()
        waitForText("Canopy Density Transect 4A")
        composeRule.onNodeWithText("New Survey").performClick()
        waitForText("Grid Sector 4, Phase 2 Entry")

        val useLocation = composeRule.onNodeWithText("Use current location")
        useLocation.performScrollTo()
        useLocation.performClick()

        if (!hasLocationPermission()) {
            // 1. Rationale -> system dialog -> first denial: retryable state.
            waitForText("Use your location?")
            composeRule.onNodeWithText("Continue").performClick()
            clickSystemPermissionDeny()
            waitForText("Location permission wasn't granted. Try again or enter coordinates manually.")
            waitForText("Use current location")

            // 2. Retry -> second denial: permanent denial with Settings action.
            composeRule.onNodeWithText("Use current location").performScrollTo().performClick()
            waitForText("Use your location?")
            composeRule.onNodeWithText("Continue").performClick()
            clickSystemPermissionDeny()
            waitForText("Location permission is off. Enable it in Settings to autofill coordinates.")
            waitForText("Open settings")

            // 3. Open app Settings deep link, then grant and return.
            composeRule.onNodeWithText("Open settings").performScrollTo().performClick()
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            check(device.wait(Until.hasObject(By.pkg("com.android.settings")), 15_000)) {
                "Open settings did not land in com.android.settings"
            }
            shell("pm grant ${composeRule.activity.packageName} android.permission.ACCESS_FINE_LOCATION")
            shell("pm grant ${composeRule.activity.packageName} android.permission.ACCESS_COARSE_LOCATION")
            device.pressBack()
            composeRule.waitUntil(timeoutMillis = 15_000) {
                hasLocationPermission() && device.currentPackageName == composeRule.activity.packageName
            }
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithText("Use current location")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Use current location").performScrollTo().performClick()
        }

        // Host feeds `adb emu geo fix -122.6784 45.5152` while the suite runs.
        composeRule.waitUntil(timeoutMillis = 45_000) {
            composeRule.onAllNodes(
                hasSetTextAction() and hasAnyAncestor(hasTestTag("survey_gps_input")) and
                    hasText("45.5152 N, 122.6784 W", substring = true),
            ).fetchSemanticsNodes().isNotEmpty()
        }
        gpsField().performScrollTo()
        composeRule.onAllNodesWithText("45.5152 N, 122.6784 W")
            .fetchSemanticsNodes().isNotEmpty()
        waitForText("Update location")

        // Provider off: background/foreground triggers ON_RESUME refresh.
        shell("cmd location set-location-enabled false")
        // Stock API 37 Google APIs images surface a GMS "No location access"
        // warning activity over the app; close it so ActivityScenario can
        // resume the screen and observe ON_RESUME.
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val gmsClose = device.wait(Until.findObject(By.text("Close")), 5_000)
        if (gmsClose != null) {
            gmsClose.click()
            device.waitForIdle()
        }
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitForText("Location services are turned off. Turn them on to autofill coordinates.")
        waitForText("Open settings")

        // Provider back on: state recovers without losing the filled field.
        shell("cmd location set-location-enabled true")
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitForTextGone("Location services are turned off. Turn them on to autofill coordinates.")
        composeRule.onNodeWithTag("survey_location_card").performScrollTo()
        waitForText("Update location")
        composeRule.onAllNodes(
            hasSetTextAction() and hasAnyAncestor(hasTestTag("survey_gps_input")) and
                hasText("45.5152 N, 122.6784 W", substring = true),
        ).fetchSemanticsNodes().let { nodes ->
            check(nodes.isNotEmpty()) { "Autofilled GPS text must survive provider recovery" }
        }
    }
}
