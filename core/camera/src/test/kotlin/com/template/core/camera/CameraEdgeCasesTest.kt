package com.template.core.camera

import android.content.Context
import android.view.Surface
import androidx.camera.core.ImageCaptureException
import androidx.camera.view.PreviewView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.CameraState
import com.template.domain.camera.model.FlashMode
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class CameraEdgeCasesTest {

    @Test
    fun cameraStateError_inUse_publishesInUseFailedAndClearsDeadBinding() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = EdgeFakeCameraPlatform()
        val controller = newController(context, platform, testScheduler)
        try {
            val owner = TestOwner().apply { handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }
            controller.attach(previewView(context), owner)
            advanceUntilIdle()
            assertTrue(controller.state.value is CameraState.Bound)

            val firstBinding = platform.cameraProvider.bindings.single()
            firstBinding.emitStateError(
                androidx.camera.core.CameraState.ERROR_CAMERA_IN_USE,
                IllegalStateException("busy"),
            )
            advanceUntilIdle()

            val state = controller.state.value
            assertTrue("expected Failed, was $state", state is CameraState.Failed)
            assertEquals("ERR_CAMERA_IN_USE", (state as CameraState.Failed).error.code)
            assertTrue("state listener must be removed when binding cleared", firstBinding.removerInvocations.get() >= 1)

            // Retry after clearBinding must perform a FULL rebind (bound slot null),
            // never short-circuit on bound == config.
            val result = controller.updateConfig(CameraConfig())
            assertTrue("rebind after in-use failure should succeed, was $result", result is Result.Success)
            assertEquals(2, platform.cameraProvider.bindings.size)
            assertTrue(controller.state.value is CameraState.Bound)
        } finally {
            controller.close()
        }
    }

    @Test
    fun cameraStateError_disabled_mapsUnavailable_andRecoverableKeepsBound() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = EdgeFakeCameraPlatform()
        val controller = newController(context, platform, testScheduler)
        try {
            val owner = TestOwner().apply { handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }
            controller.attach(previewView(context), owner)
            advanceUntilIdle()
            val binding = platform.cameraProvider.bindings.single()

            // Code 3 is CameraX-recoverable: binding must stay Bound.
            binding.emitStateError(androidx.camera.core.CameraState.ERROR_OTHER_RECOVERABLE_ERROR)
            advanceUntilIdle()
            assertTrue(controller.state.value is CameraState.Bound)

            binding.emitStateError(androidx.camera.core.CameraState.ERROR_CAMERA_DISABLED)
            advanceUntilIdle()
            val state = controller.state.value
            assertTrue(state is CameraState.Failed)
            assertEquals("ERR_CAMERA_UNAVAILABLE", (state as CameraState.Failed).error.code)
        } finally {
            controller.close()
        }

        assertEquals("ERR_CAMERA_IN_USE", cameraStateFailureCode(1))
        assertEquals("ERR_CAMERA_IN_USE", cameraStateFailureCode(2))
        assertEquals("ERR_CAMERA_UNAVAILABLE", cameraStateFailureCode(5))
        assertEquals(null, cameraStateFailureCode(3))
        assertEquals("ERR_CAMERA_BIND_FAILED", cameraStateFailureCode(4))
        assertEquals("ERR_CAMERA_BIND_FAILED", cameraStateFailureCode(6))
        assertEquals("ERR_CAMERA_BIND_FAILED", cameraStateFailureCode(7))
        assertEquals("ERR_CAMERA_BIND_FAILED", cameraStateFailureCode(8))
    }

    @Test
    fun cameraStateError_fromOldBinding_neverOverwritesNewerAttach() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = EdgeFakeCameraPlatform()
        val controller = newController(context, platform, testScheduler)
        try {
            val owner = TestOwner().apply { handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }
            controller.attach(previewView(context), owner)
            advanceUntilIdle()
            val oldBinding = platform.cameraProvider.bindings.single()
            val staleListener = oldBinding.registeredListener

            controller.attach(previewView(context), owner)
            advanceUntilIdle()
            assertEquals(2, platform.cameraProvider.bindings.size)
            assertTrue(controller.state.value is CameraState.Bound)
            assertTrue("rebind must remove previous binding's listener", oldBinding.removerInvocations.get() >= 1)

            // Old camera's listener fires AFTER removal/rebind: must be a no-op.
            staleListener.invoke(androidx.camera.core.CameraState.ERROR_CAMERA_IN_USE, null)
            advanceUntilIdle()
            assertTrue("stale camera error must not clobber newer Bound state", controller.state.value is CameraState.Bound)
        } finally {
            controller.close()
        }
    }

    @Test
    fun attachWithAlreadyDestroyedOwner_neverBindsNorPublishesBound() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = EdgeFakeCameraPlatform()
        val controller = newController(context, platform, testScheduler)
        try {
            val owner = TestOwner().apply {
                handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
                handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            }
            assertEquals(Lifecycle.State.DESTROYED, owner.lifecycle.currentState)

            controller.attach(previewView(context), owner)
            advanceUntilIdle()

            assertEquals(0, platform.cameraProvider.bindings.size)
            assertEquals(CameraState.Unbound, controller.state.value)

            val result = controller.updateConfig(CameraConfig())
            assertTrue(result is Result.Failure)
            assertEquals("ERR_CAMERA_NOT_BOUND", (result as Result.Failure).error.code)
            assertEquals(CameraState.Unbound, controller.state.value)
            assertEquals(0, platform.cameraProvider.bindings.size)
        } finally {
            controller.close()
        }
    }

    @Test
    fun ownerBecomesDestroyedAfterBound_reapplyNeverClaimsSuccessOrBound() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = EdgeFakeCameraPlatform()
        val controller = newController(context, platform, testScheduler)
        try {
            val owner = TestOwner().apply { handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }
            controller.attach(previewView(context), owner)
            advanceUntilIdle()
            assertTrue(controller.state.value is CameraState.Bound)

            owner.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            val result = controller.updateConfig(CameraConfig(flashMode = FlashMode.ON))

            assertTrue("Success on destroyed owner is dishonest", result is Result.Failure)
            assertEquals(CameraState.Unbound, controller.state.value)
            assertEquals("must not call platform bind on DESTROYED owner", 1, platform.cameraProvider.bindings.size)
        } finally {
            controller.close()
        }
    }

    @Test
    fun flashSetterFailure_doesNotPoisonBoundSlotOrThrow() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = EdgeFakeCameraPlatform()
        val controller = newController(context, platform, testScheduler)
        try {
            val owner = TestOwner().apply { handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }
            controller.attach(previewView(context), owner)
            advanceUntilIdle()
            val binding = platform.cameraProvider.bindings.single()

            binding.flashThrowOnce = RuntimeException("flash HAL hiccup")
            val flashOn = CameraConfig(flashMode = FlashMode.ON)
            val first = controller.updateConfig(flashOn)

            assertTrue("failed flash setter must return Failure, not throw: $first", first is Result.Failure)
            assertEquals("flash setter should be called once", 1, binding.flashConfigs.size)
            assertEquals("failed flash must not be recorded as bound", CameraConfig(), arbiterBoundConfig(controller))

            // Retry the same flash config: must invoke setter again (not skipped by bound == config).
            val second = controller.updateConfig(flashOn)
            assertTrue("second flash update should succeed, was $second", second is Result.Success)
            assertEquals(2, binding.flashConfigs.size)
            assertEquals(flashOn, arbiterBoundConfig(controller))
            assertEquals("flash-only changes must not rebind", 1, platform.cameraProvider.bindings.size)
        } finally {
            controller.close()
        }
    }

    @Test
    fun errorDuringPromote_propagatesErrorAndDeletesTempFile() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = EdgeFakeCameraPlatform()
        val files = EdgeFakeFileStore(context)
        val controller = newController(context, platform, testScheduler, files)
        try {
            val owner = TestOwner().apply { handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }
            controller.attach(previewView(context), owner)
            advanceUntilIdle()
            val binding = platform.cameraProvider.bindings.single()
            val oom = AssertionError("simulated promote Error")
            files.promoteThrowable = oom

            val job = async {
                try {
                    controller.capture(CameraConfig()) as Any
                } catch (t: Throwable) {
                    t
                }
            }
            runCurrent()
            assertTrue("capture should have started takePicture", binding.takePictureCount.get() >= 1)
            val tempFile = binding.lastTarget!!
            binding.lastCallback!!.onSuccess()
            advanceUntilIdle()

            val thrown = job.await() as Throwable
            assertTrue("Error must propagate as Error, not Failure", thrown is AssertionError)
            assertEquals("simulated promote Error", thrown.message)
            assertTrue("original Error must be preserved (direct or coroutine recovery copy)", thrown === oom || thrown.cause === oom)
            assertFalse("temp file must be deleted even on Error", tempFile.exists())
            assertTrue(files.deletedRefs.contains(tempFile.absolutePath))
            assertTrue("controller must not stay Capturing after Error", controller.state.value is CameraState.Bound)
        } finally {
            controller.close()
        }
    }

    @Test
    fun nonCancellationExceptionFromPromote_cleansTempAndReturnsFailure() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = EdgeFakeCameraPlatform()
        val files = EdgeFakeFileStore(context)
        val controller = newController(context, platform, testScheduler, files)
        try {
            val owner = TestOwner().apply { handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }
            controller.attach(previewView(context), owner)
            advanceUntilIdle()
            val binding = platform.cameraProvider.bindings.single()
            files.promoteThrowable = IllegalStateException("unexpected store throw")

            val job = async { controller.capture(CameraConfig()) }
            runCurrent()
            assertTrue(binding.takePictureCount.get() >= 1)
            binding.lastCallback!!.onSuccess()
            advanceUntilIdle()

            val result = job.await()
            assertTrue(result is Result.Failure)
            assertTrue("temp file must be deleted on unexpected failure branch", files.deletedRefs.isNotEmpty())
            assertFalse(files.deletedRefs.isEmpty())
        } finally {
            controller.close()
        }
    }

    @Test
    fun captureWriteEnospc_mapsToStorageFullCode() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = EdgeFakeCameraPlatform()
        val files = EdgeFakeFileStore(context)
        val controller = newController(context, platform, testScheduler, files)
        try {
            val owner = TestOwner().apply { handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }
            controller.attach(previewView(context), owner)
            advanceUntilIdle()
            val binding = platform.cameraProvider.bindings.single()

            val job = async { controller.capture(CameraConfig()) }
            runCurrent()
            assertTrue(binding.takePictureCount.get() >= 1)
            val causeChain = ImageCaptureException(
                3, // ERROR_FILE_IO code value (controller maps by cause chain)
                "CameraX save failed",
                IOException("write failed", android.system.ErrnoException("ENOSPC", android.system.OsConstants.ENOSPC)),
            )
            binding.lastCallback!!.onError(causeChain)
            advanceUntilIdle()

            val result = job.await()
            assertTrue(result is Result.Failure)
            assertEquals(
                FileStorePort.ERR_STORAGE_FULL,
                (result as Result.Failure).error.code,
            )
        } finally {
            controller.close()
        }
    }

    private fun newController(
        context: Context,
        platform: EdgeFakeCameraPlatform,
        scheduler: TestCoroutineScheduler,
        files: FileStorePort = EdgeFakeFileStore(context),
    ) = AndroidCameraController(
        context,
        files,
        UnconfinedProvider(scheduler),
        null,
        platform,
    )

    private class UnconfinedProvider(scheduler: TestCoroutineScheduler) : DispatcherProvider {
        private val dispatcher = UnconfinedTestDispatcher(scheduler)
        override val main: CoroutineDispatcher = dispatcher
        override val io: CoroutineDispatcher = dispatcher
        override val default: CoroutineDispatcher = dispatcher
        override val unconfined: CoroutineDispatcher = dispatcher
    }

    private class TestOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle = registry
        fun handleLifecycleEvent(event: Lifecycle.Event) = registry.handleLifecycleEvent(event)
    }

    private fun previewView(context: Context): PreviewView {
        var view: PreviewView? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { view = PreviewView(context) }
        return checkNotNull(view)
    }

    private fun arbiterBoundConfig(controller: AndroidCameraController): CameraConfig? {
        val state = controller.state.value
        return (state as? CameraState.Bound)?.config
    }

    private class EdgeFakeCameraPlatform : CameraPlatform {
        val cameraProvider = EdgeFakeCameraProvider()
        override suspend fun provider(): CameraProvider = cameraProvider
        override fun unbindAllIfReady() = Unit
        override fun rotation(view: PreviewView): Int = Surface.ROTATION_0
    }

    private class EdgeFakeCameraProvider : CameraProvider {
        val bindings = mutableListOf<EdgeFakeCameraBinding>()
        override fun hasCamera(config: CameraConfig): Boolean = true
        override fun unbindAll() = Unit
        override fun bind(view: PreviewView, owner: LifecycleOwner, config: CameraConfig): CameraBinding =
            EdgeFakeCameraBinding().also { bindings += it }
    }

    private class EdgeFakeCameraBinding : CameraBinding {
        override var targetRotation: Int = 0
        val flashConfigs = mutableListOf<CameraConfig>()
        val takePictureCount = AtomicInteger(0)
        var lastTarget: File? = null
        var lastCallback: CameraBinding.Callback? = null
        var flashThrowOnce: Throwable? = null
        var registeredListener: (Int, Throwable?) -> Unit = { _, _ -> }
        val removerInvocations = AtomicInteger(0)
        private val removed = AtomicBoolean(false)

        override fun setFlashMode(config: CameraConfig) {
            flashConfigs += config
            flashThrowOnce?.let {
                flashThrowOnce = null
                throw it
            }
        }

        override fun takePicture(target: File, executor: Executor, callback: CameraBinding.Callback) {
            takePictureCount.incrementAndGet()
            lastTarget = target
            lastCallback = callback
        }

        override fun addStateErrorListener(
            listener: (code: Int, cause: Throwable?) -> Unit,
        ): () -> Unit {
            registeredListener = listener
            val once = AtomicBoolean(false)
            return {
                if (once.compareAndSet(false, true)) {
                    removed.set(true)
                    removerInvocations.incrementAndGet()
                }
            }
        }

        fun emitStateError(code: Int, cause: Throwable? = null) {
            registeredListener(code, cause)
        }
    }

    private class EdgeFakeFileStore(private val context: Context) : FileStorePort {
        val deletedRefs = mutableListOf<String>()
        @Volatile var promoteThrowable: Throwable? = null

        override suspend fun createTempFile(): AppResult<String> {
            val file = File(context.cacheDir, "edge_tmp_${UUID.randomUUID()}.tmp")
            file.writeBytes(byteArrayOf(1, 2, 3))
            return Result.Success(file.absolutePath)
        }

        override suspend fun promoteTempFile(tempRef: String, mimeType: String): AppResult<StoredFile> {
            promoteThrowable?.let { throw it }
            return Result.Success(StoredFile(ref = "private://media/x.jpg", mimeType = mimeType, sizeBytes = 3))
        }

        override suspend fun delete(ref: String): AppResult<Unit> {
            deletedRefs += ref
            File(ref).delete()
            return Result.Success(Unit)
        }

        override suspend fun saveImageStream(input: InputStream, mimeType: String?, maxBytes: Long): AppResult<StoredFile> =
            Result.Success(StoredFile("private://media/s.jpg", "image/jpeg", 1))
        override suspend fun saveSurveyImageStream(input: InputStream, mimeType: String?, maxBytes: Long): AppResult<StoredFile> =
            saveImageStream(input, mimeType, maxBytes)
        override suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit> = Result.Success(Unit)
        override suspend fun openReadStream(ref: String): AppResult<InputStream> =
            Result.Success(java.io.ByteArrayInputStream(byteArrayOf(1)))
        override suspend fun saveStreamToTemp(input: InputStream, maxBytes: Long): AppResult<StoredBlob> =
            throw UnsupportedOperationException()
        override suspend fun promoteTempBlob(tempRef: String, mimeType: String): AppResult<StoredBlob> =
            throw UnsupportedOperationException()
        override suspend fun listMediaRefs(): AppResult<List<String>> = Result.Success(emptyList())
    }
}
