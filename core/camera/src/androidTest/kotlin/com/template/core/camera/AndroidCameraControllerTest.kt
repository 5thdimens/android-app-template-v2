package com.template.core.camera

import androidx.camera.view.PreviewView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.CameraState
import com.template.domain.media.model.StoredFile
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.port.FileStorePort
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.InputStream
import java.time.Instant

private class FakeFileStore : FileStorePort {
    override suspend fun saveImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> = Result.Success(
        StoredFile("private://media/x.jpg", mimeType ?: "image/jpeg", 1),
    )

    override suspend fun saveSurveyImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> = saveImageStream(input, mimeType, maxBytes)

    override suspend fun createTempFile(): AppResult<String> = Result.Success("private://tmp/x")
    override suspend fun promoteTempFile(tempRef: String, mimeType: String): AppResult<StoredFile> =
        Result.Success(StoredFile("private://media/x.jpg", mimeType, 1))
    override suspend fun delete(ref: String): AppResult<Unit> = Result.Success(Unit)
    override suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit> = Result.Success(Unit)
    // Remote blob APIs are unused by this fake's suites; fail loudly if hit.
    override suspend fun openReadStream(ref: String): AppResult<InputStream> =
        throw UnsupportedOperationException("openReadStream not in this fake")

    override suspend fun saveStreamToTemp(input: InputStream, maxBytes: Long): AppResult<StoredBlob> =
        throw UnsupportedOperationException("saveStreamToTemp not in this fake")

    override suspend fun promoteTempBlob(tempRef: String, mimeType: String): AppResult<StoredBlob> =
        throw UnsupportedOperationException("promoteTempBlob not in this fake")

    override suspend fun listMediaRefs(): AppResult<List<String>> = Result.Success(emptyList())
}

@RunWith(AndroidJUnit4::class)
class AndroidCameraControllerTest {

    @Test
    fun close_is_idempotent_and_capture_after_close_fails_closed() = runTest {
        val controller = AndroidCameraController(
            ApplicationProvider.getApplicationContext(),
            FakeFileStore(),
        )
        try {
            controller.close()
            controller.close() // second close must be a harmless no-op

            val result = controller.capture(CameraConfig())
            assertTrue(result is Result.Failure)
            assertEquals("ERR_CAMERA_CLOSED", (result as Result.Failure).error.code)
        } finally {
            controller.close()
        }
    }

    @Test
    fun close_is_terminal_attach_and_updateConfig_do_not_resurrect() = runTest {
        // Regression: close() used to leave attach/updateConfig functional
        // (updateConfig on the caller's scope re-bound a "closed" camera).
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val controller = AndroidCameraController(context, FakeFileStore())
        try {
            controller.close()

            val updated = controller.updateConfig(CameraConfig())
            assertTrue(updated is Result.Failure)
            assertEquals("ERR_CAMERA_CLOSED", (updated as Result.Failure).error.code)

            val owner = object : LifecycleOwner {
                override val lifecycle: Lifecycle = LifecycleRegistry(this)
            }
            // PreviewView construction is main-thread-only (CameraX check).
            var previewView: PreviewView? = null
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .runOnMainSync { previewView = PreviewView(context) }
            controller.attach(checkNotNull(previewView), owner)
            assertEquals(CameraState.Unbound, controller.state.value)
        } finally {
            controller.close()
        }
    }
}
