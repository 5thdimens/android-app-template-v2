package com.template.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.content.ClipboardManager
import android.content.Context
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
 * E2E coverage for the core ports wired into production surfaces:
 * clipboard copy on Submission Detail, offline network banner + sync
 * guard, and the FieldSync surfaces needed by the location journey.
 */
@RunWith(AndroidJUnit4::class)
class CoreSurfacesE2ETest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun setUp() {
        resetFieldSyncState()
        shell("cmd connectivity airplane-mode disable")
    }

    @After
    fun tearDown() {
        shell("cmd connectivity airplane-mode disable")
        resetFieldSyncState()
    }

    private fun resetFieldSyncState() {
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

    private fun waitForGone(text: String, timeoutMillis: Long = 20_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun signInAndDownloadTemplates() {
        waitForText("FieldSync Authentication")
        composeRule.onNodeWithText("Sign in").performClick()
        waitForText("No Survey Templates Downloaded")
        composeRule.onNodeWithText("Download Templates").performClick()
        waitForText("Canopy Density Transect 4A")
    }

    private fun openAlertsSheet() {
        composeRule.onNodeWithContentDescription("Notifications").performClick()
        waitForText("Sector 4 Sync & Alerts")
    }

    @Test
    fun copySurveyDetails_writesPlainTextToClipboardAndConfirms() {
        signInAndDownloadTemplates()
        composeRule.onNodeWithText("Canopy Density Transect 4A").performClick()
        waitForText("45.5152 N")
        composeRule.onNodeWithContentDescription("Copy details").performClick()

        val clipboard = InstrumentationRegistry.getInstrumentation().targetContext
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        composeRule.waitUntil(timeoutMillis = 10_000) {
            clipboard.primaryClip?.getItemAt(0)?.text?.toString()
                ?.contains("Canopy Density Transect 4A") == true
        }
        val clip = clipboard.primaryClip!!
        val item = clip.getItemAt(0)
        val text = item.text.toString()
        assert(text.contains("45.5152 N, 122.6784 W")) { "missing coordinates in: $text" }
        assert(text.contains("2026-12-09 14:22 UTC")) { "missing timestamp in: $text" }
        assert(text.contains("Canopy cover: 74.5%")) { "missing canopy in: $text" }
        assert(item.uri == null && item.intent == null) { "clipboard must be plain text only" }
        waitForText("Survey details copied.")
    }

    @Test
    fun offline_bannerAndSyncGuard_thenOnlineSyncMarksPendingSynced() {
        signInAndDownloadTemplates()
        waitForText("12 pending")

        shell("cmd connectivity airplane-mode enable")
        composeRule.waitUntil(timeoutMillis = 20_000) {
            composeRule.onAllNodesWithText("You're offline. Changes stay on this device.")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("app_network_banner").assertIsDisplayed()

        openAlertsSheet()
        composeRule.onNodeWithText("Transmit Pending Queue").performClick()
        waitForText("You're offline. Connect to the internet to sync.")
        // Still pending after the blocked sync attempt.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("12 pending").fetchSemanticsNodes().isNotEmpty()
        }

        shell("cmd connectivity airplane-mode disable")
        waitForGone("You're offline. Changes stay on this device.", timeoutMillis = 30_000)

        openAlertsSheet()
        composeRule.onNodeWithText("Transmit Pending Queue").performClick()
        // Reconnect may briefly select the metered cellular transport before
        // Wi-Fi validates; handle the friendly metered confirmation either way.
        var meteredPrompt = false
        composeRule.waitUntil(timeoutMillis = 15_000) {
            if (composeRule.onAllNodesWithText("Metered connection")
                    .fetchSemanticsNodes().isNotEmpty()
            ) {
                meteredPrompt = true
                true
            } else {
                composeRule.onAllNodesWithText("Synced")
                    .fetchSemanticsNodes().isNotEmpty()
            }
        }
        if (meteredPrompt) {
            composeRule.onNodeWithText("Continue").performClick()
        }
        waitGonePendingAndSynced()
    }

    private fun waitGonePendingAndSynced() {
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText("12 pending").fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithText("Synced").fetchSemanticsNodes().isNotEmpty()
        }
    }
}
