package com.template.feature.fieldsync

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.notifications.DefaultNotificationCenter
import com.template.core.notifications.NotificationCenter
import com.template.feature.fieldsync.common.surveyErrorKeyToUiText
import com.template.domain.media.model.StoredFile
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.port.FileStorePort
import com.template.domain.location.model.LocationFix
import com.template.domain.location.model.LocationRequest
import com.template.domain.location.port.LocationPort
import com.template.domain.location.usecase.GetCurrentLocationUseCase
import com.template.domain.location.usecase.ObserveLocationUpdatesUseCase
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.port.PermissionPort
import com.template.domain.permission.usecase.CheckPermissionUseCase
import com.template.domain.permission.usecase.RecordPermissionOutcomeUseCase
import com.template.domain.survey.model.ExposureCondition
import com.template.domain.survey.model.Survey
import com.template.domain.survey.model.SurveyCategory
import com.template.domain.survey.model.SyncStatus
import com.template.domain.survey.model.VegetationType
import com.template.domain.survey.port.SurveyRepositoryPort
import com.template.domain.survey.usecase.DeleteSurveyPhotoUseCase
import com.template.domain.survey.usecase.ImportSurveyPhotoUseCase
import com.template.domain.survey.usecase.ObserveSurveyByIdUseCase
import com.template.domain.survey.usecase.SaveSurveyUseCase
import com.template.feature.fieldsync.newsurvey.NewSurveyScreen
import com.template.feature.fieldsync.newsurvey.NewSurveyViewModel
import com.template.uikit.theme.Theme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.time.Instant

/** In-memory survey repo fake (feature tests stay behind domain ports). */
private class FakeSurveyRepository : SurveyRepositoryPort {
    val surveys = MutableStateFlow<List<Survey>>(emptyList())
    var saved: Survey? = null

    override fun observeSurveys(): Flow<AppResult<List<Survey>>> =
        surveys.map { Result.Success(it) }

    override fun observeSurveyById(id: String): Flow<AppResult<Survey?>> =
        surveys.map { list -> Result.Success(list.firstOrNull { it.id == id }) }

    override fun observeTemplatesDownloaded(): Flow<Boolean> = MutableStateFlow(true)

    override suspend fun downloadTemplates(): AppResult<Unit> = Result.Success(Unit)

    override suspend fun saveSurvey(survey: Survey): AppResult<Unit> {
        saved = survey
        surveys.value = surveys.value.filter { it.id != survey.id } + survey
        return Result.Success(Unit)
    }

    override suspend fun deleteSurvey(id: String): AppResult<Unit> {
        surveys.value = surveys.value.filter { it.id != id }
        return Result.Success(Unit)
    }

    override suspend fun syncAllPending(): AppResult<Unit> = Result.Success(Unit)

    override suspend fun clearAllSurveys(): AppResult<Unit> {
        surveys.value = emptyList()
        return Result.Success(Unit)
    }
}

/**
 * File-store fake backed by a real private-ish dir (cacheDir/survey), so
 * the photo lifecycle test can assert actual bytes land in internal
 * storage and are deleted on remove — without dragging :core:files in.
 */
private class FakeFileStore : FileStorePort {
    private val dir: File by lazy {
        File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "survey")
            .apply { mkdirs() }
    }
    private var counter = 0

    override suspend fun saveImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> = saveSurveyImageStream(input, mimeType, maxBytes)

    override suspend fun saveSurveyImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> {
        val bytes = input.readBytes()
        val file = File(dir, "img_test_${counter++}.jpg")
        file.writeBytes(bytes)
        return Result.Success(
            StoredFile(
                ref = file.absolutePath,
                mimeType = mimeType ?: "image/jpeg",
                sizeBytes = bytes.size.toLong(),
            ),
        )
    }

    override suspend fun createTempFile(): AppResult<String> =
        Result.Success(File(dir, "tmp_${counter++}.tmp").absolutePath)

    override suspend fun promoteTempFile(
        tempRef: String,
        mimeType: String,
    ): AppResult<StoredFile> = Result.Success(
        StoredFile(tempRef, mimeType, 1),
    )

    override suspend fun delete(ref: String): AppResult<Unit> {
        File(ref).delete()
        return Result.Success(Unit)
    }

    override suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit> =
        Result.Success(Unit)

    // Remote blob APIs are unused by this fake's suites; fail loudly if hit.
    override suspend fun openReadStream(ref: String): AppResult<InputStream> =
        throw UnsupportedOperationException("openReadStream not in this fake")

    override suspend fun saveStreamToTemp(input: InputStream, maxBytes: Long): AppResult<StoredBlob> =
        throw UnsupportedOperationException("saveStreamToTemp not in this fake")

    override suspend fun promoteTempBlob(tempRef: String, mimeType: String): AppResult<StoredBlob> =
        throw UnsupportedOperationException("promoteTempBlob not in this fake")

    override suspend fun listMediaRefs(): AppResult<List<String>> = Result.Success(emptyList())
}

private class FakePermissionPort : PermissionPort {
    var state: PermissionState = PermissionState.NotDetermined
    private val flow = MutableStateFlow<PermissionState>(state)

    override suspend fun check(permission: AppPermission): PermissionState = state

    override fun observe(permission: AppPermission): Flow<PermissionState> = flow

    override suspend fun recordRequestOutcome(permission: AppPermission, granted: Boolean) {
        state = if (granted) PermissionState.Granted else PermissionState.Denied(canAskAgain = true)
        flow.value = state
    }
}

private class FakeLocationPort : LocationPort {
    override suspend fun isEnabled(): Boolean = true

    override suspend fun current(request: LocationRequest): AppResult<LocationFix> =
        Result.Success(
            LocationFix(
                latitude = 45.5152,
                longitude = -122.6784,
                accuracyMeters = 8f,
                capturedAtMillis = 1_700_000_000_000L,
            ),
        )

    override fun updates(request: LocationRequest): Flow<AppResult<LocationFix>> =
        MutableStateFlow<AppResult<LocationFix>>(Result.Success(
            LocationFix(45.5152, -122.6784, capturedAtMillis = 1_700_000_000_000L),
        ))

    override suspend fun lastKnown(): AppResult<LocationFix> = current(LocationRequest.BALANCED)

    override fun openLocationSettings() = Unit
}

@RunWith(AndroidJUnit4::class)
class NewSurveyFormTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun field(tag: String) = composeRule.onNode(
        hasSetTextAction() and hasAnyAncestor(hasTestTag(tag)),
    )

    private fun newViewModel(
        repo: FakeSurveyRepository,
        store: FakeFileStore,
        notifier: NotificationCenter = DefaultNotificationCenter(),
        surveyId: String = "",
    ): NewSurveyViewModel {
        val permission = FakePermissionPort()
        val location = FakeLocationPort()
        return NewSurveyViewModel(
            surveyId = surveyId,
            observeSurveyById = ObserveSurveyByIdUseCase(repo),
            saveSurvey = SaveSurveyUseCase(repo),
            importSurveyPhoto = ImportSurveyPhotoUseCase(store),
            deleteSurveyPhoto = DeleteSurveyPhotoUseCase(store),
            notifier = notifier,
            checkPermission = CheckPermissionUseCase(permission),
            recordPermissionOutcome = RecordPermissionOutcomeUseCase(permission),
            getCurrentLocation = GetCurrentLocationUseCase(location),
            observeLocationUpdates = ObserveLocationUpdatesUseCase(location),
        )
    }

    private fun setForm(
        vm: NewSurveyViewModel,
        isEdit: Boolean = false,
        onSaved: () -> Unit,
    ) {
        composeRule.setContent {
            Theme {
                NewSurveyScreen(
                    viewModel = vm,
                    isEdit = isEdit,
                    onBack = {},
                    onSaved = onSaved,
                    onSelectTab = {},
                )
            }
        }
    }

    @Test
    fun completeForm_savesWithAllInputs() {
        val repo = FakeSurveyRepository()
        val vm = newViewModel(repo, FakeFileStore())
        var saved = false
        setForm(vm) { saved = true }

        field("survey_location_input").performScrollTo().performTextReplacement("Transect E2E 9")
        field("canopy_cover_input").performScrollTo().performTextReplacement("88.5")

        // Dropdown: open, pick Riparian, verify via state.
        composeRule.onNodeWithTag("vegetation_dropdown").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithText("Riparian Woodland").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithText("Riparian Woodland").performClick()
        composeRule.waitForIdle()
        assertEquals(VegetationType.RIPARIAN_WOODLAND, vm.state.value.vegetationType)

        // Radio tile + checkbox tile.
        composeRule.onNodeWithText("Partial Shading").performScrollTo().performClick()
        composeRule.onNodeWithText("Erosion risk visible").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(ExposureCondition.PARTIAL_SHADING, vm.state.value.exposure)
        assertTrue(vm.state.value.erosionRisk)

        // Date + time pickers open and confirm.
        composeRule.onNodeWithTag("survey_date_field").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithText("OK").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithText("OK").performClick()
        composeRule.onNodeWithTag("survey_time_field").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithText("Select Collection Time").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithText("OK").performClick()

        // Notes with counter.
        field("technician_notes_input").performScrollTo().performTextInput("dense understory")
        composeRule.waitForIdle()
        assertEquals("dense understory", vm.state.value.notes)

        // Queue sync persists everything.
        composeRule.onNodeWithText("Queue Sync").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) { saved }

        val survey = repo.saved
        assertNotNull(survey)
        assertEquals("Transect E2E 9", survey!!.locationName)
        assertEquals(88.5, survey.canopyCoverPct!!, 0.001)
        assertEquals(VegetationType.RIPARIAN_WOODLAND, survey.vegetationType)
        assertEquals(ExposureCondition.PARTIAL_SHADING, survey.exposure)
        assertTrue(survey.erosionRisk)
        assertEquals("dense understory", survey.notes)
        assertNull(survey.photoRef)
        assertNotNull(survey.latitude)
    }

    @Test
    fun invalidGps_blocksSaveUntilFixed() {
        val repo = FakeSurveyRepository()
        val center = DefaultNotificationCenter()
        val vm = newViewModel(repo, FakeFileStore(), center)
        var saved = false
        setForm(vm) { saved = true }

        field("survey_location_input").performScrollTo().performTextReplacement("GPS Transect")
        field("survey_gps_input").performScrollTo().performTextReplacement("not-a-fix")
        composeRule.waitForIdle()
        assertEquals("gps replacement must reach VM", "not-a-fix", vm.state.value.gpsText)
        composeRule.onNodeWithText("Queue Sync").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(
            "gps error must enqueue a snackbar",
            surveyErrorKeyToUiText("survey_error_gps"),
            center.snackbars.value.single().message,
        )
        // The same GPS message renders twice (inline helper + snackbar),
        // so assert on VM state + existence rather than a single node.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            vm.state.value.gpsError &&
                composeRule.onAllNodesWithText(
                    "Enter coordinates like 37.7749 N, 122.4194 W.",
                ).fetchSemanticsNodes().isNotEmpty()
        }
        assertFalse(saved)
        assertNull(repo.saved)

        field("survey_gps_input").performScrollTo().performTextReplacement("45.5152, -122.6784")
        // The error snackbar may still overlay the action bar and swallow
        // a touch tap — invoke the button's OnClick semantics directly.
        composeRule.onNodeWithText("Queue Sync").performScrollTo()
        // Button merges descendants: OnClick lives on the text node itself.
        composeRule.onNodeWithText("Queue Sync")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 10_000) { saved }
        assertEquals(45.5152, repo.saved!!.latitude!!, 0.0001)
    }

    @Test
    fun photoImport_landsInPrivateStorageAndRemoveDeletes() {
        val repo = FakeSurveyRepository()
        val store = FakeFileStore()
        val vm = newViewModel(repo, store)
        setForm(vm) {}

        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val bytes = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
            out.toByteArray()
        }
        assertTrue(bytes.isNotEmpty())

        vm.onPhotoBytesPicked(bytes)
        composeRule.waitUntil(timeoutMillis = 5_000) { vm.state.value.photoRef != null }

        val ref = vm.state.value.photoRef!!
        val file = File(ref)
        assertTrue("photo must live in the private survey area: $ref", file.exists())
        assertTrue(ref.contains("/survey/"))
        assertEquals(bytes.size.toLong(), file.length())

        vm.onPhotoRemoved()
        composeRule.waitUntil(timeoutMillis = 5_000) { vm.state.value.photoRef == null }
        composeRule.waitForIdle()
        assertFalse("removed photo file must be deleted", file.exists())
    }

    private fun storedSurveyWithPhoto(photoRef: String): Survey = Survey(
        id = "sv-edit-e2e",
        locationName = "Existing Site",
        category = SurveyCategory.FLORA,
        sector = Survey.DEFAULT_SECTOR,
        collectedAt = Instant.parse("2026-12-09T14:22:00Z"),
        syncStatus = SyncStatus.PENDING,
        metricSummary = "24.5 VWC",
        latitude = 45.5152,
        longitude = -122.6784,
        canopyCoverPct = 74.5,
        vegetationType = VegetationType.DECIDUOUS_BROADLEAF,
        soilMoisturePct = 24.5,
        exposure = ExposureCondition.FULL_SUN,
        notes = "old notes",
        photoRef = photoRef,
    )

    private fun clearViewModel(vm: ViewModel) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ViewModelStore().run {
                put("vm", vm)
                clear()
            }
        }
    }

    @Test
    fun editSurvey_replacingSavedPhoto_deletesOldOnlyAfterSave() {
        val repo = FakeSurveyRepository()
        val store = FakeFileStore()
        val old = runBlocking {
            (store.saveSurveyImageStream(
                ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)),
                "image/jpeg",
                1024,
            ) as Result.Success).value
        }
        val oldFile = File(old.ref)
        repo.surveys.value = listOf(storedSurveyWithPhoto(old.ref))
        val vm = newViewModel(repo, store, surveyId = "sv-edit-e2e")
        setForm(vm, isEdit = true) {}
        composeRule.waitUntil(timeoutMillis = 5_000) { vm.state.value.photoRef == old.ref }
        assertTrue("seed saved photo must exist", oldFile.isFile)

        vm.onPhotoBytesPicked(byteArrayOf(9, 8, 7))
        composeRule.waitUntil(timeoutMillis = 5_000) {
            val ref = vm.state.value.photoRef
            ref != null && ref != old.ref
        }
        val newRef = vm.state.value.photoRef!!
        val newFile = File(newRef)
        assertTrue("new import must exist", newFile.isFile)
        assertTrue("saved photo must survive replacement before save", oldFile.isFile)

        vm.onSaveDraft()
        composeRule.waitUntil(timeoutMillis = 10_000) { repo.saved?.photoRef == newRef }
        composeRule.waitForIdle()
        assertFalse("old saved photo is deleted only after the save completes", oldFile.isFile)
        assertTrue("new saved photo remains", newFile.isFile)
        newFile.delete()
    }

    @Test
    fun editSurvey_removeSavedPhotoAndAbandonImport_keepsSavedDeletesUnsaved() {
        val repo = FakeSurveyRepository()
        val store = FakeFileStore()
        val old = runBlocking {
            (store.saveSurveyImageStream(
                ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)),
                "image/jpeg",
                1024,
            ) as Result.Success).value
        }
        val oldFile = File(old.ref)
        repo.surveys.value = listOf(storedSurveyWithPhoto(old.ref))
        val vm = newViewModel(repo, store, surveyId = "sv-edit-e2e")
        setForm(vm, isEdit = true) {}
        composeRule.waitUntil(timeoutMillis = 5_000) { vm.state.value.photoRef == old.ref }

        vm.onPhotoRemoved()
        composeRule.waitUntil(timeoutMillis = 5_000) { vm.state.value.photoRef == null }
        assertTrue("removing a saved photo before saving must keep its file", oldFile.isFile)

        vm.onPhotoBytesPicked(byteArrayOf(5, 6, 7))
        composeRule.waitUntil(timeoutMillis = 5_000) { vm.state.value.photoRef != null }
        val newRef = vm.state.value.photoRef!!
        val newFile = File(newRef)
        assertTrue("abandoned import must exist before leaving", newFile.isFile)

        clearViewModel(vm)
        composeRule.waitUntil(timeoutMillis = 5_000) { !newFile.exists() }
        assertTrue("saved survey photo must survive leaving without saving", oldFile.isFile)
        assertNull("no survey was saved", repo.saved)
        oldFile.delete()
    }
}
