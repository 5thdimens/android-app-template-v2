package com.template.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.template.core.foundation.result.Result
import com.template.core.notifications.NotificationCenter
import com.template.domain.network.port.NetworkPort
import com.template.domain.settings.port.UserPreferencesPort
import com.template.domain.survey.model.Survey
import com.template.domain.survey.model.SurveyCategory
import com.template.domain.survey.model.SyncStatus
import com.template.domain.survey.port.SessionPort
import com.template.domain.survey.port.SurveyRepositoryPort
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.io.File
import java.io.FileInputStream
import java.time.Instant
import java.util.regex.Pattern

/**
 * Full-app FieldSync E2E coverage for the PR fixes reachable through the
 * production UI + real Koin graph:
 * - editing a survey changes only what the user edited (no stored-field loss),
 * - clear-all requires confirmation, snapshots photos before clearing, and
 *   from Submission Detail only pops after the confirmed clear actually
 *   succeeds (including its photo cleanup),
 * - syncing the pending queue marks PENDING queued rows SYNCED but leaves
 *   DRAFT rows drafts,
 * - taking a photo on the New Survey form requests the declared CAMERA
 *   runtime permission before launching capture and surfaces the localized
 *   permission message on denial.
 *
 * Uses createEmptyComposeRule + a manual ActivityScenario so preconditions
 * (seeded repository, onboarding flag, permission state) are established
 * before MainActivity resolves its start route/ViewModel graph.
 */
@RunWith(AndroidJUnit4::class)
class FieldSyncPrFixesE2ETest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private val koin get() = GlobalContext.get()
    private val targetContext: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val device: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Before
    fun setUp() {
        shell("cmd connectivity airplane-mode disable")
        runBlocking {
            koin.get<SurveyRepositoryPort>().clearAllSurveys()
            koin.get<SessionPort>().signOut()
            koin.get<NotificationCenter>().clear()
            koin.get<UserPreferencesPort>().setOnboardingCompleted(true)
        }
    }

    @After
    fun tearDown() {
        scenario?.close()
        scenario = null
        testPhotoFile?.delete()
        testPhotoFile = null
        runBlocking {
            koin.get<SurveyRepositoryPort>().clearAllSurveys()
            koin.get<SessionPort>().signOut()
            koin.get<NotificationCenter>().clear()
        }
    }

    private fun launchApp() {
        val intent = android.content.Intent(
            targetContext,
            MainActivity::class.java,
        )
        check(scenario == null) { "Activity already launched in this test" }
        scenario = ActivityScenario.launch(intent)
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

    private fun waitForText(text: String, timeoutMillis: Long = 20_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForTextGone(text: String, timeoutMillis: Long = 15_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
        }
    }

    private suspend fun surveys(): List<Survey> =
        (koin.get<SurveyRepositoryPort>().observeSurveys().first() as Result.Success).value

    private fun waitForTextContaining(text: String, timeoutMillis: Long = 20_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodes(hasText(text, substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun seedTemplates() {
        runBlocking {
            val repo = koin.get<SurveyRepositoryPort>()
            repo.clearAllSurveys()
            repo.downloadTemplates()
        }
    }

    private fun seedSurveys(vararg surveys: Survey) {
        runBlocking {
            val repo = koin.get<SurveyRepositoryPort>()
            repo.clearAllSurveys()
            surveys.forEach { repo.saveSurvey(it) }
        }
    }

    private fun signInAndWaitForSurvey(name: String) {
        waitForText("FieldSync Authentication")
        composeRule.onNodeWithText("Sign in").performClick()
        waitForText(name)
    }

    private fun survey(
        id: String,
        name: String,
        status: SyncStatus,
        collectedAt: Instant,
    ): Survey = Survey(
        id = id,
        locationName = name,
        category = SurveyCategory.FLORA,
        sector = Survey.DEFAULT_SECTOR,
        collectedAt = collectedAt,
        syncStatus = status,
        metricSummary = "24.5 VWC",
        latitude = 45.5152,
        longitude = -122.6784,
        canopyCoverPct = 74.5,
        soilMoisturePct = 24.5,
    )

    @Test
    fun editWithoutChangingOtherFields_preservesStoredSurvey() {
        seedTemplates()
        val before = runBlocking { surveys().first { it.id == "sv-104" } }
        launchApp()
        signInAndWaitForSurvey("Canopy Density Transect 4A")

        composeRule.onNodeWithText("Canopy Density Transect 4A").performClick()
        waitForText("45.5152 N")
        composeRule.onNodeWithContentDescription("Edit").performClick()
        waitForText("Edit Survey")
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodes(
                hasSetTextAction() and hasAnyAncestor(hasTestTag("technician_notes_input")),
            ).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNode(
            hasSetTextAction() and hasAnyAncestor(hasTestTag("technician_notes_input")),
        ).performScrollTo().performTextReplacement("e2e edited note")
        composeRule.onNodeWithTag("queue_sync_button")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)

        composeRule.waitUntil(timeoutMillis = 20_000) {
            runBlocking { surveys().first { it.id == "sv-104" }.notes == "e2e edited note" }
        }
        val after = runBlocking { surveys().first { it.id == "sv-104" } }
        assertEquals(
            "editing notes must not alter any other stored field",
            before.copy(notes = "e2e edited note"),
            after,
        )
    }

    @Test
    fun clearAll_requiresConfirmation_deletesSnapshotPhotos_andDetailPopsAfterConfirm() {
        runBlocking {
            val repo = koin.get<SurveyRepositoryPort>()
            repo.clearAllSurveys()
            repo.downloadTemplates()
            val surveyDir = File(targetContext.filesDir, "survey").apply { mkdirs() }
            val photo = File(surveyDir, "e2e_clear_${System.nanoTime()}.jpg")
            photo.writeBytes(byteArrayOf(1, 2, 3, 4))
            val first = (repo.observeSurveys().first() as Result.Success).value
                .first { it.id == "sv-104" }
            repo.saveSurvey(first.copy(photoRef = photo.absolutePath))
            testPhotoFile = photo
        }
        val photo = testPhotoFile!!
        launchApp()
        signInAndWaitForSurvey("Canopy Density Transect 4A")

        // Cancel from the Surveys alerts sheet: nothing is deleted.
        composeRule.onNodeWithTag("header_alerts_button").performClick()
        waitForText("Sector 4 Sync & Alerts")
        composeRule.onNodeWithText("Clear Local Templates").performClick()
        waitForText("Delete all local surveys?")
        waitForTextContaining("Surveys to delete: 5")
        composeRule.onNodeWithText("Cancel").performClick()
        waitForTextGone("Delete all local surveys?")
        assertTrue("cancel must keep all surveys", runBlocking { surveys().size == 5 })
        assertTrue("cancel must keep the survey photo", photo.isFile)

        // Confirm from Submission Detail: must not pop before the dialog and
        // cleanup complete, then returns to the empty Surveys root.
        composeRule.onNodeWithText("Canopy Density Transect 4A").performClick()
        waitForText("45.5152 N")
        composeRule.onNodeWithTag("compact_alerts_button").performClick()
        waitForText("Sector 4 Sync & Alerts")
        composeRule.onNodeWithText("Clear Local Templates").performClick()
        waitForText("Delete all local surveys?")
        waitForTextContaining("Surveys to delete: 5")
        composeRule.onNodeWithText("Delete").performClick()

        waitForText("No Survey Templates Downloaded", timeoutMillis = 20_000)
        composeRule.waitUntil(timeoutMillis = 15_000) {
            runBlocking { surveys().isEmpty() } && !photo.exists()
        }
        assertEquals(emptyList<Survey>(), runBlocking { surveys() })
        assertFalse("clear-all must delete the snapshotted photo", photo.exists())
    }

    private var testPhotoFile: File? = null

    @Test
    fun syncAllPending_marksQueuedSynced_butLeavesDraftDraft() {
        seedSurveys(
            survey(
                id = "sv-e2e-pending",
                name = "E2E Pending Survey",
                status = SyncStatus.PENDING,
                collectedAt = Instant.parse("2026-12-11T10:00:00Z"),
            ),
            survey(
                id = "sv-e2e-draft",
                name = "E2E Draft Survey",
                status = SyncStatus.DRAFT,
                collectedAt = Instant.parse("2026-12-10T10:00:00Z"),
            ),
        )
        launchApp()
        signInAndWaitForSurvey("E2E Pending Survey")
        waitForText("E2E Draft Survey")
        composeRule.waitUntil(timeoutMillis = 20_000) {
            runBlocking { koin.get<NetworkPort>().current().isOnline }
        }

        composeRule.onNodeWithTag("header_alerts_button").performClick()
        waitForText("Sector 4 Sync & Alerts")
        composeRule.onNodeWithText("Transmit Pending Queue").performClick()

        var meteredPrompt = false
        composeRule.waitUntil(timeoutMillis = 20_000) {
            if (composeRule.onAllNodesWithText("Metered connection")
                    .fetchSemanticsNodes().isNotEmpty()
            ) {
                meteredPrompt = true
                true
            } else {
                runBlocking {
                    surveys().first { it.id == "sv-e2e-pending" }.syncStatus == SyncStatus.SYNCED
                }
            }
        }
        if (meteredPrompt) {
            composeRule.onNodeWithText("Continue").performClick()
        }
        composeRule.waitUntil(timeoutMillis = 20_000) {
            runBlocking {
                val byId = surveys().associateBy { it.id }
                byId["sv-e2e-pending"]?.syncStatus == SyncStatus.SYNCED &&
                    byId["sv-e2e-draft"]?.syncStatus == SyncStatus.DRAFT
            }
        }
        // UI reflects both the synced queued row and the untouched draft.
        waitForText("Synced")
        waitForText("Draft")
        val after = runBlocking { surveys().associateBy { it.id } }
        assertEquals(SyncStatus.SYNCED, after.getValue("sv-e2e-pending").syncStatus)
        assertEquals(SyncStatus.DRAFT, after.getValue("sv-e2e-draft").syncStatus)
    }

    @Test
    fun newSurveyCameraWithoutPermission_requestsPermissionThenShowsErrorWithoutCapturing() {
        // Revoking CAMERA from a running instrumentation process kills it;
        // like the CameraPermission*E2ETests this needs a fresh install
        // (`pm clear`) or its own un-granted invocation. The run for this
        // class clears app data first.
        assumeFalse(
            "camera already granted; needs a fresh install for the New Survey permission path",
            targetContext.checkSelfPermission(Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
        seedTemplates()
        launchApp()
        signInAndWaitForSurvey("Canopy Density Transect 4A")
        composeRule.onNodeWithText("New Survey").performClick()
        waitForText("Grid Sector 4, Phase 2 Entry")

        composeRule.onNodeWithText("Take Photo").performScrollTo().performClick()
        // Fresh installs show the real system dialog; if the permission was
        // already permanently denied the launcher callback still fires false.
        val systemDialog = device.wait(
            Until.findObject(By.text(Pattern.compile("While using the app|Allow|Don.t allow"))),
            5_000,
        )
        if (systemDialog != null) {
            val deny = device.wait(Until.findObject(By.text(Pattern.compile("Don.t allow"))), 10_000)
            check(deny != null) { "System camera permission deny button did not appear" }
            deny.click()
            device.waitForIdle()
        }

        waitForText("Camera permission wasn't granted. Allow it in system Settings, or choose a file instead.")
        // Still on the form, never launched an external capture screen.
        waitForText("Grid Sector 4, Phase 2 Entry")
        assertFalse(
            "denied permission must not launch camera capture",
            composeRule.onAllNodesWithText("Capture").fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
