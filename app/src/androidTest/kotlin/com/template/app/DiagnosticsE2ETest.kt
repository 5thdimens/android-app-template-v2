package com.template.app

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.template.core.foundation.log.Logger
import com.template.core.foundation.result.Result
import com.template.core.notifications.NotificationCenter
import com.template.domain.media.port.MediaRepositoryPort
import com.template.domain.media.usecase.ImportPickedImageUseCase
import com.template.domain.survey.port.SessionPort
import com.template.domain.survey.port.SurveyRepositoryPort
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream

/**
 * Debug-only Diagnostics screen E2E: scrubbed on-device telemetry +
 * clipboard export, and the explicit remote upload/download round-trip
 * against the configured HTTPS backend (skipped when the default
 * example.invalid placeholder is compiled in).
 */
@RunWith(AndroidJUnit4::class)
class DiagnosticsE2ETest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private var seededMediaId: String? = null

    @Before
    fun setUp() {
        runBlocking {
            val koin = GlobalContext.get()
            koin.get<SurveyRepositoryPort>().clearAllSurveys()
            koin.get<SessionPort>().signOut()
            koin.get<NotificationCenter>().clear()
        }
    }

    @After
    fun tearDown() {
        seededMediaId?.let { id ->
            runBlocking {
                runCatching { GlobalContext.get().get<MediaRepositoryPort>().delete(id) }
            }
        }
        seededMediaId = null
        runBlocking {
            val koin = GlobalContext.get()
            koin.get<SurveyRepositoryPort>().clearAllSurveys()
            koin.get<SessionPort>().signOut()
            koin.get<NotificationCenter>().clear()
        }
    }

    private fun waitForText(text: String, timeoutMillis: Long = 15_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text, substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun signInDownloadAndOpenDiagnostics() {
        waitForText("FieldSync Authentication")
        composeRule.onNodeWithText("Sign in").performClick()
        waitForText("No Survey Templates Downloaded")
        composeRule.onNodeWithText("Download Templates").performClick()
        waitForText("Canopy Density Transect 4A")
        composeRule.onNodeWithContentDescription("Notifications").performClick()
        waitForText("Sector 4 Sync & Alerts")
        composeRule.onNodeWithText("Settings").performClick()
        waitForText("Appearance")
        composeRule.onNodeWithText("Open diagnostics").performScrollTo().performClick()
        waitForText("Diagnostics")
    }

    private fun pngBytes(): ByteArray {
        val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            out.toByteArray()
        }
    }

    @Test
    fun logs_areScrubbedAndCanBeCopiedAndCleared() {
        val logger = GlobalContext.get().get<Logger>()
        logger.warn("DiagTest", "contact elena@example.com token=secret-token-42")
        signInDownloadAndOpenDiagnostics()

        waitForText("contact *** token=***")
        val copy = composeRule.onNodeWithTag("diagnostics_copy_logs_button")
        copy.performScrollTo().performClick()

        val clipboard = InstrumentationRegistry.getInstrumentation().targetContext
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        composeRule.waitUntil(timeoutMillis = 10_000) {
            clipboard.primaryClip?.getItemAt(0)?.text?.toString()
                ?.contains("contact *** token=***") == true
        }
        val copied = clipboard.primaryClip!!.getItemAt(0).text.toString()
        assert(!copied.contains("elena@example.com")) { "PII leaked into clipboard: $copied" }
        assert(!copied.contains("secret-token-42")) { "token leaked into clipboard: $copied" }
        waitForText("Diagnostics copied.")

        composeRule.onNodeWithTag("diagnostics_clear_logs_button").performScrollTo().performClick()
        waitForText("No recent log events.")
    }

    @Test
    fun remoteUploadAndDownload_roundTripThroughProductionPorts() {
        assumeFalse(
            "App built with placeholder backend URL; rebuild with -PapiBaseUrl=<local mock>",
            BuildConfig.API_BASE_URL.contains("example.invalid"),
        )
        val imported = runBlocking {
            GlobalContext.get().get<ImportPickedImageUseCase>()(
                openStream = { ByteArrayInputStream(pngBytes()) },
                mimeType = "image/png",
            )
        }
        val media = (imported as Result.Success).value
        seededMediaId = media.id
        loggerInfo("Seeded media ${media.id}")

        signInDownloadAndOpenDiagnostics()
        waitForText("Latest photo:")
        waitForText("Online")
        composeRule.onNodeWithTag("diagnostics_upload_button").performScrollTo().performClick()
        waitForText("Uploaded · ID", timeoutMillis = 30_000)
        composeRule.onNodeWithTag("diagnostics_upload_result").performScrollTo()
        composeRule.onNodeWithTag("diagnostics_download_button").performScrollTo().performClick()
        waitForText("Downloaded", timeoutMillis = 30_000)
        waitForText("checksum verified")
        composeRule.onNodeWithTag("diagnostics_download_result").performScrollTo()
        // Temp download copy is cleaned up after verification.
        val tempFiles = File(
            InstrumentationRegistry.getInstrumentation().targetContext.filesDir,
            "tmp",
        ).listFiles()?.filter { it.name.endsWith(".tmp") || it.name.startsWith("blob_") }
        assert(tempFiles.isNullOrEmpty()) { "temp download left behind: $tempFiles" }
    }

    private fun loggerInfo(message: String) {
        GlobalContext.get().get<Logger>().warn("DiagTest", message)
    }
}
