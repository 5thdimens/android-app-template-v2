package com.template.feature.media

import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.CameraState
import com.template.domain.camera.port.CameraPort
import com.template.domain.camera.port.CameraPreferencesPort
import com.template.domain.camera.usecase.CapturePhotoUseCase
import com.template.domain.camera.usecase.UpdateCameraConfigUseCase
import com.template.domain.media.model.MediaItem
import com.template.domain.media.model.MediaSource
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import com.template.domain.media.port.MediaRepositoryPort
import com.template.core.foundation.error.AppError
import com.template.domain.media.usecase.DeleteMediaUseCase
import com.template.domain.media.usecase.ImportPickedImageUseCase
import com.template.domain.media.usecase.ObserveMediaLibraryUseCase
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.port.PermissionPort
import com.template.domain.permission.usecase.EnsureCameraPermissionUseCase
import com.template.feature.media.camera.CameraViewModel
import com.template.feature.media.detail.MediaDetailViewModel
import com.template.feature.media.home.MediaHomeViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.time.Instant

private class FakePermissionPort : PermissionPort {
    val state = MutableStateFlow<PermissionState>(PermissionState.NotDetermined)
    var checkThrowable: Throwable? = null
    override suspend fun check(permission: AppPermission): PermissionState {
        checkThrowable?.let { throw it }
        return state.value
    }
    override fun observe(permission: AppPermission): Flow<PermissionState> = state
    override suspend fun recordRequestOutcome(permission: AppPermission, granted: Boolean) {
        state.value = if (granted) PermissionState.Granted else PermissionState.Denied(canAskAgain = true)
    }
}

private class FakeRepo : MediaRepositoryPort {
    val library = MutableStateFlow<AppResult<List<MediaItem>>>(Result.Success(emptyList()))
    private val items = mutableListOf<MediaItem>()
    var deleteCalls = 0
    var deleteFailure: AppResult<Unit>? = null

    override fun observeLibrary() = library

    override suspend fun getById(id: String): AppResult<MediaItem> =
        items.firstOrNull { it.id == id }?.let { Result.Success(it) }
            ?: Result.Failure(notFound())

    override suspend fun registerCaptured(stored: StoredFile): AppResult<MediaItem> {
        val item = MediaItem("id-1", stored.ref, stored.mimeType, sizeBytes = stored.sizeBytes, createdAt = Instant.EPOCH, source = MediaSource.CAMERA)
        items += item
        library.value = Result.Success(items.toList())
        return Result.Success(item)
    }

    override suspend fun importPicked(openStream: suspend () -> InputStream?, mimeType: String?): AppResult<MediaItem> {
        openStream()?.close()
        val item = MediaItem("picked-1", "private://media/picked.jpg", mimeType ?: "image/jpeg", sizeBytes = 3, createdAt = Instant.EPOCH, source = MediaSource.PICKED)
        items += item
        library.value = Result.Success(items.toList())
        return Result.Success(item)
    }

    override suspend fun delete(id: String): AppResult<Unit> {
        deleteCalls++
        deleteFailure?.let { return it }
        items.removeAll { it.id == id }
        library.value = Result.Success(items.toList())
        return Result.Success(Unit)
    }

    override suspend fun pruneLibrary(maxBytes: Long, maxCount: Int, sacredId: String?) = Result.Success(Unit)

    private fun notFound() = com.template.core.foundation.error.AppError.Business(
        code = "ERR_MEDIA_NOT_FOUND", message = "missing", userFacingKey = "media_error_not_found",
    )
}

private class FakeCameraPort : CameraPort {
    val cameraState = MutableStateFlow<CameraState>(CameraState.Unbound)
    override val state: Flow<CameraState> = cameraState
    var captureResult: AppResult<StoredFile> = Result.Success(StoredFile("private://media/1.jpg", "image/jpeg", 10))
    var capturedConfig: CameraConfig? = null

    override suspend fun updateConfig(config: CameraConfig): AppResult<Unit> {
        cameraState.value = CameraState.Bound(config)
        return Result.Success(Unit)
    }

    override suspend fun capture(config: CameraConfig): AppResult<StoredFile> {
        capturedConfig = config
        return captureResult
    }
}

private class FakePrefs : CameraPreferencesPort {
    val configFlow = MutableStateFlow(CameraConfig())
    override val config: Flow<CameraConfig> = configFlow
    val attempted = mutableListOf<CameraConfig>()
    var updateFailure: AppResult<Unit>? = null

    /** When true, persisting succeeds but the flow emission is held (simulates DataStore lag). */
    var holdEmission = false
    override suspend fun updateConfig(config: CameraConfig): AppResult<Unit> {
        attempted += config
        updateFailure?.let { return it }
        if (!holdEmission) configFlow.value = config
        return Result.Success(Unit)
    }
}

private class FakeFileStore : FileStorePort {
    override suspend fun saveImageStream(input: InputStream, mimeType: String?, maxBytes: Long) =
        Result.Success(StoredFile("private://media/x.jpg", mimeType ?: "image/jpeg", 1))
    override suspend fun createTempFile() = Result.Success("private://tmp/x")
    override suspend fun promoteTempFile(tempRef: String, mimeType: String) =
        Result.Success(StoredFile("private://media/x.jpg", mimeType, 1))
    override suspend fun delete(ref: String) = Result.Success(Unit)
    override suspend fun cleanupTempFiles(olderThan: Instant) = Result.Success(Unit)
    override suspend fun listMediaRefs(): AppResult<List<String>> = Result.Success(emptyList())
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class MediaViewModelsTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun home_import_success_updates_library_and_clears_importing() = runTest {
        val repo = FakeRepo()
        val vm = MediaHomeViewModel(ObserveMediaLibraryUseCase(repo), ImportPickedImageUseCase(repo))
        advanceUntilIdle()

        vm.importPicked({ ByteArrayInputStream(byteArrayOf(1, 2, 3)) }, "image/png")
        advanceUntilIdle()

        val state = vm.state.first()
        assertTrue(!state.isImporting)
        assertEquals(1, state.items.size)
        assertEquals(null, state.errorKey)
    }

    @Test
    fun home_import_non_image_sets_error_key() = runTest {
        val repo = FakeRepo()
        val vm = MediaHomeViewModel(ObserveMediaLibraryUseCase(repo), ImportPickedImageUseCase(repo))
        advanceUntilIdle()

        vm.importPicked({ ByteArrayInputStream(byteArrayOf(1)) }, "video/mp4")
        advanceUntilIdle()

        assertEquals("media_error_unsupported_type", vm.state.first().errorKey)
    }

    @Test
    fun camera_permission_result_updates_state() = runTest {
        val permission = FakePermissionPort()
        val vm = cameraViewModel(permission, FakeCameraPort(), FakeRepo())
        advanceUntilIdle()

        vm.onPermissionDialogResult(granted = true)
        advanceUntilIdle()

        assertEquals(PermissionState.Granted, vm.state.first().permission)
    }

    @Test
    fun camera_capture_success_sets_captured_id() = runTest {
        val permission = FakePermissionPort().apply {
            state.value = PermissionState.Granted
        }
        val vm = cameraViewModel(permission, FakeCameraPort(), FakeRepo())
        advanceUntilIdle()

        vm.onCaptureClicked()
        advanceUntilIdle()

        assertEquals("id-1", vm.state.first().capturedMediaId)
    }

    @Test
    fun detail_delete_success_sets_deleted_and_ignores_repeated_confirm() = runTest {
        val repo = FakeRepo()
        val item = MediaItem(
            "id-9", "private://media/9.jpg", "image/jpeg",
            sizeBytes = 10, createdAt = Instant.EPOCH, source = MediaSource.CAMERA,
        )
        repo.library.value = Result.Success(listOf(item))
        val vm = MediaDetailViewModel("id-9", ObserveMediaLibraryUseCase(repo), DeleteMediaUseCase(repo))
        advanceUntilIdle()
        assertEquals("id-9", vm.state.first().item?.id)

        vm.onDeleteConfirmed()
        vm.onDeleteConfirmed()
        advanceUntilIdle()

        assertEquals(1, repo.deleteCalls)
        assertTrue(vm.state.first().deleted)
        assertTrue(!vm.state.first().isDeleting)

        // The UI clears the latch after acting on it (popping back).
        vm.onDeletedNavigated()
        assertTrue(!vm.state.first().deleted)
    }

    @Test
    fun detail_delete_failure_surfaces_error_and_allows_retry() = runTest {
        val repo = FakeRepo().apply {
            deleteFailure = Result.Failure(
                AppError.System(
                    code = "ERR_MEDIA_DB_FAILED",
                    message = "db down",
                    subsystem = AppError.Subsystem.MEDIA,
                ),
            )
        }
        val item = MediaItem(
            "id-9", "private://media/9.jpg", "image/jpeg",
            sizeBytes = 10, createdAt = Instant.EPOCH, source = MediaSource.CAMERA,
        )
        repo.library.value = Result.Success(listOf(item))
        val vm = MediaDetailViewModel("id-9", ObserveMediaLibraryUseCase(repo), DeleteMediaUseCase(repo))
        advanceUntilIdle()

        vm.onDeleteConfirmed()
        advanceUntilIdle()

        assertTrue(!vm.state.first().deleted)
        assertTrue(!vm.state.first().isDeleting)
        assertEquals("media_error_generic", vm.state.first().errorKey)

        // In-flight guard must reset after failure so a retry can run.
        repo.deleteFailure = null
        vm.onDeleteConfirmed()
        advanceUntilIdle()
        assertTrue(vm.state.first().deleted)
        assertEquals(2, repo.deleteCalls)
    }

    @Test
    fun camera_flip_and_flash_compose_from_last_requested_config() = runTest {
        val permission = FakePermissionPort().apply {
            state.value = PermissionState.Granted
        }
        val camera = FakeCameraPort()
        val repo = FakeRepo()
        val prefs = FakePrefs()
        val vm = CameraViewModel(
            ensurePermission = EnsureCameraPermissionUseCase(permission),
            capturePhoto = CapturePhotoUseCase(camera, repo, prefs, FakeFileStore()),
            updateCameraConfig = UpdateCameraConfigUseCase(camera, prefs),
            cameraPreferences = prefs,
            cameraPort = camera,
            cameraControllerProvider = { error("must not be resolved in JVM tests") },
        )
        advanceUntilIdle()

        vm.onFlipLensClicked()
        vm.onFlipLensClicked()
        vm.onCycleFlashClicked()
        advanceUntilIdle()
        // Two flips cancel out; flash advanced exactly once.
        assertEquals(CameraConfig().cycledFlash(), vm.state.first().config)

        vm.onCycleFlashClicked()
        vm.onCycleFlashClicked()
        advanceUntilIdle()
        assertEquals(CameraConfig(), vm.state.first().config)
    }

    @Test
    fun camera_config_persist_failure_surfaces_error_and_keeps_persisted_config() = runTest {
        val permission = FakePermissionPort().apply {
            state.value = PermissionState.Granted
        }
        val camera = FakeCameraPort()
        val repo = FakeRepo()
        val prefs = FakePrefs().apply {
            updateFailure = Result.Failure(
                AppError.System(
                    code = "ERR_PREFS_CAMERA_UPDATE_FAILED",
                    message = "disk full",
                    subsystem = AppError.Subsystem.PERSISTENCE,
                ),
            )
        }
        val vm = CameraViewModel(
            ensurePermission = EnsureCameraPermissionUseCase(permission),
            capturePhoto = CapturePhotoUseCase(camera, repo, prefs, FakeFileStore()),
            updateCameraConfig = UpdateCameraConfigUseCase(camera, prefs),
            cameraPreferences = prefs,
            cameraPort = camera,
            cameraControllerProvider = { error("must not be resolved in JVM tests") },
        )
        advanceUntilIdle()

        vm.onFlipLensClicked()
        advanceUntilIdle()

        assertEquals("media_error_generic", vm.state.first().errorKey)
        assertEquals(CameraConfig(), vm.state.first().config)
        assertEquals(listOf(CameraConfig().flippedLens()), prefs.attempted)

        // Next tap must compose from the persisted (unchanged) config,
        // not from the failed request: flipping again targets FRONT again.
        prefs.updateFailure = null
        vm.onFlipLensClicked()
        advanceUntilIdle()
        assertEquals(CameraConfig().flippedLens(), vm.state.first().config)
        assertEquals(2, prefs.attempted.size)
    }

    @Test
    fun camera_capture_uses_last_requested_config_before_prefs_emission() = runTest {
        val permission = FakePermissionPort().apply {
            state.value = PermissionState.Granted
        }
        val camera = FakeCameraPort()
        val repo = FakeRepo()
        // Persist succeeds but the DataStore emission lags behind (held):
        // capture must still use the flipped config the user just requested,
        // not the stale persisted one.
        val prefs = FakePrefs().apply { holdEmission = true }
        val vm = CameraViewModel(
            ensurePermission = EnsureCameraPermissionUseCase(permission),
            capturePhoto = CapturePhotoUseCase(camera, repo, prefs, FakeFileStore()),
            updateCameraConfig = UpdateCameraConfigUseCase(camera, prefs),
            cameraPreferences = prefs,
            cameraPort = camera,
            cameraControllerProvider = { error("must not be resolved in JVM tests") },
        )
        advanceUntilIdle()

        vm.onFlipLensClicked()
        advanceUntilIdle()
        assertEquals(listOf(CameraConfig().flippedLens()), prefs.attempted)

        vm.onCaptureClicked()
        advanceUntilIdle()

        assertEquals(CameraConfig().flippedLens(), camera.capturedConfig)
        assertEquals("id-1", vm.state.first().capturedMediaId)
    }

    @Test
    fun camera_permission_check_failure_surfaces_error_key() = runTest {
        val permission = FakePermissionPort().apply {
            checkThrowable = IOException("prefs locked")
        }
        val vm = cameraViewModel(permission, FakeCameraPort(), FakeRepo())
        advanceUntilIdle()

        assertEquals(PermissionState.NotDetermined, vm.state.first().permission)
        assertEquals("media_error_generic", vm.state.first().errorKey)
        // Unresolved + failed: the screen must show retryable loading, not
        // the purpose screen.
        assertTrue(!vm.state.first().permissionResolved)
        assertTrue(vm.state.first().permissionFailed)
        assertTrue(vm.state.first().errorSeq > 0)
    }

    @Test
    fun camera_permission_resolves_after_successful_check() = runTest {
        val permission = FakePermissionPort().apply {
            state.value = PermissionState.Granted
        }
        val vm = cameraViewModel(permission, FakeCameraPort(), FakeRepo())
        advanceUntilIdle()

        assertTrue(vm.state.first().permissionResolved)
        assertTrue(!vm.state.first().permissionFailed)
    }

    @Test
    fun camera_retry_permission_recovers_after_failure() = runTest {
        val permission = FakePermissionPort().apply {
            checkThrowable = IOException("prefs locked")
        }
        val vm = cameraViewModel(permission, FakeCameraPort(), FakeRepo())
        advanceUntilIdle()
        assertTrue(vm.state.first().permissionFailed)
        assertTrue(!vm.state.first().permissionResolved)

        permission.checkThrowable = null
        permission.state.value = PermissionState.Granted
        vm.retryPermission()
        advanceUntilIdle()

        assertEquals(PermissionState.Granted, vm.state.first().permission)
        assertTrue(vm.state.first().permissionResolved)
        assertTrue(!vm.state.first().permissionFailed)
    }

    @Test
    fun home_load_failure_keeps_already_loaded_items() = runTest {
        val repo = FakeRepo()
        val item = MediaItem(
            "id-1", "private://media/1.jpg", "image/jpeg",
            sizeBytes = 10, createdAt = Instant.EPOCH, source = MediaSource.CAMERA,
        )
        repo.library.value = Result.Success(listOf(item))
        val vm = MediaHomeViewModel(ObserveMediaLibraryUseCase(repo), ImportPickedImageUseCase(repo))
        advanceUntilIdle()
        assertEquals(1, vm.state.first().items.size)

        repo.library.value = Result.Failure(
            AppError.System(
                code = "ERR_MEDIA_OBSERVE_FAILED",
                message = "db down",
                subsystem = AppError.Subsystem.MEDIA,
            ),
        )
        advanceUntilIdle()

        // Items retained (screen keeps showing the stale grid); failure flagged.
        assertEquals(1, vm.state.first().items.size)
        assertTrue(vm.state.first().loadFailed)
    }

    @Test
    fun detail_retry_recovers_after_observation_failure() = runTest {
        val repo = FakeRepo()
        repo.library.value = Result.Failure(
            AppError.System(
                code = "ERR_MEDIA_OBSERVE_FAILED",
                message = "db down",
                subsystem = AppError.Subsystem.MEDIA,
            ),
        )
        val vm = MediaDetailViewModel("id-9", ObserveMediaLibraryUseCase(repo), DeleteMediaUseCase(repo))
        advanceUntilIdle()

        assertTrue(vm.state.first().loadFailed)
        assertEquals(null, vm.state.first().item)

        val item = MediaItem(
            "id-9", "private://media/9.jpg", "image/jpeg",
            sizeBytes = 10, createdAt = Instant.EPOCH, source = MediaSource.CAMERA,
        )
        repo.library.value = Result.Success(listOf(item))
        vm.retry()
        advanceUntilIdle()

        assertTrue(!vm.state.first().loadFailed)
        assertEquals("id-9", vm.state.first().item?.id)
        assertEquals(null, vm.state.first().errorKey)
    }

    private fun cameraViewModel(
        permission: FakePermissionPort,
        camera: FakeCameraPort,
        repo: FakeRepo,
    ): CameraViewModel {
        val prefs = FakePrefs()
        return CameraViewModel(
            ensurePermission = EnsureCameraPermissionUseCase(permission),
            capturePhoto = CapturePhotoUseCase(camera, repo, prefs, FakeFileStore()),
            updateCameraConfig = UpdateCameraConfigUseCase(camera, prefs),
            cameraPreferences = prefs,
            cameraPort = camera,
            cameraControllerProvider = {
                error("Preview controller must not be resolved in JVM tests")
            },
        )
    }
}
