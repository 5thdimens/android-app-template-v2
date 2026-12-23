package com.template.feature.media

import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.notifications.DefaultNotificationCenter
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.UiText
import com.template.feature.media.common.messageKeyToRes
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.CameraState
import com.template.domain.camera.port.CameraPort
import com.template.domain.camera.port.CameraPreferencesPort
import com.template.domain.camera.usecase.CapturePhotoUseCase
import com.template.domain.camera.usecase.UpdateCameraConfigUseCase
import com.template.domain.media.model.MediaItem
import com.template.domain.media.model.MediaSource
import com.template.domain.media.model.StoredFile
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.port.FileStorePort
import com.template.domain.media.port.MediaRepositoryPort
import com.template.core.foundation.error.AppError
import com.template.domain.media.usecase.DeleteMediaUseCase
import com.template.domain.media.usecase.ImportPickedImageUseCase
import com.template.domain.media.usecase.ObserveMediaByIdUseCase
import com.template.domain.media.usecase.ObserveMediaLibraryUseCase
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.port.PermissionPort
import com.template.domain.permission.usecase.EnsureCameraPermissionUseCase
import com.template.feature.media.camera.CameraViewModel
import com.template.feature.media.detail.MediaDetailViewModel
import com.template.feature.media.home.MediaHomeViewModel
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.time.Instant

/** Taps the primary action of the center's head dialog (delete confirms). */
private fun confirmHeadDialog(center: NotificationCenter) {
    val pending = center.dialogs.value.single()
    center.completeDialog(pending.id, actionId = pending.confirmAction!!.id)
}

private class FakePermissionPort : PermissionPort {
    val state = MutableStateFlow<PermissionState>(PermissionState.NotDetermined)
    var checkThrowable: Throwable? = null
    var activeCollectors = 0
    var maxActiveCollectors = 0
    var collectorStarts = 0
    var firstCollectorCleanupBarrier: CompletableDeferred<Unit>? = null

    /** When set, [observe] returns a flow that keeps throwing it (persistent source failure). */
    var observeThrowable: Throwable? = null

    override suspend fun check(permission: AppPermission): PermissionState {
        checkThrowable?.let { throw it }
        return state.value
    }

    override fun observe(permission: AppPermission): Flow<PermissionState> {
        observeThrowable?.let { t -> return flow { throw t } }
        var collectorId = 0
        return state
            .onStart {
                collectorId = ++collectorStarts
                activeCollectors++
                if (activeCollectors > maxActiveCollectors) maxActiveCollectors = activeCollectors
            }
            .onCompletion {
                try {
                    if (collectorId == 1) {
                        firstCollectorCleanupBarrier?.let { barrier ->
                            withContext(NonCancellable) { barrier.await() }
                        }
                    }
                } finally {
                    activeCollectors--
                }
            }
    }

    override suspend fun recordRequestOutcome(permission: AppPermission, granted: Boolean) {
        state.value = if (granted) PermissionState.Granted else PermissionState.Denied(canAskAgain = true)
    }
}

private class FakeRepo : MediaRepositoryPort {
    val library = MutableStateFlow<AppResult<List<MediaItem>>>(Result.Success(emptyList()))
    private val items = mutableListOf<MediaItem>()
    var deleteCalls = 0
    var deleteFailure: AppResult<Unit>? = null
    var importBarrier: CompletableDeferred<Unit>? = null
    var deleteBarrier: CompletableDeferred<Unit>? = null

    var activeCollectors = 0
    var maxActiveCollectors = 0
    var collectorStarts = 0
    var firstCollectorCleanupBarrier: CompletableDeferred<Unit>? = null

    /** When true, [observeLibrary] completes right after a Failure emission
     *  (like the real repository flow), so collectors actually terminate. */
    var completeAfterFailure = false

    override fun observeLibrary(): Flow<AppResult<List<MediaItem>>> {
        val base: Flow<AppResult<List<MediaItem>>> = if (completeAfterFailure) {
            flow {
                val initial = library.value
                emit(initial)
                if (initial is Result.Success) emitAll(library)
            }
        } else {
            library
        }
        var collectorId = 0
        return base
            .onStart {
                collectorId = ++collectorStarts
                activeCollectors++
                if (activeCollectors > maxActiveCollectors) maxActiveCollectors = activeCollectors
            }
            .onCompletion {
                try {
                    if (collectorId == 1) {
                        firstCollectorCleanupBarrier?.let { barrier ->
                            withContext(NonCancellable) { barrier.await() }
                        }
                    }
                } finally {
                    activeCollectors--
                }
            }
    }

    override fun observeById(id: String): Flow<AppResult<MediaItem?>> =
        observeLibrary().map { result ->
            when (result) {
                is Result.Success -> Result.Success(result.value.firstOrNull { it.id == id })
                is Result.Failure -> result
            }
        }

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
        importBarrier?.await()
        openStream()?.close()
        val item = MediaItem("picked-1", "private://media/picked.jpg", mimeType ?: "image/jpeg", sizeBytes = 3, createdAt = Instant.EPOCH, source = MediaSource.PICKED)
        items += item
        library.value = Result.Success(items.toList())
        return Result.Success(item)
    }

    override suspend fun delete(id: String): AppResult<Unit> {
        deleteCalls++
        deleteBarrier?.await()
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
    var activeStateCollectors = 0

    /** When set, the next [state] access returns a flow that throws it (once). */
    var stateThrowable: Throwable? = null

    override val state: Flow<CameraState>
        get() {
            stateThrowable?.let { t ->
                stateThrowable = null
                return flow { throw t }
            }
            return cameraState
                .onStart { activeStateCollectors++ }
                .onCompletion { activeStateCollectors-- }
        }
    var captureResult: AppResult<StoredFile> = Result.Success(StoredFile("private://media/1.jpg", "image/jpeg", 10))
    var capturedConfig: CameraConfig? = null

    /** When set, [capture] suspends on it (in-flight capture simulation). */
    var captureBarrier: CompletableDeferred<Unit>? = null

    /** When set, [updateConfig] returns this failure without binding. */
    var updateFailure: AppResult<Unit>? = null

    override suspend fun updateConfig(config: CameraConfig): AppResult<Unit> {
        updateFailure?.let { return it }
        cameraState.value = CameraState.Bound(config)
        return Result.Success(Unit)
    }

    override suspend fun capture(config: CameraConfig): AppResult<StoredFile> {
        capturedConfig = config
        captureBarrier?.await()
        return captureResult
    }
}

private class FakePrefs : CameraPreferencesPort {
    val configFlow = MutableStateFlow(CameraConfig())
    var activeConfigCollectors = 0

    /** When true, [config] never emits (prefs not yet loaded). */
    var holdConfigFlow = false

    /** When set, the next [config] access returns a flow that throws it (once). */
    var configThrowable: Throwable? = null

    override val config: Flow<CameraConfig>
        get() {
            configThrowable?.let { t ->
                configThrowable = null
                return flow { throw t }
            }
            val source: Flow<CameraConfig> = if (holdConfigFlow) {
                flow { awaitCancellation() }
            } else {
                configFlow
            }
            return source
                .onStart { activeConfigCollectors++ }
                .onCompletion { activeConfigCollectors-- }
        }
    val attempted = mutableListOf<CameraConfig>()
    var updateFailure: AppResult<Unit>? = null

    /** When true, persisting succeeds but the flow emission is held (simulates DataStore lag). */
    var holdEmission = false

    /** When set, the FIRST update suspends on it (worker-in-flight simulation). */
    var firstUpdateBarrier: CompletableDeferred<Unit>? = null

    /** Result the first (barrier-released) update returns instead of Success. */
    var firstUpdateFailure: AppResult<Unit>? = null
    private var updateCalls = 0

    override suspend fun updateConfig(config: CameraConfig): AppResult<Unit> {
        attempted += config
        updateCalls++
        if (updateCalls == 1) {
            firstUpdateBarrier?.await()
            firstUpdateFailure?.let { return it }
        }
        updateFailure?.let { return it }
        if (!holdEmission) configFlow.value = config
        return Result.Success(Unit)
    }
}

private class FakeFileStore : FileStorePort {
    override suspend fun saveImageStream(input: InputStream, mimeType: String?, maxBytes: Long) =
        Result.Success(StoredFile("private://media/x.jpg", mimeType ?: "image/jpeg", 1))
    override suspend fun saveSurveyImageStream(input: InputStream, mimeType: String?, maxBytes: Long) =
        saveImageStream(input, mimeType, maxBytes)
    override suspend fun createTempFile() = Result.Success("private://tmp/x")
    override suspend fun promoteTempFile(tempRef: String, mimeType: String) =
        Result.Success(StoredFile("private://media/x.jpg", mimeType, 1))
    override suspend fun delete(ref: String) = Result.Success(Unit)
    override suspend fun cleanupTempFiles(olderThan: Instant) = Result.Success(Unit)
    // Remote blob APIs are unused by this fake's suites; fail loudly if hit.
    override suspend fun openReadStream(ref: String): AppResult<InputStream> =
        throw UnsupportedOperationException("openReadStream not in this fake")

    override suspend fun saveStreamToTemp(input: InputStream, maxBytes: Long): AppResult<StoredBlob> =
        throw UnsupportedOperationException("saveStreamToTemp not in this fake")

    override suspend fun promoteTempBlob(tempRef: String, mimeType: String): AppResult<StoredBlob> =
        throw UnsupportedOperationException("promoteTempBlob not in this fake")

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
        val center = DefaultNotificationCenter()
        val vm = MediaHomeViewModel(ObserveMediaLibraryUseCase(repo), ImportPickedImageUseCase(repo), center)
        advanceUntilIdle()

        vm.importPicked({ ByteArrayInputStream(byteArrayOf(1, 2, 3)) }, "image/png")
        advanceUntilIdle()

        val state = vm.state.first()
        assertTrue(!state.isImporting)
        assertEquals(1, state.items.size)
        assertTrue(center.snackbars.value.isEmpty())
    }

    @Test
    fun home_import_non_image_enqueues_error_snackbar() = runTest {
        val repo = FakeRepo()
        val center = DefaultNotificationCenter()
        val vm = MediaHomeViewModel(ObserveMediaLibraryUseCase(repo), ImportPickedImageUseCase(repo), center)
        advanceUntilIdle()

        vm.importPicked({ ByteArrayInputStream(byteArrayOf(1)) }, "video/mp4")
        advanceUntilIdle()

        val snackbar = center.snackbars.value.single()
        assertEquals(
            UiText.Res(messageKeyToRes("media_error_unsupported_type")),
            snackbar.message,
        )
        assertEquals(NotificationSeverity.ERROR, snackbar.severity)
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
        val center = DefaultNotificationCenter()
        val vm = MediaDetailViewModel("id-9", ObserveMediaByIdUseCase(repo), DeleteMediaUseCase(repo), center)
        advanceUntilIdle()
        assertEquals("id-9", vm.state.first().item?.id)

        vm.onDeleteClicked()
        vm.onDeleteClicked()
        advanceUntilIdle()

        // The confirm dialog is queued; nothing deleted until it is tapped,
        // and the double-tap did not stack a second dialog.
        assertEquals(0, repo.deleteCalls)
        assertEquals(1, center.dialogs.value.size)
        confirmHeadDialog(center)
        advanceUntilIdle()

        assertEquals(1, repo.deleteCalls)
        assertTrue(vm.state.first().deleted)
        assertTrue(!vm.state.first().isDeleting)
        // Success toast enqueued (renders on the library after the pop).
        assertEquals(
            UiText.Res(R.string.media_deleted_toast),
            center.toasts.value.single().message,
        )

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
        val center = DefaultNotificationCenter()
        val vm = MediaDetailViewModel("id-9", ObserveMediaByIdUseCase(repo), DeleteMediaUseCase(repo), center)
        advanceUntilIdle()

        vm.onDeleteClicked()
        advanceUntilIdle()
        confirmHeadDialog(center)
        advanceUntilIdle()

        assertTrue(!vm.state.first().deleted)
        assertTrue(!vm.state.first().isDeleting)
        assertEquals(
            UiText.Res(messageKeyToRes("media_error_generic")),
            center.snackbars.value.single().message,
        )

        // In-flight guard must reset after failure so a retry can run.
        repo.deleteFailure = null
        vm.onDeleteClicked()
        advanceUntilIdle()
        confirmHeadDialog(center)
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
            notifier = DefaultNotificationCenter(),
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
        val center = DefaultNotificationCenter()
        val vm = CameraViewModel(
            ensurePermission = EnsureCameraPermissionUseCase(permission),
            capturePhoto = CapturePhotoUseCase(camera, repo, prefs, FakeFileStore()),
            updateCameraConfig = UpdateCameraConfigUseCase(camera, prefs),
            cameraPreferences = prefs,
            cameraPort = camera,
            cameraControllerProvider = { error("must not be resolved in JVM tests") },
            notifier = center,
        )
        advanceUntilIdle()

        vm.onFlipLensClicked()
        advanceUntilIdle()

        assertEquals(
            UiText.Res(messageKeyToRes("media_error_generic")),
            center.snackbars.value.single().message,
        )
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
    fun camera_unavailable_lens_flip_surfaces_specific_message() = runTest {
        val permission = FakePermissionPort().apply {
            state.value = PermissionState.Granted
        }
        val camera = FakeCameraPort().apply {
            updateFailure = Result.Failure(
                AppError.System(
                    code = "ERR_CAMERA_UNAVAILABLE",
                    message = "No front camera",
                    subsystem = AppError.Subsystem.CAMERA,
                ),
            )
        }
        val prefs = FakePrefs()
        val center = DefaultNotificationCenter()
        val vm = CameraViewModel(
            ensurePermission = EnsureCameraPermissionUseCase(permission),
            capturePhoto = CapturePhotoUseCase(camera, FakeRepo(), prefs, FakeFileStore()),
            updateCameraConfig = UpdateCameraConfigUseCase(camera, prefs),
            cameraPreferences = prefs,
            cameraPort = camera,
            cameraControllerProvider = { error("must not be resolved in JVM tests") },
            notifier = center,
        )
        advanceUntilIdle()

        vm.onFlipLensClicked()
        advanceUntilIdle()

        assertEquals(
            UiText.Res(messageKeyToRes("media_error_camera_unavailable")),
            center.snackbars.value.single().message,
        )
        assertEquals(CameraConfig(), vm.state.first().config)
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
            notifier = DefaultNotificationCenter(),
        )
        advanceUntilIdle()

        vm.onFlipLensClicked()
        advanceUntilIdle()
        assertEquals(listOf(CameraConfig().flippedLens()), prefs.attempted)
        // Successful apply reflects in UI state immediately, without waiting
        // for the (held) prefs echo.
        assertEquals(CameraConfig().flippedLens(), vm.state.first().config)

        vm.onCaptureClicked()
        advanceUntilIdle()

        assertEquals(CameraConfig().flippedLens(), camera.capturedConfig)
        assertEquals("id-1", vm.state.first().capturedMediaId)
    }

    @Test
    fun camera_permission_check_failure_surfaces_error_snackbar() = runTest {
        val permission = FakePermissionPort().apply {
            checkThrowable = IOException("prefs locked")
        }
        val center = DefaultNotificationCenter()
        val vm = cameraViewModel(permission, FakeCameraPort(), FakeRepo(), center)
        advanceUntilIdle()

        assertEquals(PermissionState.NotDetermined, vm.state.first().permission)
        assertEquals(
            UiText.Res(messageKeyToRes("media_error_generic")),
            center.snackbars.value.single().message,
        )
        // Unresolved + failed: the screen must show retryable loading, not
        // the purpose screen.
        assertTrue(!vm.state.first().permissionResolved)
        assertTrue(vm.state.first().permissionFailed)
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
    fun camera_permission_check_failure_after_resolution_restores_retry_state() = runTest {
        val permission = FakePermissionPort().apply {
            state.value = PermissionState.Granted
        }
        val vm = cameraViewModel(permission, FakeCameraPort(), FakeRepo())
        advanceUntilIdle()
        assertTrue(vm.state.first().permissionResolved)
        assertTrue(!vm.state.first().permissionFailed)

        // Post-resolution check failure (e.g. a resume re-check throws). The
        // screen only offers retry in the unresolved branch, so the failure
        // must drop the state back to retryable loading — otherwise the last
        // known permission UI stays up with no recovery path.
        permission.checkThrowable = IOException("prefs locked")
        vm.onResume()
        advanceUntilIdle()

        assertTrue(vm.state.first().permissionFailed)
        assertTrue(!vm.state.first().permissionResolved)
    }

    @Test
    fun camera_permission_observe_failure_after_resolution_restores_retry_state() = runTest {
        val permission = FakePermissionPort().apply {
            state.value = PermissionState.Granted
        }
        val vm = cameraViewModel(permission, FakeCameraPort(), FakeRepo())
        advanceUntilIdle()
        assertTrue(vm.state.first().permissionResolved)

        // The observe source dies after resolution; once the use case's
        // retry budget is exhausted it surfaces a terminal Failure (then
        // completes). Re-subscribing must land in retryable loading, not
        // leave the resolved UI up with the failure hidden.
        permission.observeThrowable = IOException("observer died")
        vm.retryPermission()
        advanceUntilIdle()

        assertTrue(vm.state.first().permissionFailed)
        assertTrue(!vm.state.first().permissionResolved)
    }

    @Test
    fun camera_rationale_confirm_requests_permission_launch_once() = runTest {
        val permission = FakePermissionPort()
        val center = DefaultNotificationCenter()
        val vm = cameraViewModel(permission, FakeCameraPort(), FakeRepo(), center)
        advanceUntilIdle()

        // Double-tap must not stack two rationale dialogs (synchronous guard).
        vm.onPermissionRequestClicked()
        vm.onPermissionRequestClicked()
        advanceUntilIdle()
        assertEquals(1, center.dialogs.value.size)
        assertTrue(!vm.state.first().permissionLaunchRequested)

        // Confirming the rationale asks the screen to launch the system dialog.
        confirmHeadDialog(center)
        advanceUntilIdle()
        assertTrue(vm.state.first().permissionLaunchRequested)
        assertTrue(center.dialogs.value.isEmpty())

        // The screen acknowledges once it has launched (or failed gracefully).
        vm.onPermissionLaunchHandled()
        assertTrue(!vm.state.first().permissionLaunchRequested)
    }

    @Test
    fun camera_rationale_dismiss_does_not_request_launch() = runTest {
        val permission = FakePermissionPort()
        val center = DefaultNotificationCenter()
        val vm = cameraViewModel(permission, FakeCameraPort(), FakeRepo(), center)
        advanceUntilIdle()

        vm.onPermissionRequestClicked()
        advanceUntilIdle()
        val pending = center.dialogs.value.single()
        center.completeDialog(pending.id, actionId = pending.dismissAction!!.id)
        advanceUntilIdle()

        assertTrue(!vm.state.first().permissionLaunchRequested)
        assertTrue(center.dialogs.value.isEmpty())

        // The in-flight guard resets after dismissal: a later tap queues a
        // fresh rationale dialog.
        vm.onPermissionRequestClicked()
        advanceUntilIdle()
        assertEquals(1, center.dialogs.value.size)
    }

    @Test
    fun camera_vm_clear_cancels_pending_rationale_dialog() = runTest {
        val permission = FakePermissionPort()
        val center = DefaultNotificationCenter()
        val vm = cameraViewModel(permission, FakeCameraPort(), FakeRepo(), center)
        advanceUntilIdle()

        vm.onPermissionRequestClicked()
        advanceUntilIdle()
        assertEquals(1, center.dialogs.value.size)

        // Leaving the camera clears the entry-scoped VM: the confirm waiter
        // is cancelled and the pending dialog leaves the app-wide queue.
        // (Rotation does NOT clear the VM, so the dialog survives it — see
        // the instrumented rotation test.)
        val store = ViewModelStore()
        store.put("camera", vm)
        store.clear()
        advanceUntilIdle()

        assertTrue(center.dialogs.value.isEmpty())
        assertTrue(!vm.state.first().permissionLaunchRequested)
    }

    @Test
    fun home_load_failure_keeps_already_loaded_items() = runTest {
        val repo = FakeRepo()
        val item = MediaItem(
            "id-1", "private://media/1.jpg", "image/jpeg",
            sizeBytes = 10, createdAt = Instant.EPOCH, source = MediaSource.CAMERA,
        )
        repo.library.value = Result.Success(listOf(item))
        val vm = MediaHomeViewModel(ObserveMediaLibraryUseCase(repo), ImportPickedImageUseCase(repo), DefaultNotificationCenter())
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
        val vm = MediaDetailViewModel("id-9", ObserveMediaByIdUseCase(repo), DeleteMediaUseCase(repo), DefaultNotificationCenter())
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
    }

    @Test
    fun home_retry_joins_previous_collector() = runTest {
        val repo = FakeRepo()
        val vm = MediaHomeViewModel(ObserveMediaLibraryUseCase(repo), ImportPickedImageUseCase(repo), DefaultNotificationCenter())
        advanceUntilIdle()
        assertEquals(1, repo.activeCollectors)

        vm.retry()
        advanceUntilIdle()

        // cancelAndJoin: the old collector fully stops before the new one
        // starts, so concurrent collectors never exceed one.
        assertEquals(1, repo.maxActiveCollectors)
        assertEquals(1, repo.activeCollectors)
        assertTrue(!vm.state.first().isLoading)
    }

    @Test
    fun home_importSuccessBeforeTerminalFailureProcessed_restartsObservation() = runTest {
        // Lost-wakeup race: the import coroutine resumes (job still active)
        // BEFORE the collector processes the flow's terminal Failure. The
        // awaiting-restart flag must make the collector restart observation
        // itself; without it the imported photo never appears.
        val delegate = FakeRepo()
        var subscriptions = 0
        val repo = object : MediaRepositoryPort by delegate {
            override fun observeLibrary(): Flow<AppResult<List<MediaItem>>> = flow {
                subscriptions++
                delay(1_000)
                emit(
                    Result.Failure(
                        AppError.System(
                            code = "ERR_MEDIA_OBSERVE_FAILED",
                            message = "db down",
                            subsystem = AppError.Subsystem.MEDIA,
                        ),
                    ),
                )
                // Terminal: flow completes after the Failure emission.
            }
        }
        val vm = MediaHomeViewModel(ObserveMediaLibraryUseCase(repo), ImportPickedImageUseCase(repo), DefaultNotificationCenter())

        // Import completes during the collector's delay (before Failure).
        vm.importPicked({ ByteArrayInputStream(byteArrayOf(1, 2, 3)) }, "image/png")
        advanceUntilIdle()

        // First collector failed terminally post-import -> restarted once;
        // the restarted collector also fails but must not loop.
        assertEquals(2, subscriptions)
        assertTrue(vm.state.first().loadFailed)
    }

    @Test
    fun home_importAfterFailureProcessedButBeforeCompletion_restartsExactlyOnce() = runTest {
        val delegate = FakeRepo()
        val failureProcessed = CompletableDeferred<Unit>()
        val allowCompletion = CompletableDeferred<Unit>()
        var subscriptions = 0
        val repo = object : MediaRepositoryPort by delegate {
            override fun observeLibrary(): Flow<AppResult<List<MediaItem>>> = flow {
                subscriptions++
                if (subscriptions == 1) {
                    emit(
                        Result.Failure(
                            AppError.System(
                                code = "ERR_MEDIA_OBSERVE_FAILED",
                                message = "db down",
                                subsystem = AppError.Subsystem.MEDIA,
                            ),
                        ),
                    )
                    // emit() returns only after the ViewModel's Failure branch
                    // has run. Hold the flow itself before terminal completion.
                    failureProcessed.complete(Unit)
                    allowCompletion.await()
                } else {
                    emit(delegate.library.value)
                    awaitCancellation()
                }
            }
        }
        val vm = MediaHomeViewModel(
            ObserveMediaLibraryUseCase(repo),
            ImportPickedImageUseCase(repo),
            DefaultNotificationCenter(),
        )
        advanceUntilIdle()
        assertTrue(failureProcessed.isCompleted)
        assertTrue(vm.state.first().loadFailed)
        assertEquals(1, subscriptions)

        // The old job is still active, but its Failure branch already saw the
        // flag as false. Import must wait for this job's completion handler.
        vm.importPicked({ ByteArrayInputStream(byteArrayOf(1, 2, 3)) }, "image/png")
        advanceUntilIdle()
        assertEquals(1, subscriptions)
        assertTrue(vm.state.first().loadFailed)

        allowCompletion.complete(Unit)
        advanceUntilIdle()

        // Completion consumes the pending import exactly once and the new
        // collector receives the imported item without a manual retry.
        assertEquals(2, subscriptions)
        assertTrue(!vm.state.first().loadFailed)
        assertEquals(1, vm.state.first().items.size)
    }

    @Test
    fun vm_clear_cancels_home_and_detail_collectors() = runTest {
        val repo = FakeRepo()
        val item = MediaItem(
            "id-9", "private://media/9.jpg", "image/jpeg",
            sizeBytes = 10, createdAt = Instant.EPOCH, source = MediaSource.CAMERA,
        )
        repo.library.value = Result.Success(listOf(item))
        val store = ViewModelStore()
        val homeVm = MediaHomeViewModel(ObserveMediaLibraryUseCase(repo), ImportPickedImageUseCase(repo), DefaultNotificationCenter())
        val detailVm = MediaDetailViewModel("id-9", ObserveMediaByIdUseCase(repo), DeleteMediaUseCase(repo), DefaultNotificationCenter())
        advanceUntilIdle()
        assertEquals(2, repo.activeCollectors)

        store.put("home", homeVm)
        store.put("detail", detailVm)
        store.clear()
        advanceUntilIdle()

        assertEquals(0, repo.activeCollectors)
    }

    @Test
    fun home_import_cancellation_clears_visible_busy_state() = runTest {
        val repo = FakeRepo().apply { importBarrier = CompletableDeferred() }
        val vm = MediaHomeViewModel(
            ObserveMediaLibraryUseCase(repo),
            ImportPickedImageUseCase(repo),
            DefaultNotificationCenter(),
        )
        advanceUntilIdle()

        vm.importPicked({ ByteArrayInputStream(byteArrayOf(1, 2, 3)) }, "image/png")
        advanceUntilIdle()
        assertTrue(vm.state.first().isImporting)

        val store = ViewModelStore()
        store.put("home", vm)
        store.clear()
        advanceUntilIdle()

        assertTrue(!vm.state.first().isImporting)
    }

    @Test
    fun detail_delete_cancellation_clears_visible_busy_state() = runTest {
        val item = MediaItem(
            "id-9", "private://media/9.jpg", "image/jpeg",
            sizeBytes = 10, createdAt = Instant.EPOCH, source = MediaSource.CAMERA,
        )
        val repo = FakeRepo().apply {
            library.value = Result.Success(listOf(item))
            deleteBarrier = CompletableDeferred()
        }
        val center = DefaultNotificationCenter()
        val vm = MediaDetailViewModel(
            "id-9",
            ObserveMediaByIdUseCase(repo),
            DeleteMediaUseCase(repo),
            center,
        )
        advanceUntilIdle()

        vm.onDeleteClicked()
        advanceUntilIdle()
        confirmHeadDialog(center)
        advanceUntilIdle()
        assertTrue(vm.state.first().isDeleting)

        val store = ViewModelStore()
        store.put("detail", vm)
        store.clear()
        advanceUntilIdle()

        assertTrue(!vm.state.first().isDeleting)
    }

    @Test
    fun camera_vm_clear_cancels_all_collectors() = runTest {
        val permission = FakePermissionPort().apply {
            state.value = PermissionState.Granted
        }
        val camera = FakeCameraPort()
        val prefs = FakePrefs()
        val vm = CameraViewModel(
            ensurePermission = EnsureCameraPermissionUseCase(permission),
            capturePhoto = CapturePhotoUseCase(camera, FakeRepo(), prefs, FakeFileStore()),
            updateCameraConfig = UpdateCameraConfigUseCase(camera, prefs),
            cameraPreferences = prefs,
            cameraPort = camera,
            cameraControllerProvider = { error("must not be resolved in JVM tests") },
            notifier = DefaultNotificationCenter(),
        )
        advanceUntilIdle()
        assertEquals(1, permission.activeCollectors)
        assertEquals(1, prefs.activeConfigCollectors)
        assertEquals(1, camera.activeStateCollectors)

        val store = ViewModelStore()
        store.put("camera", vm)
        store.clear()
        advanceUntilIdle()

        assertEquals(0, permission.activeCollectors)
        assertEquals(0, prefs.activeConfigCollectors)
        assertEquals(0, camera.activeStateCollectors)

        // The conflated config worker is quiescent too: a tap after clear
        // enqueues into the orphaned channel and applies nothing.
        vm.onFlipLensClicked()
        advanceUntilIdle()
        assertTrue(prefs.attempted.isEmpty())
    }

    @Test
    fun camera_retry_bind_before_prefs_load_is_noop() = runTest {
        val permission = FakePermissionPort().apply {
            state.value = PermissionState.Granted
        }
        val camera = FakeCameraPort()
        val prefs = FakePrefs().apply { holdConfigFlow = true }
        val vm = CameraViewModel(
            ensurePermission = EnsureCameraPermissionUseCase(permission),
            capturePhoto = CapturePhotoUseCase(camera, FakeRepo(), prefs, FakeFileStore()),
            updateCameraConfig = UpdateCameraConfigUseCase(camera, prefs),
            cameraPreferences = prefs,
            cameraPort = camera,
            cameraControllerProvider = { error("must not be resolved in JVM tests") },
            notifier = DefaultNotificationCenter(),
        )
        advanceUntilIdle()
        assertTrue(!vm.state.first().prefsLoaded)

        vm.onRetryBindClicked()
        advanceUntilIdle()

        // The default config must not be persisted/applied over the saved one.
        assertTrue(prefs.attempted.isEmpty())
        assertEquals(CameraConfig(), vm.state.first().config)
    }

    @Test
    fun camera_state_flow_failure_surfaces_failed_and_recovers_on_restart() = runTest {
        val permission = FakePermissionPort().apply {
            state.value = PermissionState.Granted
        }
        val camera = FakeCameraPort().apply { stateThrowable = IOException("hal stream died") }
        val center = DefaultNotificationCenter()
        val vm = cameraViewModel(permission, camera, FakeRepo(), center)
        advanceUntilIdle()

        // Collector restarted (backoff skipped by the test scheduler) and
        // resubscribed: a later bind is reflected again.
        vm.onFlipLensClicked()
        advanceUntilIdle()

        assertEquals(CameraState.Bound(CameraConfig().flippedLens()), vm.state.first().camera)
        assertTrue(center.snackbars.value.isNotEmpty())
    }

    @Test
    fun camera_prefs_flow_failure_restarts_and_loads() = runTest {
        val permission = FakePermissionPort().apply {
            state.value = PermissionState.Granted
        }
        val prefs = FakePrefs().apply { configThrowable = IOException("prefs locked") }
        val camera = FakeCameraPort()
        val vm = CameraViewModel(
            ensurePermission = EnsureCameraPermissionUseCase(permission),
            capturePhoto = CapturePhotoUseCase(camera, FakeRepo(), prefs, FakeFileStore()),
            updateCameraConfig = UpdateCameraConfigUseCase(camera, prefs),
            cameraPreferences = prefs,
            cameraPort = camera,
            cameraControllerProvider = { error("must not be resolved in JVM tests") },
            notifier = DefaultNotificationCenter(),
        )
        advanceUntilIdle()

        assertTrue(vm.state.first().prefsLoaded)
        vm.onFlipLensClicked()
        advanceUntilIdle()
        assertEquals(CameraConfig().flippedLens(), vm.state.first().config)
    }

    @Test
    fun detail_item_deleted_elsewhere_shows_gone_not_load_failure() = runTest {
        val repo = FakeRepo()
        val item = MediaItem(
            "id-9", "private://media/9.jpg", "image/jpeg",
            sizeBytes = 10, createdAt = Instant.EPOCH, source = MediaSource.CAMERA,
        )
        repo.library.value = Result.Success(listOf(item))
        val vm = MediaDetailViewModel("id-9", ObserveMediaByIdUseCase(repo), DeleteMediaUseCase(repo), DefaultNotificationCenter())
        advanceUntilIdle()
        assertEquals("id-9", vm.state.first().item?.id)

        repo.library.value = Result.Success(emptyList())
        advanceUntilIdle()

        assertEquals(null, vm.state.first().item)
        assertTrue(!vm.state.first().loadFailed)
        assertTrue(!vm.state.first().isLoading)
    }

    @Test
    fun camera_worker_failure_does_not_clobber_newer_conflated_tap() = runTest {
        // Regression: tap1 in flight fails while tap2/tap3 already composed
        // into lastRequestedConfig. The failure handler must NOT overwrite
        // the newer request with the still-old applied config.
        val permission = FakePermissionPort().apply { state.value = PermissionState.Granted }
        val camera = FakeCameraPort()
        val repo = FakeRepo()
        val prefs = FakePrefs().apply {
            firstUpdateBarrier = CompletableDeferred()
            firstUpdateFailure = Result.Failure(
                AppError.System(
                    code = "ERR_PREFS_CAMERA_UPDATE_FAILED",
                    message = "disk full",
                    subsystem = AppError.Subsystem.PERSISTENCE,
                ),
            )
        }
        val center = DefaultNotificationCenter()
        val vm = CameraViewModel(
            ensurePermission = EnsureCameraPermissionUseCase(permission),
            capturePhoto = CapturePhotoUseCase(camera, repo, prefs, FakeFileStore()),
            updateCameraConfig = UpdateCameraConfigUseCase(camera, prefs),
            cameraPreferences = prefs,
            cameraPort = camera,
            cameraControllerProvider = { error("must not be resolved in JVM tests") },
            notifier = center,
        )
        advanceUntilIdle()

        val first = CameraConfig().flippedLens() // FRONT/OFF (in flight)
        vm.onFlipLensClicked()
        vm.onCycleFlashClicked() // FRONT/ON (buffered)
        val latest = first.cycledFlash().flippedLens() // BACK/ON (conflated)
        vm.onFlipLensClicked()

        prefs.firstUpdateBarrier?.complete(Unit)
        advanceUntilIdle()

        // Conflated intermediate (FRONT/ON) never persisted; latest applied.
        assertEquals(listOf(first, latest), prefs.attempted)
        assertEquals(latest, vm.state.first().config)
        assertTrue(center.snackbars.value.isNotEmpty())

        // Next tap composes from the truth (latest), not the clobbered state.
        prefs.firstUpdateFailure = null
        vm.onCycleFlashClicked()
        advanceUntilIdle()
        assertEquals(latest.cycledFlash(), prefs.attempted.last())
        assertEquals(latest.cycledFlash(), vm.state.first().config)
    }

    @Test
    fun camera_worker_success_conflates_intermediate_taps() = runTest {
        val permission = FakePermissionPort().apply { state.value = PermissionState.Granted }
        val camera = FakeCameraPort()
        val prefs = FakePrefs().apply { firstUpdateBarrier = CompletableDeferred() }
        val vm = CameraViewModel(
            ensurePermission = EnsureCameraPermissionUseCase(permission),
            capturePhoto = CapturePhotoUseCase(camera, FakeRepo(), prefs, FakeFileStore()),
            updateCameraConfig = UpdateCameraConfigUseCase(camera, prefs),
            cameraPreferences = prefs,
            cameraPort = camera,
            cameraControllerProvider = { error("must not be resolved in JVM tests") },
            notifier = DefaultNotificationCenter(),
        )
        advanceUntilIdle()

        val first = CameraConfig().flippedLens()
        vm.onFlipLensClicked()
        vm.onCycleFlashClicked()
        val latest = first.cycledFlash().flippedLens()
        vm.onFlipLensClicked()

        prefs.firstUpdateBarrier?.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(first, latest), prefs.attempted)
        assertEquals(latest, vm.state.first().config)
    }

    @Test
    fun camera_capture_in_flight_is_reflected_synchronously() = runTest {
        val permission = FakePermissionPort().apply { state.value = PermissionState.Granted }
        val camera = FakeCameraPort().apply { captureBarrier = CompletableDeferred() }
        val vm = cameraViewModel(permission, camera, FakeRepo())
        advanceUntilIdle()

        vm.onCaptureClicked()
        // Before the capture settles (or even emits Capturing), the UI state
        // must already report in-flight so Back cannot cancel the shot.
        assertTrue(vm.state.first().isCaptureInFlight)

        camera.captureBarrier?.complete(Unit)
        advanceUntilIdle()
        assertTrue(!vm.state.first().isCaptureInFlight)
        assertEquals("id-1", vm.state.first().capturedMediaId)
    }

    @Test
    fun home_triple_retry_keeps_single_collector() = runTest {
        val repo = FakeRepo()
        val vm = MediaHomeViewModel(ObserveMediaLibraryUseCase(repo), ImportPickedImageUseCase(repo), DefaultNotificationCenter())
        advanceUntilIdle()

        vm.retry()
        vm.retry()
        vm.retry()
        advanceUntilIdle()

        assertEquals(1, repo.maxActiveCollectors)
        assertEquals(1, repo.activeCollectors)
    }

    @Test
    fun home_triple_retry_waits_for_oldest_cancellation_cleanup() = runTest {
        val cleanupGate = CompletableDeferred<Unit>()
        val repo = FakeRepo().apply { firstCollectorCleanupBarrier = cleanupGate }
        val vm = MediaHomeViewModel(
            ObserveMediaLibraryUseCase(repo),
            ImportPickedImageUseCase(repo),
            DefaultNotificationCenter(),
        )
        advanceUntilIdle()

        vm.retry()
        vm.retry()
        vm.retry()
        advanceUntilIdle()

        try {
            // Intermediate jobs may be cancelled while joining, but the newest
            // job must still join the oldest collector's NonCancellable cleanup.
            assertEquals(1, repo.collectorStarts)
            assertEquals(1, repo.activeCollectors)
            assertEquals(1, repo.maxActiveCollectors)
        } finally {
            cleanupGate.complete(Unit)
        }
        advanceUntilIdle()

        assertEquals(2, repo.collectorStarts)
        assertEquals(1, repo.activeCollectors)
        assertEquals(1, repo.maxActiveCollectors)
    }

    @Test
    fun detail_triple_retry_waits_for_oldest_cancellation_cleanup() = runTest {
        val cleanupGate = CompletableDeferred<Unit>()
        val repo = FakeRepo().apply { firstCollectorCleanupBarrier = cleanupGate }
        val vm = MediaDetailViewModel(
            "id-9",
            ObserveMediaByIdUseCase(repo),
            DeleteMediaUseCase(repo),
            DefaultNotificationCenter(),
        )
        advanceUntilIdle()

        vm.retry()
        vm.retry()
        vm.retry()
        advanceUntilIdle()

        try {
            assertEquals(1, repo.collectorStarts)
            assertEquals(1, repo.activeCollectors)
            assertEquals(1, repo.maxActiveCollectors)
        } finally {
            cleanupGate.complete(Unit)
        }
        advanceUntilIdle()

        assertEquals(2, repo.collectorStarts)
        assertEquals(1, repo.activeCollectors)
        assertEquals(1, repo.maxActiveCollectors)
    }

    @Test
    fun camera_permission_triple_retry_waits_for_oldest_cancellation_cleanup() = runTest {
        val cleanupGate = CompletableDeferred<Unit>()
        val permission = FakePermissionPort().apply { firstCollectorCleanupBarrier = cleanupGate }
        val vm = cameraViewModel(permission, FakeCameraPort(), FakeRepo())
        advanceUntilIdle()

        vm.retryPermission()
        vm.retryPermission()
        vm.retryPermission()
        advanceUntilIdle()

        try {
            assertEquals(1, permission.collectorStarts)
            assertEquals(1, permission.activeCollectors)
            assertEquals(1, permission.maxActiveCollectors)
        } finally {
            cleanupGate.complete(Unit)
        }
        advanceUntilIdle()

        assertEquals(2, permission.collectorStarts)
        assertEquals(1, permission.activeCollectors)
        assertEquals(1, permission.maxActiveCollectors)
    }

    @Test
    fun home_import_after_terminal_load_failure_restarts_observation() = runTest {
        val repo = FakeRepo().apply {
            completeAfterFailure = true
            library.value = Result.Failure(
                AppError.System(
                    code = "ERR_MEDIA_OBSERVE_FAILED",
                    message = "db down",
                    subsystem = AppError.Subsystem.MEDIA,
                ),
            )
        }
        val vm = MediaHomeViewModel(ObserveMediaLibraryUseCase(repo), ImportPickedImageUseCase(repo), DefaultNotificationCenter())
        advanceUntilIdle()
        assertTrue(vm.state.first().loadFailed)
        // The collector terminated after the terminal Failure emission.
        assertEquals(0, repo.activeCollectors)

        vm.importPicked({ ByteArrayInputStream(byteArrayOf(1, 2, 3)) }, "image/jpeg")
        advanceUntilIdle()

        // Observation restarted: the imported item appears without manual retry.
        assertTrue(!vm.state.first().loadFailed)
        assertEquals(1, vm.state.first().items.size)
        assertEquals(1, repo.activeCollectors)
    }

    @Test
    fun detail_failure_after_delete_does_not_flash_retry_ui() = runTest {
        val repo = FakeRepo()
        val item = MediaItem(
            "id-9", "private://media/9.jpg", "image/jpeg",
            sizeBytes = 10, createdAt = Instant.EPOCH, source = MediaSource.CAMERA,
        )
        repo.library.value = Result.Success(listOf(item))
        val center = DefaultNotificationCenter()
        val vm = MediaDetailViewModel("id-9", ObserveMediaByIdUseCase(repo), DeleteMediaUseCase(repo), center)
        advanceUntilIdle()

        vm.onDeleteClicked()
        advanceUntilIdle()
        confirmHeadDialog(center)
        advanceUntilIdle()
        assertTrue(vm.state.first().deleted)

        // A failure emission racing the pop must respect the deleted latch.
        repo.library.value = Result.Failure(
            AppError.System(
                code = "ERR_MEDIA_OBSERVE_FAILED",
                message = "db down",
                subsystem = AppError.Subsystem.MEDIA,
            ),
        )
        advanceUntilIdle()

        assertTrue(vm.state.first().deleted)
        assertTrue(!vm.state.first().loadFailed)
        // No error snackbar from the post-delete failure (deleted latch).
        assertTrue(center.snackbars.value.isEmpty())
    }

    private fun cameraViewModel(
        permission: FakePermissionPort,
        camera: FakeCameraPort,
        repo: FakeRepo,
        notifier: NotificationCenter = DefaultNotificationCenter(),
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
            notifier = notifier,
        )
    }
}
