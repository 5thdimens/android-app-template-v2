package com.template.feature.fieldsync

import com.template.core.foundation.clipboard.ClipboardPort
import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.notifications.DefaultNotificationCenter
import com.template.core.notifications.DialogActionRole
import com.template.core.notifications.UiText
import com.template.domain.location.model.LocationFix
import com.template.domain.location.model.LocationRequest
import com.template.domain.location.port.LocationPort
import com.template.domain.location.usecase.GetCurrentLocationUseCase
import com.template.domain.location.usecase.ObserveLocationUpdatesUseCase
import com.template.domain.network.model.NetworkState
import com.template.domain.network.model.NetworkTransport
import com.template.domain.network.port.NetworkPort
import com.template.domain.network.usecase.ObserveNetworkUseCase
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.port.PermissionPort
import com.template.domain.permission.usecase.CheckPermissionUseCase
import com.template.domain.permission.usecase.RecordPermissionOutcomeUseCase
import com.template.domain.survey.model.Survey
import com.template.domain.survey.port.SurveyRepositoryPort
import com.template.domain.survey.usecase.ClearAllSurveysUseCase
import com.template.domain.survey.usecase.DeleteSurveyPhotoUseCase
import com.template.domain.survey.usecase.DeleteSurveyUseCase
import com.template.domain.survey.usecase.DownloadTemplatesUseCase
import com.template.domain.survey.usecase.ImportSurveyPhotoUseCase
import com.template.domain.survey.usecase.ObserveSessionEmailUseCase
import com.template.domain.survey.usecase.ObserveSurveyByIdUseCase
import com.template.domain.survey.usecase.ObserveSurveysUseCase
import com.template.domain.survey.usecase.ObserveTemplatesDownloadedUseCase
import com.template.domain.survey.usecase.SaveSurveyUseCase
import com.template.domain.survey.usecase.SignInUseCase
import com.template.domain.survey.usecase.SignOutUseCase
import com.template.domain.survey.usecase.SyncAllPendingUseCase
import com.template.domain.survey.port.SessionPort
import com.template.domain.survey.model.SurveyCategory
import com.template.domain.survey.model.SyncStatus
import com.template.feature.fieldsync.detail.SubmissionDetailViewModel
import com.template.feature.fieldsync.newsurvey.NewSurveyViewModel
import com.template.feature.fieldsync.newsurvey.SurveyLocationError
import com.template.feature.fieldsync.surveys.SurveysViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.InputStream
import java.time.Instant

private class FakeSurveyRepo : SurveyRepositoryPort {
    val surveys = MutableStateFlow<List<Survey>>(emptyList())
    var syncCalls = 0
    override fun observeSurveys(): Flow<AppResult<List<Survey>>> =
        surveys.map { Result.Success(it) }
    override fun observeSurveyById(id: String): Flow<AppResult<Survey?>> =
        surveys.map { Result.Success(it.firstOrNull { s -> s.id == id }) }
    override fun observeTemplatesDownloaded(): Flow<Boolean> = MutableStateFlow(true)
    override suspend fun downloadTemplates(): AppResult<Unit> = Result.Success(Unit)
    override suspend fun saveSurvey(survey: Survey): AppResult<Unit> = Result.Success(Unit)
    override suspend fun deleteSurvey(id: String): AppResult<Unit> = Result.Success(Unit)
    override suspend fun syncAllPending(): AppResult<Unit> {
        syncCalls++
        surveys.value = surveys.value.map { it.copy(syncStatus = SyncStatus.SYNCED) }
        return Result.Success(Unit)
    }
    override suspend fun clearAllSurveys(): AppResult<Unit> = Result.Success(Unit)
}

private class FakeSession : SessionPort {
    override fun observeSignedIn(): Flow<Boolean> = MutableStateFlow(true)
    override fun observeEmail(): Flow<String> = MutableStateFlow("elena@example.com")
    override suspend fun signIn(email: String, password: String): AppResult<Unit> = Result.Success(Unit)
    override suspend fun signOut(): AppResult<Unit> = Result.Success(Unit)
}

private class FakeNetwork(var currentState: NetworkState) : NetworkPort {
    override val state: Flow<NetworkState> = MutableStateFlow(currentState)
    override suspend fun current(): NetworkState = currentState
    override fun openNetworkSettings() = Unit
}

private class FakeClipboard : ClipboardPort {
    var copied: String? = null
    var accept = true
    override fun copyText(text: String, label: String?): Boolean {
        if (!accept) return false
        copied = text
        return true
    }
    override fun getText(): String? = copied
    override fun hasText(): Boolean = copied != null
    override fun clear() { copied = null }
}

private class FakeSurveyPermission : PermissionPort {
    var state: PermissionState = PermissionState.NotDetermined
    private val flow = MutableStateFlow(state)
    override suspend fun check(permission: AppPermission): PermissionState = state
    override fun observe(permission: AppPermission): Flow<PermissionState> = flow
    override suspend fun recordRequestOutcome(permission: AppPermission, granted: Boolean) {
        state = if (granted) PermissionState.Granted else PermissionState.Denied(canAskAgain = true)
        flow.value = state
    }
}

private class FakeLocation : LocationPort {
    var enabled = true
    var currentResult: AppResult<LocationFix> = Result.Success(
        LocationFix(
            latitude = 37.7749,
            longitude = -122.4194,
            accuracyMeters = 8f,
            capturedAtMillis = 1_700_000_000_000L,
        ),
    )
    var openSettingsCalls = 0
    override suspend fun isEnabled(): Boolean = enabled
    override suspend fun current(request: LocationRequest): AppResult<LocationFix> = currentResult
    override fun updates(request: LocationRequest): Flow<AppResult<LocationFix>> =
        MutableStateFlow(currentResult)
    override suspend fun lastKnown(): AppResult<LocationFix> = currentResult
    override fun openLocationSettings() { openSettingsCalls++ }
}

private class NoopFileStore : com.template.domain.media.port.FileStorePort {
    override suspend fun saveImageStream(input: InputStream, mimeType: String?, maxBytes: Long): AppResult<com.template.domain.media.model.StoredFile> =
        Result.Failure(AppError.System("TEST", "noop", AppError.Subsystem.FILES))
    override suspend fun saveSurveyImageStream(input: InputStream, mimeType: String?, maxBytes: Long): AppResult<com.template.domain.media.model.StoredFile> =
        saveImageStream(input, mimeType, maxBytes)
    override suspend fun createTempFile(): AppResult<String> =
        Result.Failure(AppError.System("TEST", "noop", AppError.Subsystem.FILES))
    override suspend fun promoteTempFile(tempRef: String, mimeType: String): AppResult<com.template.domain.media.model.StoredFile> =
        Result.Failure(AppError.System("TEST", "noop", AppError.Subsystem.FILES))
    override suspend fun openReadStream(ref: String): AppResult<InputStream> =
        Result.Failure(AppError.System("TEST", "noop", AppError.Subsystem.FILES))
    override suspend fun saveStreamToTemp(input: InputStream, maxBytes: Long): AppResult<com.template.domain.media.model.StoredBlob> =
        Result.Failure(AppError.System("TEST", "noop", AppError.Subsystem.FILES))
    override suspend fun promoteTempBlob(tempRef: String, mimeType: String): AppResult<com.template.domain.media.model.StoredBlob> =
        Result.Failure(AppError.System("TEST", "noop", AppError.Subsystem.FILES))
    override suspend fun delete(ref: String): AppResult<Unit> = Result.Success(Unit)
    override suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit> = Result.Success(Unit)
    override suspend fun listMediaRefs(): AppResult<List<String>> = Result.Success(emptyList())
}

@OptIn(ExperimentalCoroutinesApi::class)
class CoreWiringViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun survey(id: String = "sv-104") = Survey(
        id = id,
        locationName = "Canopy Density Transect 4A",
        category = SurveyCategory.FLORA,
        sector = Survey.DEFAULT_SECTOR,
        collectedAt = Instant.parse("2026-12-09T14:22:00Z"),
        syncStatus = SyncStatus.PENDING,
        pendingCount = 12,
        metricSummary = "3.4ha",
        latitude = 45.5152,
        longitude = -122.6784,
        canopyCoverPct = 74.5,
        soilMoisturePct = 28.0,
        collector = "Elena Vance",
        notes = "Stable canopy reading.",
    )

    private fun online(metered: Boolean = false) = NetworkState(
        isConnected = true,
        hasInternet = true,
        isMetered = metered,
        transport = if (metered) NetworkTransport.CELLULAR else NetworkTransport.WIFI,
    )

    private fun surveysVm(
        repo: FakeSurveyRepo,
        net: FakeNetwork,
        notifier: DefaultNotificationCenter,
    ) = SurveysViewModel(
        observeSurveys = ObserveSurveysUseCase(repo),
        observeTemplatesDownloaded = ObserveTemplatesDownloadedUseCase(repo),
        downloadTemplates = DownloadTemplatesUseCase(repo),
        observeSessionEmail = ObserveSessionEmailUseCase(FakeSession()),
        syncAllPending = SyncAllPendingUseCase(repo),
        clearAllSurveys = ClearAllSurveysUseCase(repo),
        signOut = SignOutUseCase(FakeSession()),
        deleteSurveyPhoto = DeleteSurveyPhotoUseCase(NoopFileStore()),
        notifier = notifier,
        observeNetwork = ObserveNetworkUseCase(net),
    )

    @Test
    fun syncOffline_isBlockedWithWarning() = runTest {
        val repo = FakeSurveyRepo().apply { surveys.value = listOf(survey()) }
        val center = DefaultNotificationCenter()
        val vm = surveysVm(repo, FakeNetwork(NetworkState.OFFLINE), center)
        vm.onSyncAllPending()
        assertEquals(0, repo.syncCalls)
        assertEquals(
            UiText.Res(R.string.fs_error_offline_sync),
            center.snackbars.value.single().message,
        )
        assertTrue(center.dialogs.value.isEmpty())
    }

    @Test
    fun syncMetered_requiresConfirmation_thenSyncs() = runTest {
        val repo = FakeSurveyRepo().apply { surveys.value = listOf(survey()) }
        val center = DefaultNotificationCenter()
        val vm = surveysVm(repo, FakeNetwork(online(metered = true)), center)
        vm.onSyncAllPending()
        assertEquals(0, repo.syncCalls)
        val dialog = center.dialogs.value.single()
        assertEquals(UiText.Res(R.string.fs_metered_sync_title), dialog.title)
        val confirm = dialog.actions.first { it.role == DialogActionRole.CONFIRM }
        center.completeDialog(dialog.id, confirm.id)
        assertEquals(1, repo.syncCalls)
    }

    @Test
    fun syncMetered_declined_doesNotSync() = runTest {
        val repo = FakeSurveyRepo().apply { surveys.value = listOf(survey()) }
        val center = DefaultNotificationCenter()
        val vm = surveysVm(repo, FakeNetwork(online(metered = true)), center)
        vm.onSyncAllPending()
        center.dismissCurrentDialog()
        assertEquals(0, repo.syncCalls)
    }

    @Test
    fun copyDetails_writesSummary_andFailureShowsError() = runTest {
        val repo = FakeSurveyRepo().apply { surveys.value = listOf(survey()) }
        val clipboard = FakeClipboard()
        val center = DefaultNotificationCenter()
        val vm = SubmissionDetailViewModel(
            surveyId = "sv-104",
            observeSurveyById = ObserveSurveyByIdUseCase(repo),
            deleteSurvey = DeleteSurveyUseCase(repo),
            observeSurveys = ObserveSurveysUseCase(repo),
            observeSessionEmail = ObserveSessionEmailUseCase(FakeSession()),
            syncAllPending = SyncAllPendingUseCase(repo),
            clearAllSurveys = ClearAllSurveysUseCase(repo),
            signOut = SignOutUseCase(FakeSession()),
            deleteSurveyPhoto = DeleteSurveyPhotoUseCase(NoopFileStore()),
            notifier = center,
            clipboard = clipboard,
            observeNetwork = ObserveNetworkUseCase(FakeNetwork(online())),
        )
        vm.onCopyDetailsClicked()
        val copied = clipboard.copied!!
        assertTrue(copied.contains("Canopy Density Transect 4A"))
        assertTrue(copied.contains("45.5152 N, 122.6784 W"))
        assertTrue(copied.contains("2026-12-09 14:22 UTC"))
        assertTrue(copied.contains("Canopy cover: 74.5%"))
        assertEquals(
            UiText.Res(R.string.fs_copy_success),
            center.snackbars.value.last().message,
        )

        clipboard.accept = false
        vm.onCopyDetailsClicked()
        assertEquals(
            UiText.Res(R.string.fs_copy_failed),
            center.snackbars.value.last().message,
        )
    }

    private fun newSurveyVm(
        permission: FakeSurveyPermission,
        location: FakeLocation,
        center: DefaultNotificationCenter,
    ) = NewSurveyViewModel(
        surveyId = "",
        observeSurveyById = ObserveSurveyByIdUseCase(FakeSurveyRepo()),
        saveSurvey = SaveSurveyUseCase(FakeSurveyRepo()),
        importSurveyPhoto = ImportSurveyPhotoUseCase(NoopFileStore()),
        deleteSurveyPhoto = DeleteSurveyPhotoUseCase(NoopFileStore()),
        notifier = center,
        checkPermission = CheckPermissionUseCase(permission),
        recordPermissionOutcome = RecordPermissionOutcomeUseCase(permission),
        getCurrentLocation = GetCurrentLocationUseCase(location),
        observeLocationUpdates = ObserveLocationUpdatesUseCase(location),
    )

    @Test
    fun locationFix_fillsGpsField_andTypedFailuresKeepManualText() = runTest {
        val permission = FakeSurveyPermission().apply { state = PermissionState.Granted }
        val location = FakeLocation()
        val center = DefaultNotificationCenter()
        val vm = newSurveyVm(permission, location, center)

        vm.onGpsChange("manual text")
        vm.fetchCurrentLocation()
        assertEquals("37.7749 N, 122.4194 W", vm.state.value.gpsText)
        assertEquals(8f, vm.state.value.location.fix!!.accuracyMeters)
        assertNull(vm.state.value.location.error)

        vm.onGpsChange("manual text")
        location.currentResult = Result.Failure(
            AppError.Business(
                code = "ERR_LOCATION_PROVIDER_OFF",
                message = "off",
                userFacingKey = "location_error_provider_off",
            ),
        )
        vm.fetchCurrentLocation()
        assertEquals("manual text", vm.state.value.gpsText)
        assertEquals(SurveyLocationError.PROVIDER_OFF, vm.state.value.location.error)
        assertTrue(center.snackbars.value.isNotEmpty())

        vm.openLocationSettings()
        assertEquals(1, location.openSettingsCalls)
    }

    @Test
    fun locationPermissionDenied_setsRetryState_andRecordsOutcome() = runTest {
        val permission = FakeSurveyPermission()
        val vm = newSurveyVm(permission, FakeLocation(), DefaultNotificationCenter())
        vm.onLocationPermissionResult(granted = false)
        assertFalse(vm.state.value.location.permissionResolved.not())
        assertEquals(SurveyLocationError.PERMISSION_DENIED, vm.state.value.location.error)
        assertEquals(PermissionState.Denied(canAskAgain = true), vm.state.value.location.permission)
    }
}
