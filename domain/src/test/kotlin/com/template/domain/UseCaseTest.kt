package com.template.domain

import com.template.core.foundation.error.AppError
import com.template.core.foundation.log.Logger
import com.template.core.foundation.result.Result
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.usecase.CapturePhotoUseCase
import com.template.domain.camera.usecase.UpdateCameraConfigUseCase
import com.template.domain.media.model.MediaSource
import com.template.domain.media.model.StoredFile
import com.template.domain.media.usecase.ImportPickedImageUseCase
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.usecase.EnsureCameraPermissionUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class UseCaseTest {

    @Test
    fun `capture registers photo and prunes library`() = runTest {
        val camera = FakeCameraPort()
        val repo = FakeMediaRepositoryPort()
        val useCase = CapturePhotoUseCase(camera, repo, FakeCameraPreferencesPort(), FakeFileStorePort())

        val result = useCase(CameraConfig())

        val item = (result as Result.Success).value
        assertEquals(MediaSource.CAMERA, item.source)
        assertEquals(1, repo.items.size)
        assertEquals(1, repo.pruneCalls)
    }

    @Test
    fun `capture failure propagates without registering`() = runTest {
        val camera = FakeCameraPort().apply {
            captureResult = Result.Failure(
                AppError.System(
                    code = "ERR_CAMERA_CAPTURE_FAILED",
                    message = "boom",
                    subsystem = AppError.Subsystem.CAMERA,
                ),
            )
        }
        val repo = FakeMediaRepositoryPort()
        val useCase = CapturePhotoUseCase(camera, repo, FakeCameraPreferencesPort(), FakeFileStorePort())

        val result = useCase(CameraConfig())

        assertTrue(result is Result.Failure)
        assertEquals(0, repo.items.size)
        assertEquals(0, repo.pruneCalls)
    }

    @Test
    fun `registration failure deletes orphaned private file`() = runTest {
        val camera = FakeCameraPort()
        val repo = FakeMediaRepositoryPort().apply {
            registerResult = Result.Failure(
                AppError.System(
                    code = "ERR_MEDIA_REGISTER_CAPTURE_FAILED",
                    message = "db down",
                    subsystem = AppError.Subsystem.MEDIA,
                ),
            )
        }
        val files = FakeFileStorePort()
        val useCase = CapturePhotoUseCase(camera, repo, FakeCameraPreferencesPort(), files)

        val result = useCase(CameraConfig())

        assertTrue(result is Result.Failure)
        assertEquals(listOf("private://media/1.jpg"), files.deletedRefs)
    }

    @Test
    fun `import rejects non-image mime before touching repository`() = runTest {
        val repo = FakeMediaRepositoryPort()
        val useCase = ImportPickedImageUseCase(repo)

        val result = useCase(openStream = { ByteArrayInputStream(byteArrayOf(1)) }, mimeType = "video/mp4")

        assertTrue(result is Result.Failure)
        assertEquals("ERR_MEDIA_UNSUPPORTED_TYPE", (result as Result.Failure).error.code)
        assertEquals(0, repo.items.size)
    }

    @Test
    fun `import registers picked image and prunes`() = runTest {
        val repo = FakeMediaRepositoryPort()
        val useCase = ImportPickedImageUseCase(repo)

        val result = useCase(openStream = { ByteArrayInputStream(byteArrayOf(1, 2)) }, mimeType = "image/png")

        val item = (result as Result.Success).value
        assertEquals(MediaSource.PICKED, item.source)
        assertEquals(1, repo.pruneCalls)
    }

    @Test
    fun `permission use case reads and observes status`() = runTest {
        val port = FakePermissionPort()
        val useCase = EnsureCameraPermissionUseCase(port)

        assertEquals(PermissionState.NotDetermined, (useCase() as Result.Success).value)
        port.set(PermissionState.Denied(canAskAgain = false))
        assertEquals(PermissionState.Denied(false), (useCase() as Result.Success).value)
        assertEquals(PermissionState.Denied(false), (useCase.observe().first() as Result.Success).value)
    }

    @Test
    fun `update config persists then applies`() = runTest {
        val camera = FakeCameraPort()
        val prefs = FakeCameraPreferencesPort()
        val useCase = UpdateCameraConfigUseCase(camera, prefs)

        val config = CameraConfig().flippedLens().cycledFlash()
        val result = useCase(config)

        assertTrue(result is Result.Success)
        assertEquals(config, camera.lastConfig)
        assertEquals(config, prefs.config.first())
    }

    @Test
    fun `persist failure leaves live camera untouched`() = runTest {
        val camera = FakeCameraPort()
        val prefs = FakeCameraPreferencesPort().apply {
            updateFailure = Result.Failure(
                AppError.System(
                    code = "ERR_PREFS_CAMERA_UPDATE_FAILED",
                    message = "disk full",
                    subsystem = AppError.Subsystem.PERSISTENCE,
                ),
            )
        }
        val useCase = UpdateCameraConfigUseCase(camera, prefs)

        val result = useCase(CameraConfig().flippedLens())

        assertTrue(result is Result.Failure)
        assertEquals(null, camera.lastConfig)
    }

    @Test
    fun `registration cancellation deletes promoted file and propagates`() = runTest {
        val camera = FakeCameraPort()
        val repo = FakeMediaRepositoryPort().apply {
            registerThrowable = CancellationException("cancelled")
        }
        val files = FakeFileStorePort()
        val useCase = CapturePhotoUseCase(camera, repo, FakeCameraPreferencesPort(), files)

        var propagated = false
        try {
            useCase(CameraConfig())
        } catch (t: CancellationException) {
            propagated = true
        }
        assertTrue(propagated)
        assertEquals(listOf("private://media/1.jpg"), files.deletedRefs)
    }

    @Test
    fun `permission observe failure surfaces as failure not exception`() = runTest {
        val port = FakePermissionPort().apply {
            observeFlowOverride = flow { throw IOException("prefs locked") }
        }
        val useCase = EnsureCameraPermissionUseCase(port)

        // runTest would fail on an uncaught exception escaping first();
        // a Failure result proves the catch mapped it.
        val result = useCase.observe().first()
        assertTrue(result is Result.Failure)
        assertEquals(
            "ERR_PERMISSION_OBSERVE_FAILED",
            (result as Result.Failure).error.code,
        )
    }

    @Test
    fun `capture prune failure is logged but capture still succeeds`() = runTest {
        val camera = FakeCameraPort()
        val repo = FakeMediaRepositoryPort().apply {
            pruneResult = Result.Failure(
                AppError.System(
                    code = "ERR_MEDIA_DB_FAILED",
                    message = "db down",
                    subsystem = AppError.Subsystem.MEDIA,
                ),
            )
        }
        val logger = RecordingLogger()
        val useCase = CapturePhotoUseCase(
            camera, repo, FakeCameraPreferencesPort(), FakeFileStorePort(), logger,
        )

        val result = useCase(CameraConfig())

        assertTrue(result is Result.Success)
        assertEquals(1, repo.items.size)
        assertEquals(1, logger.warns.size)
        assertTrue(logger.warns.single().contains("ERR_MEDIA_DB_FAILED"))
    }

    @Test
    fun `stored file rejects non-positive dimensions`() {
        assertThrows(IllegalArgumentException::class.java) {
            StoredFile(ref = "x", mimeType = "image/jpeg", sizeBytes = 1, widthPx = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            StoredFile(ref = "x", mimeType = "image/jpeg", sizeBytes = 1, heightPx = -3)
        }
    }
}

private class RecordingLogger : Logger {
    val warns = mutableListOf<String>()

    override fun verbose(tag: String, message: String, throwable: Throwable?) = Unit
    override fun debug(tag: String, message: String, throwable: Throwable?) = Unit
    override fun info(tag: String, message: String, throwable: Throwable?) = Unit
    override fun warn(tag: String, message: String, throwable: Throwable?) {
        warns += "$tag: $message"
    }

    override fun error(tag: String, message: String, throwable: Throwable?) = Unit
}
