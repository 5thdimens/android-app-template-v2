package com.template.feature.media

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.notifications.DefaultNotificationCenter
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.CameraState
import com.template.domain.camera.port.CameraPort
import com.template.domain.camera.port.CameraPreferencesPort
import com.template.domain.camera.usecase.CapturePhotoUseCase
import com.template.domain.camera.usecase.UpdateCameraConfigUseCase
import com.template.domain.media.model.MediaItem
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import com.template.domain.media.port.MediaRepositoryPort
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.port.PermissionPort
import com.template.domain.permission.usecase.EnsureCameraPermissionUseCase
import com.template.feature.media.camera.CameraViewModel
import java.io.InputStream
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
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

class CameraRetryEdgeCaseTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun retrySameConfig_failOnceThenSucceed_singleBindPerTapAndNoSnackbarNoise() = runTest {
        val camera = FakeCamPort()
        val prefs = FakeCamPrefs()
        val center = DefaultNotificationCenter()
        val vm = CameraViewModel(
            ensurePermission = EnsureCameraPermissionUseCase(GrantedPerm()),
            capturePhoto = CapturePhotoUseCase(camera, UnusedRepo(), prefs, UnusedFiles()),
            updateCameraConfig = UpdateCameraConfigUseCase(camera, prefs),
            cameraPreferences = prefs,
            cameraPort = camera,
            cameraControllerProvider = { error("unused") },
            notifier = center,
        )
        advanceUntilIdle()
        camera.failuresRemaining = 1
        camera.lastFailureCode = "ERR_CAMERA_IN_USE"
        camera.portState.value = CameraState.Failed(inUseError())
        advanceUntilIdle()
        assertTrue(vm.state.value.camera is CameraState.Failed)
        val baselineCalls = camera.updateCalls // includes init prefs-seed updateConfig

        // First Retry: fails once. Must not trigger a rollback second bind,
        // and must not pop an error snackbar over the ErrorBanner.
        vm.onRetryBindClicked()
        advanceUntilIdle()

        assertEquals("one tap = one bind attempt", baselineCalls + 1, camera.updateCalls)
        assertTrue("banner already shows failure; snackbar must stay empty", center.snackbars.value.isEmpty())
        assertTrue(vm.state.value.camera is CameraState.Failed)

        // Second Retry: succeeds (transient contention cleared).
        vm.onRetryBindClicked()
        advanceUntilIdle()

        assertEquals(baselineCalls + 2, camera.updateCalls)
        assertTrue("working preview after retry", vm.state.value.camera is CameraState.Bound)
        assertTrue("recovered preview must never show an error snackbar", center.snackbars.value.isEmpty())
    }

    @Test
    fun notBoundTeardownFailure_doesNotEmitGhostSnackbar() = runTest {
        val camera = FakeCamPort()
        val prefs = FakeCamPrefs()
        val center = DefaultNotificationCenter()
        val vm = CameraViewModel(
            ensurePermission = EnsureCameraPermissionUseCase(GrantedPerm()),
            capturePhoto = CapturePhotoUseCase(camera, UnusedRepo(), prefs, UnusedFiles()),
            updateCameraConfig = UpdateCameraConfigUseCase(camera, prefs),
            cameraPreferences = prefs,
            cameraPort = camera,
            cameraControllerProvider = { error("unused") },
            notifier = center,
        )
        advanceUntilIdle()

        camera.failNotBoundNext = true
        vm.onFlipLensClicked()
        advanceUntilIdle()

        assertTrue("closing-screen bind race must not queue snackbar", center.snackbars.value.isEmpty())
        assertEquals("changed config still rolls back to previous config", CameraConfig(), vm.state.value.config)
    }

    private class GrantedPerm : PermissionPort {
        private val flow = MutableStateFlow<PermissionState>(PermissionState.Granted)
        override suspend fun check(permission: AppPermission) = flow.value
        override fun observe(permission: AppPermission): Flow<PermissionState> = flow
        override suspend fun recordRequestOutcome(permission: AppPermission, granted: Boolean) = Unit
        override fun close() = Unit
    }

    private class FakeCamPrefs : CameraPreferencesPort {
        private val state = MutableStateFlow(CameraConfig())
        override val config: Flow<CameraConfig> = state
        override suspend fun updateConfig(config: CameraConfig): AppResult<Unit> {
            state.value = config
            return Result.Success(Unit)
        }
    }

    private class FakeCamPort : CameraPort {
        val portState = MutableStateFlow<CameraState>(CameraState.Unbound)
        override val state: Flow<CameraState> = portState
        var updateCalls = 0
        var failuresRemaining = 0
        var lastFailureCode = "ERR_CAMERA_IN_USE"
        var failNotBoundNext = false

        override suspend fun updateConfig(config: CameraConfig): AppResult<Unit> {
            updateCalls++
            when {
                failNotBoundNext -> {
                    failNotBoundNext = false
                    portState.value = CameraState.Unbound
                    return Result.Failure(
                        AppError.Business(code = "ERR_CAMERA_NOT_BOUND", message = "not bound", userFacingKey = "k"),
                    )
                }
                failuresRemaining > 0 -> {
                    failuresRemaining--
                    portState.value = CameraState.Failed(inUseError(lastFailureCode))
                    return Result.Failure(inUseError(lastFailureCode))
                }
                else -> {
                    portState.value = CameraState.Bound(config)
                    return Result.Success(Unit)
                }
            }
        }

        override suspend fun capture(config: CameraConfig): AppResult<StoredFile> =
            Result.Failure(inUseError())
    }

    private class UnusedRepo : MediaRepositoryPort {
        override fun observeLibrary(): Flow<Result<List<MediaItem>>> = flowOf(Result.Success(emptyList()))
        override fun observeById(id: String): Flow<Result<MediaItem?>> = flowOf(Result.Success(null))
        override suspend fun getById(id: String): AppResult<MediaItem> = throw UnsupportedOperationException()
        override suspend fun registerCaptured(stored: StoredFile): AppResult<MediaItem> = throw UnsupportedOperationException()
        override suspend fun importPicked(openStream: suspend () -> InputStream?, mimeType: String?): AppResult<MediaItem> =
            throw UnsupportedOperationException()
        override suspend fun delete(id: String): AppResult<Unit> = Result.Success(Unit)
        override suspend fun pruneLibrary(maxBytes: Long, maxCount: Int, sacredId: String?): AppResult<Unit> = Result.Success(Unit)
    }

    private class UnusedFiles : FileStorePort {
        override suspend fun saveImageStream(input: InputStream, mimeType: String?, maxBytes: Long): AppResult<StoredFile> =
            throw UnsupportedOperationException()
        override suspend fun saveSurveyImageStream(input: InputStream, mimeType: String?, maxBytes: Long): AppResult<StoredFile> =
            throw UnsupportedOperationException()
        override suspend fun createTempFile(): AppResult<String> = throw UnsupportedOperationException()
        override suspend fun promoteTempFile(tempRef: String, mimeType: String): AppResult<StoredFile> =
            throw UnsupportedOperationException()
        override suspend fun delete(ref: String): AppResult<Unit> = Result.Success(Unit)
        override suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit> = Result.Success(Unit)
        override suspend fun openReadStream(ref: String): AppResult<InputStream> = throw UnsupportedOperationException()
        override suspend fun saveStreamToTemp(input: InputStream, maxBytes: Long): AppResult<com.template.domain.media.model.StoredBlob> =
            throw UnsupportedOperationException()
        override suspend fun promoteTempBlob(tempRef: String, mimeType: String): AppResult<com.template.domain.media.model.StoredBlob> =
            throw UnsupportedOperationException()
        override suspend fun listMediaRefs(): AppResult<List<String>> = Result.Success(emptyList())
    }

}

private fun inUseError(code: String = "ERR_CAMERA_IN_USE"): AppError = AppError.System(
    code = code,
    message = "busy",
    subsystem = AppError.Subsystem.CAMERA,
)
