package com.template.domain

import com.template.core.foundation.error.AppError
import com.template.core.foundation.log.Logger
import com.template.core.foundation.result.Result
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.port.CameraPreferencesPort
import com.template.domain.camera.usecase.CapturePhotoUseCase
import com.template.domain.camera.usecase.UpdateCameraConfigUseCase
import com.template.domain.media.model.MediaItem
import com.template.domain.media.model.MediaSource
import com.template.domain.media.model.StoredFile
import com.template.domain.media.usecase.DeleteMediaUseCase
import com.template.domain.media.usecase.ImportPickedImageUseCase
import com.template.domain.media.usecase.ObserveMediaByIdUseCase
import com.template.domain.media.usecase.ObserveMediaLibraryUseCase
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.usecase.EnsureCameraPermissionUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.time.Instant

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
    fun `capture with hanging prefs read fails typed instead of wedging`() = runTest {
        // A prefs flow that never emits (wedged DataStore read) must not
        // suspend the capture forever: the caller keys Back suppression off
        // the in-flight flag, so an unbounded first() traps the user on the
        // camera screen until process death.
        val camera = FakeCameraPort()
        val prefs = FakeCameraPreferencesPort().apply {
            configFlowOverride = flow { awaitCancellation() }
        }
        val useCase = CapturePhotoUseCase(camera, FakeMediaRepositoryPort(), prefs, FakeFileStorePort())

        val result = useCase(config = null)

        assertTrue(result is Result.Failure)
        assertEquals(
            "ERR_PREFS_CAMERA_READ_FAILED",
            (result as Result.Failure).error.code,
        )
        assertEquals(0, camera.captureCalls)
    }

    @Test
    fun `update config with hanging prefs read fails typed without applying`() = runTest {
        val camera = FakeCameraPort()
        val prefs = FakeCameraPreferencesPort().apply {
            configFlowOverride = flow { awaitCancellation() }
        }
        val useCase = UpdateCameraConfigUseCase(camera, prefs)

        val result = useCase(CameraConfig().flippedLens())

        assertTrue(result is Result.Failure)
        assertEquals(null, camera.lastConfig)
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
    fun `update config uncertain write failure rolls back late-committed config`() = runTest {
        val camera = FakeCameraPort()
        val uncertainFailure = Result.Failure(
            AppError.System(
                code = "ERR_PREFS_CAMERA_UPDATE_FAILED",
                message = "Saving camera prefs failed",
                subsystem = AppError.Subsystem.PERSISTENCE,
                metadata = mapOf(CameraPreferencesPort.METADATA_WRITE_UNCERTAIN to true),
            ),
        )
        val prefs = FakeCameraPreferencesPort().apply {
            persistBeforeFailure = true
            updateFailure = uncertainFailure
        }
        val useCase = UpdateCameraConfigUseCase(camera, prefs)

        val result = useCase(CameraConfig().flippedLens())

        assertTrue(result is Result.Failure)
        assertEquals("ERR_PREFS_CAMERA_UPDATE_FAILED", (result as Result.Failure).error.code)
        assertEquals(CameraConfig(), prefs.config.first())
        assertEquals(CameraConfig(), camera.lastConfig)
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
    fun `registration throwable deletes file and returns typed failure`() = runTest {
        val repo = FakeMediaRepositoryPort().apply {
            registerThrowable = IOException("db exploded")
        }
        val files = FakeFileStorePort()
        val useCase = CapturePhotoUseCase(FakeCameraPort(), repo, FakeCameraPreferencesPort(), files)

        val result = useCase(CameraConfig())

        assertTrue(result is Result.Failure)
        assertEquals(
            "ERR_MEDIA_REGISTER_CAPTURE_FAILED",
            (result as Result.Failure).error.code,
        )
        assertEquals(listOf("private://media/1.jpg"), files.deletedRefs)
        assertEquals(0, repo.items.size)
    }

    @Test
    fun `registration failure preserves original error code and key`() = runTest {
        val original = AppError.Business(
            code = "ERR_CUSTOM_REGISTER",
            message = "constraint",
            userFacingKey = "media_error_not_found",
        )
        val repo = FakeMediaRepositoryPort().apply { registerResult = Result.Failure(original) }
        val files = FakeFileStorePort()
        val useCase = CapturePhotoUseCase(FakeCameraPort(), repo, FakeCameraPreferencesPort(), files)

        val result = useCase(CameraConfig())

        val error = (result as Result.Failure).error
        assertEquals("ERR_CUSTOM_REGISTER", error.code)
        assertEquals("media_error_not_found", (error as AppError.Business).userFacingKey)
        assertEquals(listOf("private://media/1.jpg"), files.deletedRefs)
    }

    @Test
    fun `cleanup delete throwing does not mask original registration failure`() = runTest {
        val repo = FakeMediaRepositoryPort().apply {
            registerResult = Result.Failure(
                AppError.System(
                    code = "ERR_MEDIA_DB_FAILED",
                    message = "db down",
                    subsystem = AppError.Subsystem.MEDIA,
                ),
            )
        }
        val files = FakeFileStorePort().apply { deleteThrowable = IOException("fs stuck") }
        val useCase = CapturePhotoUseCase(FakeCameraPort(), repo, FakeCameraPreferencesPort(), files)

        val result = useCase(CameraConfig())

        // No exception escapes; the original failure is returned unchanged.
        val error = (result as Result.Failure).error
        assertEquals("ERR_MEDIA_DB_FAILED", error.code)
        assertEquals(listOf("private://media/1.jpg"), files.deletedRefs)
    }

    @Test
    fun `camera capture throwable becomes typed failure without registering`() = runTest {
        val camera = FakeCameraPort().apply { captureThrowable = IOException("hal died") }
        val repo = FakeMediaRepositoryPort()
        val useCase = CapturePhotoUseCase(camera, repo, FakeCameraPreferencesPort(), FakeFileStorePort())

        val result = useCase(CameraConfig())

        assertTrue(result is Result.Failure)
        assertEquals("ERR_CAMERA_CAPTURE_FAILED", (result as Result.Failure).error.code)
        assertEquals(0, repo.items.size)
    }

    @Test
    fun `prune throwable after successful registration still succeeds and passes sacred id`() = runTest {
        val repo = FakeMediaRepositoryPort().apply { pruneThrowable = IOException("prune boom") }
        val useCase = CapturePhotoUseCase(
            FakeCameraPort(), repo, FakeCameraPreferencesPort(), FakeFileStorePort(),
        )

        val result = useCase(CameraConfig())

        val item = (result as Result.Success).value
        assertEquals(1, repo.items.size)
        assertEquals(item.id, repo.lastPruneSacredId)
    }

    @Test
    fun `apply config failure rolls back persisted config`() = runTest {
        val camera = FakeCameraPort().apply {
            updateFailure = Result.Failure(
                AppError.System(
                    code = "ERR_CAMERA_BIND_FAILED",
                    message = "bind boom",
                    subsystem = AppError.Subsystem.CAMERA,
                ),
            )
        }
        val prefs = FakeCameraPreferencesPort()
        val useCase = UpdateCameraConfigUseCase(camera, prefs)

        val result = useCase(CameraConfig().flippedLens())

        assertTrue(result is Result.Failure)
        // Persisted config rolled back to the previous value...
        assertEquals(CameraConfig(), prefs.config.first())
        // ...and the rollback re-applied it to the live camera.
        assertEquals(CameraConfig(), camera.lastConfig)
    }

    @Test
    fun `import accepts uppercase mime and contains repository throwables`() = runTest {
        val repo = FakeMediaRepositoryPort()
        val useCase = ImportPickedImageUseCase(repo)

        val ok = useCase(openStream = { ByteArrayInputStream(byteArrayOf(1)) }, mimeType = "IMAGE/PNG")
        assertTrue(ok is Result.Success)

        val failingRepo = FakeMediaRepositoryPort().apply {
            importThrowable = IOException("copy boom")
        }
        val failed = ImportPickedImageUseCase(failingRepo)(
            openStream = { ByteArrayInputStream(byteArrayOf(1)) },
            mimeType = "image/png",
        )
        assertTrue(failed is Result.Failure)
        assertEquals("ERR_MEDIA_IMPORT_FAILED", (failed as Result.Failure).error.code)
    }

    @Test
    fun `delete and observe throwables become typed failures`() = runTest {
        val repo = FakeMediaRepositoryPort().apply {
            deleteThrowable = IOException("locked")
            observeOverride = flow { throw IOException("db gone") }
        }

        val deleted = DeleteMediaUseCase(repo)("id-1")
        assertTrue(deleted is Result.Failure)
        assertEquals("ERR_MEDIA_DELETE_FAILED", (deleted as Result.Failure).error.code)

        val observed = ObserveMediaLibraryUseCase(repo)().first()
        assertTrue(observed is Result.Failure)
        assertEquals("ERR_MEDIA_OBSERVE_FAILED", (observed as Result.Failure).error.code)
    }

    @Test
    fun `observe by id emits item, null when gone, and contains throwables`() = runTest {
        val repo = FakeMediaRepositoryPort()
        val item = (repo.registerCaptured(
            StoredFile("private://media/1.jpg", "image/jpeg", sizeBytes = 10),
        ) as Result.Success).value

        val found = ObserveMediaByIdUseCase(repo)("id-1").first()
        assertEquals(item, (found as Result.Success).value)

        val gone = ObserveMediaByIdUseCase(repo)("missing").first()
        assertTrue(gone is Result.Success)
        assertEquals(null, (gone as Result.Success).value)

        repo.observeByIdThrowable = IOException("db gone")
        val failed = ObserveMediaByIdUseCase(repo)("id-1").first()
        assertTrue(failed is Result.Failure)
        assertEquals("ERR_MEDIA_OBSERVE_FAILED", (failed as Result.Failure).error.code)
    }

    @Test
    fun `permission observe retry budget resets after successful emission`() = runTest {
        // Regression: retryWhen's attempt counter never resets, so the 4th
        // lifetime failure would surface a terminal Failure. Here failures
        // are interspersed with successes (each retry re-emits then throws
        // once) — 5 successes must arrive with no Failure among them.
        val port = FakePermissionPort().apply {
            observeFlowOverride = flow {
                emit(PermissionState.Granted)
                throw IOException("transient")
            }
        }
        val useCase = EnsureCameraPermissionUseCase(port)

        val results = useCase.observe().take(5).toList()

        assertEquals(5, results.size)
        assertTrue(results.all { it is Result.Success })
    }

    @Test
    fun `update config cancellation during apply rolls back persisted config`() = runTest {
        // Regression: cancellation in the apply phase used to propagate
        // WITHOUT rollback, leaving persisted != live config.
        val camera = FakeCameraPort().apply {
            updateThrowable = CancellationException("cancelled during apply")
        }
        val prefs = FakeCameraPreferencesPort()
        val useCase = UpdateCameraConfigUseCase(camera, prefs)

        var propagated = false
        try {
            useCase(CameraConfig().flippedLens())
        } catch (t: CancellationException) {
            propagated = true
        }

        assertTrue(propagated)
        // Persisted config restored to the previous value by the rollback.
        assertEquals(CameraConfig(), prefs.config.first())
    }

    @Test
    fun `update config apply failure still reapplies camera when persist rollback throws`() = runTest {
        val camera = FakeCameraPort().apply {
            updateFailure = Result.Failure(
                AppError.System(
                    code = "ERR_CAMERA_CONFIG_APPLY_FAILED",
                    message = "apply failed",
                    subsystem = AppError.Subsystem.CAMERA,
                ),
            )
        }
        val delegate = FakeCameraPreferencesPort()
        var updateCalls = 0
        val prefs = object : CameraPreferencesPort by delegate {
            override suspend fun updateConfig(config: CameraConfig): Result<Unit> {
                updateCalls++
                if (updateCalls == 2) {
                    throw IOException("rollback persist exploded")
                }
                return delegate.updateConfig(config)
            }
        }
        val useCase = UpdateCameraConfigUseCase(camera, prefs)

        val result = useCase(CameraConfig().flippedLens())

        assertTrue(result is Result.Failure)
        assertEquals("ERR_CAMERA_CONFIG_APPLY_FAILED", (result as Result.Failure).error.code)
        assertEquals(2, updateCalls)
        assertEquals("live camera rollback must not be skipped", CameraConfig(), camera.lastConfig)
    }

    @Test
    fun `update config error during apply rolls back and propagates`() = runTest {
        val camera = FakeCameraPort().apply {
            updateThrowable = AssertionError("simulated Error")
        }
        val prefs = FakeCameraPreferencesPort()
        val useCase = UpdateCameraConfigUseCase(camera, prefs)

        var propagated = false
        try {
            useCase(CameraConfig().flippedLens())
        } catch (t: AssertionError) {
            propagated = true
        }

        assertTrue(propagated)
        assertEquals(CameraConfig(), prefs.config.first())
    }

    @Test
    fun `update config cancellation during persist rolls back committed config`() = runTest {
        val camera = FakeCameraPort()
        val prefs = FakeCameraPreferencesPort().apply {
            persistBeforeThrow = true
            updateThrowable = CancellationException("cancelled after persist")
        }
        val useCase = UpdateCameraConfigUseCase(camera, prefs)

        var propagated = false
        try {
            useCase(CameraConfig().flippedLens())
        } catch (t: CancellationException) {
            propagated = true
        }

        assertTrue(propagated)
        assertEquals(CameraConfig(), prefs.config.first())
        assertEquals(CameraConfig(), camera.lastConfig)
    }

    @Test
    fun `update config error during persist rolls back committed config`() = runTest {
        val camera = FakeCameraPort()
        val prefs = FakeCameraPreferencesPort().apply {
            persistBeforeThrow = true
            updateThrowable = AssertionError("error after persist")
        }
        val useCase = UpdateCameraConfigUseCase(camera, prefs)

        var propagated = false
        try {
            useCase(CameraConfig().flippedLens())
        } catch (t: AssertionError) {
            propagated = true
        }

        assertTrue(propagated)
        assertEquals(CameraConfig(), prefs.config.first())
        assertEquals(CameraConfig(), camera.lastConfig)
    }

    @Test
    fun `update config exception during persist rolls back and returns typed failure`() = runTest {
        val camera = FakeCameraPort()
        val prefs = FakeCameraPreferencesPort().apply {
            persistBeforeThrow = true
            updateThrowable = IOException("persist acknowledgement failed")
        }
        val useCase = UpdateCameraConfigUseCase(camera, prefs)

        val result = useCase(CameraConfig().flippedLens())

        assertTrue(result is Result.Failure)
        assertEquals("ERR_PREFS_CAMERA_UPDATE_FAILED", (result as Result.Failure).error.code)
        assertEquals(CameraConfig(), prefs.config.first())
        assertEquals(CameraConfig(), camera.lastConfig)
    }

    @Test
    fun `capture registration error deletes promoted file and propagates`() = runTest {
        val camera = FakeCameraPort()
        val repo = FakeMediaRepositoryPort().apply {
            registerThrowable = AssertionError("simulated Error")
        }
        val files = FakeFileStorePort()
        val useCase = CapturePhotoUseCase(camera, repo, FakeCameraPreferencesPort(), files)

        var propagated = false
        try {
            useCase(CameraConfig())
        } catch (t: AssertionError) {
            propagated = true
        }

        assertTrue(propagated)
        assertEquals(listOf("private://media/1.jpg"), files.deletedRefs)
    }

    @Test
    fun `media models enforce strict invariants`() {
        val now = Instant.EPOCH
        fun item(mime: String = "image/jpeg", size: Long = 1, w: Int? = 1, h: Int? = 1, id: String = "x", at: Instant = now) =
            MediaItem(id, "ref", mime, w, h, size, at, MediaSource.CAMERA)

        // Case-insensitive well-formed MIME is accepted (OEM pickers).
        item(mime = "IMAGE/JPEG")
        item(mime = " image/heic ")
        // Bare prefix, junk subtype, non-image: rejected.
        assertThrows(IllegalArgumentException::class.java) { item(mime = "image/") }
        assertThrows(IllegalArgumentException::class.java) { item(mime = "image/jpe g") }
        assertThrows(IllegalArgumentException::class.java) { item(mime = "video/mp4") }
        // Zero size, unpaired dims, padded id, pre-epoch date: rejected.
        assertThrows(IllegalArgumentException::class.java) { item(size = 0) }
        assertThrows(IllegalArgumentException::class.java) { item(w = 1, h = null) }
        assertThrows(IllegalArgumentException::class.java) { item(id = " x") }
        assertThrows(IllegalArgumentException::class.java) { item(at = Instant.ofEpochMilli(-1)) }
        // StoredFile shares the strict rules.
        StoredFile(ref = "r", mimeType = "IMAGE/PNG", sizeBytes = 1)
        assertThrows(IllegalArgumentException::class.java) {
            StoredFile(ref = "r", mimeType = "image/", sizeBytes = 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            StoredFile(ref = "r", mimeType = "image/png", sizeBytes = 0)
        }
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

    @Test
    fun `capture prune spurious cancellation exception does not discard registered photo`() = runTest {
        val repo = FakeMediaRepositoryPort().apply {
            pruneThrowable = CancellationException("port-internal timeout")
        }
        val useCase = CapturePhotoUseCase(
            FakeCameraPort(),
            repo,
            FakeCameraPreferencesPort(),
            FakeFileStorePort(),
        )

        val result = useCase(CameraConfig())

        assertTrue("registered capture must survive spurious prune CE, was $result", result is Result.Success)
        assertEquals(1, repo.items.size)
    }

    @Test
    fun `import prune spurious cancellation exception does not discard imported photo`() = runTest {
        val repo = FakeMediaRepositoryPort().apply {
            pruneThrowable = CancellationException("port-internal timeout")
        }
        val useCase = ImportPickedImageUseCase(repo)

        val result = useCase(openStream = { ByteArrayInputStream(byteArrayOf(1, 2, 3)) }, mimeType = "image/jpeg")

        assertTrue("registered import must survive spurious prune CE, was $result", result is Result.Success)
        assertEquals(1, repo.items.size)
    }

    @Test
    fun `prune cancellation exception still propagates when caller job is really cancelled`() = runTest {
        val baseRepo = FakeMediaRepositoryPort()
        val cancellingRepo = object : com.template.domain.media.port.MediaRepositoryPort by baseRepo {
            override suspend fun pruneLibrary(
                maxBytes: Long,
                maxCount: Int,
                sacredId: String?,
            ): com.template.core.foundation.result.AppResult<Unit> {
                kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]?.cancel()
                throw CancellationException("caller cancelled")
            }
        }
        val captureUseCase = CapturePhotoUseCase(
            FakeCameraPort(),
            cancellingRepo,
            FakeCameraPreferencesPort(),
            FakeFileStorePort(),
        )
        val importUseCase = ImportPickedImageUseCase(cancellingRepo)

        val captureJob = this.async {
            captureUseCase(CameraConfig())
        }
        try {
            captureJob.await()
            org.junit.Assert.fail("capture must propagate real cancellation")
        } catch (_: CancellationException) {
            assertTrue(captureJob.isCancelled)
        }

        val importJob = this.async {
            importUseCase({ ByteArrayInputStream(byteArrayOf(1)) }, "image/jpeg")
        }
        try {
            importJob.await()
            org.junit.Assert.fail("import must propagate real cancellation")
        } catch (_: CancellationException) {
            assertTrue(importJob.isCancelled)
        }
    }

    @Test
    fun `re-applying identical persisted camera config on apply failure does not bind twice`() = runTest {
        val camera = FakeCameraPort().apply {
            updateFailure = Result.Failure(
                AppError.System(
                    code = "ERR_CAMERA_BIND_FAILED",
                    message = "bind failed",
                    subsystem = AppError.Subsystem.CAMERA,
                ),
            )
        }
        val prefs = FakeCameraPreferencesPort()
        val useCase = UpdateCameraConfigUseCase(camera, prefs)

        val result = useCase(CameraConfig())

        assertTrue(result is Result.Failure)
        assertEquals("identical retry must not trigger a second rollback bind", 1, camera.updateCalls)
    }

    @Test
    fun `changed camera config failing apply still rolls back prefs and live camera`() = runTest {
        val camera = FakeCameraPort().apply {
            updateFailure = Result.Failure(
                AppError.System(
                    code = "ERR_CAMERA_BIND_FAILED",
                    message = "bind failed",
                    subsystem = AppError.Subsystem.CAMERA,
                ),
            )
        }
        val prefs = FakeCameraPreferencesPort()
        val useCase = UpdateCameraConfigUseCase(camera, prefs)
        val changed = CameraConfig(lensFacing = com.template.domain.camera.model.LensFacing.FRONT)

        val result = useCase(changed)

        assertTrue(result is Result.Failure)
        assertEquals("apply + rollback apply", 2, camera.updateCalls)
        assertEquals(CameraConfig(), prefs.config.first())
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
