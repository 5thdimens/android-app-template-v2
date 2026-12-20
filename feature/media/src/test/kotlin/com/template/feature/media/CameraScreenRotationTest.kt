package com.template.feature.media
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

import android.content.Context
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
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
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import com.template.domain.media.port.MediaRepositoryPort
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.port.PermissionPort
import com.template.domain.permission.usecase.EnsureCameraPermissionUseCase
import com.template.feature.media.camera.CameraScreen
import com.template.feature.media.camera.CameraViewModel
import com.template.uikit.theme.Theme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.runner.RunWith
import org.junit.Test
import java.io.InputStream
import java.time.Instant

private class RotFakePermissionPort : PermissionPort {
    private val state = MutableStateFlow<PermissionState>(PermissionState.NotDetermined)
    override suspend fun check(permission: AppPermission): PermissionState = state.value
    override fun observe(permission: AppPermission): Flow<PermissionState> = state
}

private class RotFakeCameraPort : CameraPort {
    override val state: Flow<CameraState> = MutableStateFlow(CameraState.Unbound)
    override suspend fun updateConfig(config: CameraConfig): AppResult<Unit> = Result.Success(Unit)
    override suspend fun capture(config: CameraConfig): AppResult<StoredFile> =
        Result.Success(StoredFile("private://media/1.jpg", "image/jpeg", 10))
}

private class RotFakePrefs : CameraPreferencesPort {
    override val config: Flow<CameraConfig> = MutableStateFlow(CameraConfig())
    override suspend fun updateConfig(config: CameraConfig): AppResult<Unit> = Result.Success(Unit)
}

private class RotFakeRepo : MediaRepositoryPort {
    override fun observeLibrary(): Flow<AppResult<List<MediaItem>>> =
        MutableStateFlow(Result.Success(emptyList()))

    override fun observeById(id: String): Flow<AppResult<MediaItem?>> =
        MutableStateFlow(Result.Success(null))

    override suspend fun getById(id: String): AppResult<MediaItem> = error("unused in this test")
    override suspend fun registerCaptured(stored: StoredFile): AppResult<MediaItem> = error("unused in this test")
    override suspend fun importPicked(
        openStream: suspend () -> InputStream?,
        mimeType: String?,
    ): AppResult<MediaItem> = error("unused in this test")

    override suspend fun delete(id: String): AppResult<Unit> = error("unused in this test")
    override suspend fun pruneLibrary(maxBytes: Long, maxCount: Int, sacredId: String?): AppResult<Unit> =
        Result.Success(Unit)
}

private class RotFakeFileStore : FileStorePort {
    override suspend fun saveImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> = error("unused in this test")

    override suspend fun saveSurveyImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> = error("unused in this test")

    override suspend fun createTempFile(): AppResult<String> = error("unused in this test")
    override suspend fun promoteTempFile(tempRef: String, mimeType: String): AppResult<StoredFile> =
        error("unused in this test")

    override suspend fun openReadStream(ref: String): AppResult<InputStream> = error("unused in this test")
    override suspend fun saveStreamToTemp(input: InputStream, maxBytes: Long): AppResult<StoredBlob> =
        error("unused in this test")

    override suspend fun promoteTempBlob(tempRef: String, mimeType: String): AppResult<StoredBlob> =
        error("unused in this test")

    override suspend fun delete(ref: String): AppResult<Unit> = error("unused in this test")
    override suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit> = error("unused in this test")
    override suspend fun listMediaRefs(): AppResult<List<String>> = error("unused in this test")
}

/** Resolves strings through the target context so assertions are locale-independent. */
private fun string(resId: Int): String =
    ApplicationProvider.getApplicationContext<Context>().getString(resId)

/**
 * Instrumented regression test: the camera permission rationale confirm must
 * survive composition recreation (rotation). The confirm waiter lives in the
 * ViewModel's scope, so disposing/recreating the composition keeps the
 * pending dialog on the app-wide queue; with the old screen-scope
 * (rememberCoroutineScope) confirm, recreation cancelled the waiter and the
 * dialog vanished.
 *
 * [StateRestorationTester.emulateSavedInstanceStateRestore] disposes the
 * composition and recomposes it — the same scope cancellation rotation
 * causes — without needing a device orientation change.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class CameraScreenRotationTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun rationaleDialog_survivesCompositionRecreation() {
        val center = DefaultNotificationCenter()
        val camera = RotFakeCameraPort()
        val prefs = RotFakePrefs()
        val viewModel = CameraViewModel(
            ensurePermission = EnsureCameraPermissionUseCase(RotFakePermissionPort()),
            capturePhoto = CapturePhotoUseCase(camera, RotFakeRepo(), prefs, RotFakeFileStore()),
            updateCameraConfig = UpdateCameraConfigUseCase(camera, prefs),
            cameraPreferences = prefs,
            cameraPort = camera,
            cameraControllerProvider = { error("preview must not bind in this test") },
            notifier = center,
        )

        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            Theme {
                CameraScreen(viewModel = viewModel, onCaptured = {}, onBack = {})
            }
        }

        // First permission check resolves into the NotDetermined purpose screen.
        composeRule.waitUntil(timeoutMillis = 10_000) { viewModel.state.value.permissionResolved }
        composeRule.onNodeWithText(string(R.string.camera_continue)).performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) { center.dialogs.value.size == 1 }

        // Rotation: composition disposed + recreated. The VM (and its
        // confirm waiter) survive; the pending dialog must still be queued,
        // and the recreated composition must re-render the purpose screen
        // from the same VM state (not a blank or reset UI).
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals(1, center.dialogs.value.size)
        composeRule.onNodeWithText(string(R.string.camera_continue)).assertIsDisplayed()

        // Dismissing after recreation requests no permission launch — keeps
        // the test hermetic (no real system permission dialog is launched).
        val pending = center.dialogs.value.single()
        center.completeDialog(pending.id, actionId = pending.dismissAction!!.id)
        composeRule.waitUntil(timeoutMillis = 10_000) { center.dialogs.value.isEmpty() }
        assertFalse(viewModel.state.value.permissionLaunchRequested)
    }
}
