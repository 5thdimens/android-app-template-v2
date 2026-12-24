package com.template.core.camera

import android.content.Context
import android.view.Surface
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
import com.template.domain.camera.model.LensFacing
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import java.io.File
import java.io.InputStream
import java.time.Instant
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Attached-controller regressions using the internal [CameraPlatform] fake
 * seam. These tests deliberately exercise a real bound fake identity and a
 * suspending file store; the older suite's never-attached captures cannot
 * reach any of these interleavings.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class AndroidCameraControllerConcurrencyTest {

    @Test
    fun attachDuringCreateTempFile_revalidatesBeforeRotationAndShoot() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = FakeCameraPlatform()
        val files = FakeControllerFileStore(context.cacheDir)
        val controller = newController(context, platform, files, testScheduler)
        val firstView = previewView(context)
        val secondView = previewView(context)
        val gate = SuspendGate()
        try {
            controller.attach(firstView, FakeLifecycleOwner())
            runCurrent()
            val firstBinding = platform.cameraProvider.bindings.single()
            files.createGate = gate

            val capture = async { controller.capture(CameraConfig()) }
            runCurrent()
            gate.started.await()

            // The old capture still owns bindMutex, but attach is intentionally
            // off-mutex and replaces the desired identity at this exact point.
            controller.attach(secondView, FakeLifecycleOwner())
            gate.release.complete(Unit)
            val result = capture.await()
            runCurrent()

            assertTrue("stale capture must fail, was $result", result is Result.Failure)
            assertEquals("ERR_CAMERA_NOT_BOUND", (result as Result.Failure).error.code)
            assertEquals("old owner must never takePicture", 0, firstBinding.takePictureCalls.get())
            assertTrue("rotation must not be read from either identity after invalidation", platform.rotationViews.isEmpty())
            assertEquals("stale capture must not be promoted", 0, files.promoteCalls.get())
            assertTrue("the newer attach still gets its own bind", platform.cameraProvider.bindings.any { it.view === secondView })
        } finally {
            gate.release.complete(Unit)
            controller.close()
        }
    }

    @Test
    fun attachDuringProviderAcquisition_revalidatesBeforeShoot() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = FakeCameraPlatform()
        val files = FakeControllerFileStore(context.cacheDir)
        val controller = newController(context, platform, files, testScheduler)
        val firstView = previewView(context)
        val secondView = previewView(context)
        val gate = SuspendGate()
        try {
            controller.attach(firstView, FakeLifecycleOwner())
            runCurrent()
            val firstBinding = platform.cameraProvider.bindings.single()
            platform.providerGate = gate

            // A lens change forces the capture through provider acquisition,
            // rather than taking the already-bound identity shortcut.
            val capture = async { controller.capture(CameraConfig(lensFacing = LensFacing.FRONT)) }
            runCurrent()
            gate.started.await()
            controller.attach(secondView, FakeLifecycleOwner())
            gate.release.complete(Unit)
            val result = capture.await()
            runCurrent()

            assertTrue("stale provider bind must not shoot, was $result", result is Result.Failure)
            assertEquals("ERR_CAMERA_NOT_BOUND", (result as Result.Failure).error.code)
            assertEquals(0, firstBinding.takePictureCalls.get())
            assertTrue(platform.rotationViews.isEmpty())
            assertTrue(platform.cameraProvider.bindings.any { it.view === secondView })
        } finally {
            gate.release.complete(Unit)
            controller.close()
        }
    }

    @Test
    fun attachDuringPromote_doesNotPublishOldIdentityOrConfig() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = FakeCameraPlatform()
        val files = FakeControllerFileStore(context.cacheDir)
        val controller = newController(context, platform, files, testScheduler)
        val firstView = previewView(context)
        val secondView = previewView(context)
        val desiredConfig = CameraConfig()
        val captureConfig = CameraConfig(lensFacing = LensFacing.FRONT)
        val gate = SuspendGate()
        try {
            platform.rotations[firstView] = Surface.ROTATION_90
            platform.rotations[secondView] = Surface.ROTATION_270
            controller.attach(firstView, FakeLifecycleOwner())
            runCurrent()
            files.promoteGate = gate

            val capture = async { controller.capture(captureConfig) }
            runCurrent()
            val firstBinding = platform.cameraProvider.bindings.last()
            firstBinding.takePictureStarted.await()
            firstBinding.succeed(0)
            runCurrent()
            gate.started.await()

            // The shot already linearized before this attach. Promotion may
            // finish, but the old one-shot identity/config must not publish.
            controller.attach(secondView, FakeLifecycleOwner())
            gate.release.complete(Unit)
            val result = capture.await()
            runCurrent()

            assertTrue("the already-taken capture may finish, was $result", result is Result.Success)
            assertEquals(1, firstBinding.takePictureCalls.get())
            assertEquals(Surface.ROTATION_90, firstBinding.targetRotation)
            assertTrue(platform.rotationViews.isNotEmpty())
            assertTrue(platform.rotationViews.all { it === firstView })
            assertTrue(platform.cameraProvider.bindings.any { it.view === secondView })
            assertEquals(CameraState.Bound(desiredConfig), controller.state.value)
        } finally {
            gate.release.complete(Unit)
            controller.close()
        }
    }

    @Test
    fun attachAfterShutter_stillReturnsThePhoto() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = FakeCameraPlatform()
        val files = FakeControllerFileStore(context.cacheDir)
        val controller = newController(context, platform, files, testScheduler)
        try {
            controller.attach(previewView(context), FakeLifecycleOwner())
            runCurrent()
            val binding = platform.cameraProvider.bindings.single()

            val capture = async { controller.capture(CameraConfig()) }
            runCurrent()
            binding.takePictureStarted.await()
            controller.attach(previewView(context), FakeLifecycleOwner())
            binding.succeed(0)
            val result = capture.await()

            assertTrue("a taken photo must be kept, was $result", result is Result.Success)
            assertEquals(1, files.promoteCalls.get())
        } finally {
            controller.close()
        }
    }

    @Test
    fun callerDeadlineDuringProvider_propagatesWithoutBindCleanupOrFailurePublication() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = FakeCameraPlatform()
        val files = FakeControllerFileStore(context.cacheDir)
        val controller = newController(context, platform, files, testScheduler)
        val view = previewView(context)
        val initialConfig = CameraConfig()
        val gate = SuspendGate()
        try {
            controller.attach(view, FakeLifecycleOwner())
            runCurrent()
            val initialBinding = platform.cameraProvider.bindings.single()
            platform.providerGate = gate

            val update = async {
                withTimeout(100) {
                    controller.updateConfig(CameraConfig(lensFacing = LensFacing.FRONT))
                }
            }
            runCurrent()
            gate.started.await()
            val thrown = captureThrowable { update.await() }

            assertTrue("caller deadline must propagate, was $thrown", thrown is TimeoutCancellationException)
            runCurrent()
            assertEquals("caller cancellation must not clear/rebind the old identity", 1, platform.cameraProvider.bindings.size)
            assertSame(initialBinding, platform.cameraProvider.bindings.single())
            assertEquals(CameraState.Bound(initialConfig), controller.state.value)
        } finally {
            gate.release.complete(Unit)
            controller.close()
        }
    }

    @Test
    fun callerDeadlineDuringCapture_propagatesWithoutExecutorReplacement() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = FakeCameraPlatform()
        val files = FakeControllerFileStore(context.cacheDir)
        val controller = newController(context, platform, files, testScheduler)
        val view = previewView(context)
        val config = CameraConfig()
        try {
            controller.attach(view, FakeLifecycleOwner())
            runCurrent()
            val binding = platform.cameraProvider.bindings.single()

            val capture = async {
                // The fake never completes this callback. The short deadline
                // belongs to the caller, not to the controller's 30s timeout.
                withTimeout(100) { controller.capture(config) }
            }
            runCurrent()
            binding.takePictureStarted.await()
            val thrown = captureThrowable { capture.await() }
            assertTrue("caller capture deadline must propagate, was $thrown", thrown is TimeoutCancellationException)
            runCurrent()

            assertEquals(CameraState.Bound(config), controller.state.value)
            assertEquals("caller deadline must not clear the binding", 1, platform.cameraProvider.bindings.size)
            val originalExecutor = binding.executors.single()

            // A subsequent capture proves both that busy was released and
            // that the original executor was not abandoned/replaced by the
            // caller's deadline. Complete the fake CameraX callback explicitly.
            val second = async { controller.capture(config) }
            runCurrent()
            assertEquals(2, binding.takePictureCalls.get())
            binding.succeed(1)
            val secondResult = withTimeout(1_000) { second.await() }
            assertTrue("second capture should succeed, was $secondResult", secondResult is Result.Success)
            assertSame("caller deadline replaced the capture executor", originalExecutor, binding.executors[1])
        } finally {
            controller.close()
        }
    }

    @Test
    fun callerDeadlineDuringCreateTempFile_propagatesWithoutShoot() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = FakeCameraPlatform()
        val files = FakeControllerFileStore(context.cacheDir)
        val controller = newController(context, platform, files, testScheduler)
        val view = previewView(context)
        val config = CameraConfig()
        val gate = SuspendGate()
        try {
            controller.attach(view, FakeLifecycleOwner())
            runCurrent()
            val binding = platform.cameraProvider.bindings.single()
            files.createGate = gate

            val capture = async { withTimeout(100) { controller.capture(config) } }
            runCurrent()
            gate.started.await()
            val thrown = captureThrowable { capture.await() }

            assertTrue("caller file-store deadline must propagate, was $thrown", thrown is TimeoutCancellationException)
            runCurrent()
            assertEquals(0, binding.takePictureCalls.get())
            assertEquals(CameraState.Bound(config), controller.state.value)
            assertEquals(1, platform.cameraProvider.bindings.size)
        } finally {
            gate.release.complete(Unit)
            controller.close()
        }
    }

    @Test
    fun callerCancellationWhenCreateTempFileReturns_stillDeletesTempRef() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = FakeCameraPlatform()
        val files = FakeControllerFileStore(context.cacheDir)
        val controller = newController(context, platform, files, testScheduler)
        val view = previewView(context)
        val config = CameraConfig()
        try {
            controller.attach(view, FakeLifecycleOwner())
            runCurrent()
            val binding = platform.cameraProvider.bindings.single()
            lateinit var capture: Deferred<AppResult<StoredFile>>
            files.onCreated = { capture.cancel() }
            capture = async { controller.capture(config) }
            runCurrent()

            val thrown = captureThrowable { capture.await() }
            runCurrent()

            assertTrue("cancellation must propagate, was $thrown", thrown is CancellationException)
            assertEquals(0, binding.takePictureCalls.get())
            assertEquals(
                "the temp file created before cancellation must be deleted",
                1,
                files.deletedRefs.size,
            )
            val deleted = files.deletedRefs.single()
            assertTrue("expected a temp capture ref, was $deleted", deleted.endsWith(".tmp"))
            assertTrue("temp file must be removed from disk", !File(deleted).exists())
        } finally {
            controller.close()
        }
    }

    @Test
    fun callerCancellationWhenPromoteReturns_stillDeletesPromotedAndTempRefs() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = FakeCameraPlatform()
        val files = FakeControllerFileStore(context.cacheDir)
        val controller = newController(context, platform, files, testScheduler)
        val view = previewView(context)
        val config = CameraConfig()
        try {
            controller.attach(view, FakeLifecycleOwner())
            runCurrent()
            val binding = platform.cameraProvider.bindings.single()
            lateinit var capture: Deferred<AppResult<StoredFile>>
            files.onPromoted = { capture.cancel() }
            capture = async { controller.capture(config) }
            runCurrent()
            binding.takePictureStarted.await()
            binding.succeed(0)

            val thrown = captureThrowable { capture.await() }
            runCurrent()

            assertTrue("cancellation must propagate, was $thrown", thrown is CancellationException)
            assertEquals(1, files.promoteCalls.get())
            assertTrue(
                "the promoted media file must be deleted when delivery is cancelled",
                files.deletedRefs.any { it.endsWith("media${File.separator}x.jpg") },
            )
            assertTrue(
                "the original temp capture must also be cleaned up",
                files.deletedRefs.any { it.endsWith(".tmp") },
            )
            assertTrue("no promoted file may survive cancellation", !File(context.cacheDir, "media/x.jpg").exists())
        } finally {
            controller.close()
        }
    }

    @Test
    fun callerCancellationDuringCapture_rebindsDesiredConfig() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = FakeCameraPlatform()
        val files = FakeControllerFileStore(context.cacheDir)
        val controller = newController(context, platform, files, testScheduler)
        val view = previewView(context)
        val desiredConfig = CameraConfig()
        val captureConfig = CameraConfig(lensFacing = LensFacing.FRONT)
        try {
            controller.attach(view, FakeLifecycleOwner())
            runCurrent()
            assertEquals(1, platform.cameraProvider.bindings.size)

            val capture = async {
                withTimeout(100) { controller.capture(captureConfig) }
            }
            runCurrent()
            val captureBinding = platform.cameraProvider.bindings.last()
            assertEquals(captureConfig, captureBinding.config)
            captureBinding.takePictureStarted.await()
            val thrown = captureThrowable { capture.await() }
            runCurrent()

            assertTrue("caller deadline must propagate, was $thrown", thrown is TimeoutCancellationException)
            assertEquals(
                "cancelled capture must restore the desired config via rebind",
                desiredConfig,
                platform.cameraProvider.bindings.last().config,
            )
            assertEquals(CameraState.Bound(desiredConfig), controller.state.value)
        } finally {
            controller.close()
        }
    }

    @Test
    fun ordinaryBindFailure_clearsStaleBindingAndAllowsNextCaptureToRebind() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = FakeCameraPlatform()
        val files = FakeControllerFileStore(context.cacheDir)
        val controller = newController(context, platform, files, testScheduler)
        val view = previewView(context)
        try {
            controller.attach(view, FakeLifecycleOwner())
            runCurrent()
            val initialBinding = platform.cameraProvider.bindings.single()
            platform.cameraProvider.nextBindFailure = IllegalStateException("bind failed")

            val failed = controller.updateConfig(CameraConfig(lensFacing = LensFacing.FRONT))
            assertTrue("bind failure must be returned, was $failed", failed is Result.Failure)
            assertEquals("ERR_CAMERA_BIND_FAILED", (failed as Result.Failure).error.code)
            assertTrue(controller.state.value is CameraState.Failed)

            val capture = async { controller.capture(CameraConfig()) }
            runCurrent()
            val rebound = platform.cameraProvider.bindings.last()
            assertNotSame("failed bind must not leave the stale binding reusable", initialBinding, rebound)
            assertEquals(2, platform.cameraProvider.bindings.size)
            rebound.takePictureStarted.await()
            rebound.succeed(0)
            val result = withTimeout(1_000) { capture.await() }

            assertTrue("next capture must rebind and succeed, was $result", result is Result.Success)
            assertEquals("the stale binding must never be used to shoot", 0, initialBinding.takePictureCalls.get())
            assertEquals(1, rebound.takePictureCalls.get())
        } finally {
            controller.close()
        }
    }

    @Test
    fun bindFailureWithCancellation_clearsBindingAndPublishesConsistentState() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = FakeCameraPlatform()
        val files = FakeControllerFileStore(context.cacheDir)
        val controller = newController(context, platform, files, testScheduler)
        val view = previewView(context)
        try {
            controller.attach(view, FakeLifecycleOwner())
            runCurrent()
            val initialBinding = platform.cameraProvider.bindings.single()
            lateinit var update: Job
            platform.cameraProvider.nextBindFailure = IllegalStateException("bind failed")
            platform.cameraProvider.beforeBindFailure = { update.cancel() }

            update = launch {
                controller.updateConfig(CameraConfig(lensFacing = LensFacing.FRONT))
            }
            runCurrent()
            update.join()
            runCurrent()

            assertTrue("caller cancellation must propagate", update.isCancelled)
            val state = controller.state.value
            assertTrue("state must not remain Bound after clearBinding, was $state", state is CameraState.Failed)
            assertEquals("ERR_CAMERA_BIND_FAILED", (state as CameraState.Failed).error.code)

            val capture = async { controller.capture(CameraConfig()) }
            runCurrent()
            val rebound = platform.cameraProvider.bindings.last()
            assertNotSame("cleared binding must rebound, not reuse dead use cases", initialBinding, rebound)
            rebound.takePictureStarted.await()
            rebound.succeed(0)
            val result = withTimeout(1_000) { capture.await() }
            assertTrue("capture must rebind and succeed, was $result", result is Result.Success)
            assertEquals(0, initialBinding.takePictureCalls.get())
        } finally {
            controller.close()
        }
    }

    @Test
    fun nestedFileStoreTimeout_isNotClaimedAsControllerTimeout() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = FakeCameraPlatform()
        val files = FakeControllerFileStore(context.cacheDir)
        val controller = newController(context, platform, files, testScheduler)
        val view = previewView(context)
        val config = CameraConfig()
        try {
            controller.attach(view, FakeLifecycleOwner())
            runCurrent()
            val binding = platform.cameraProvider.bindings.single()
            files.nestedTimeoutOnCreate = true

            val thrown = captureThrowable { controller.capture(config) }

            assertTrue("nested timeout must propagate, was $thrown", thrown is TimeoutCancellationException)
            assertEquals(0, binding.takePictureCalls.get())
            assertEquals(CameraState.Bound(config), controller.state.value)
        } finally {
            controller.close()
        }
    }

    @Test
    fun ownedProviderTimeout_remainsTypedBindFailure() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = FakeCameraPlatform()
        val files = FakeControllerFileStore(context.cacheDir)
        val controller = newController(
            context,
            platform,
            files,
            testScheduler,
            CameraControllerTimeouts(providerMs = 50),
        )
        val view = previewView(context)
        val gate = SuspendGate()
        try {
            controller.attach(view, FakeLifecycleOwner())
            runCurrent()
            platform.providerGate = gate

            val result = controller.updateConfig(CameraConfig(lensFacing = LensFacing.FRONT))

            assertTrue("owned provider timeout must remain a result, was $result", result is Result.Failure)
            assertEquals("ERR_CAMERA_BIND_FAILED", (result as Result.Failure).error.code)
            val state = controller.state.value
            assertTrue("owned provider timeout must publish bind failure, was $state", state is CameraState.Failed)
            assertEquals("ERR_CAMERA_BIND_FAILED", (state as CameraState.Failed).error.code)
        } finally {
            gate.release.complete(Unit)
            controller.close()
        }
    }

    @Test
    fun ownedCaptureTimeout_stillReplacesExecutorAndAllowsRebind() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = FakeCameraPlatform()
        val files = FakeControllerFileStore(context.cacheDir)
        val controller = newController(
            context,
            platform,
            files,
            testScheduler,
            CameraControllerTimeouts(captureMs = 50),
        )
        val view = previewView(context)
        val config = CameraConfig()
        try {
            controller.attach(view, FakeLifecycleOwner())
            runCurrent()
            val firstBinding = platform.cameraProvider.bindings.single()

            val result = controller.capture(config)
            assertTrue("owned capture timeout must remain a result, was $result", result is Result.Failure)
            assertEquals("ERR_CAMERA_CAPTURE_TIMEOUT", (result as Result.Failure).error.code)
            val originalExecutor = firstBinding.executors.single()
            runCurrent() // post-capture desired-config rebind

            val second = async { controller.capture(config) }
            runCurrent()
            val secondBinding = platform.cameraProvider.bindings.last { it.takePictureCalls.get() > 0 }
            val callbackIndex = secondBinding.takePictureCalls.get() - 1
            secondBinding.succeed(callbackIndex)
            val secondResult = withTimeout(1_000) { second.await() }

            assertTrue("capture after owned timeout should succeed, was $secondResult", secondResult is Result.Success)
            assertNotSame("owned timeout must replace the wedged executor", originalExecutor, secondBinding.executors[callbackIndex])
        } finally {
            controller.close()
        }
    }

    @Test
    fun closeDuringUpdateConfig_returnsClosedAndNeverPublishesNewBinding() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val platform = FakeCameraPlatform()
        val files = FakeControllerFileStore(context.cacheDir)
        val controller = newController(context, platform, files, testScheduler)
        val view = previewView(context)
        val gate = SuspendGate()
        try {
            controller.attach(view, FakeLifecycleOwner())
            runCurrent()
            assertEquals(1, platform.cameraProvider.bindings.size)
            platform.providerGate = gate

            val update = async { controller.updateConfig(CameraConfig(lensFacing = LensFacing.FRONT)) }
            runCurrent()
            gate.started.await()
            controller.close()
            gate.release.complete(Unit)
            val result = update.await()
            runCurrent()

            assertTrue("close must win the suspended update, was $result", result is Result.Failure)
            assertEquals("ERR_CAMERA_CLOSED", (result as Result.Failure).error.code)
            assertEquals(CameraState.Unbound, controller.state.value)
            assertEquals("closed update must not publish another binding", 1, platform.cameraProvider.bindings.size)
        } finally {
            gate.release.complete(Unit)
            controller.close()
        }
    }

    private fun newController(
        context: Context,
        platform: CameraPlatform,
        files: FileStorePort,
        scheduler: TestCoroutineScheduler,
        timeouts: CameraControllerTimeouts = CameraControllerTimeouts(),
    ) = AndroidCameraController(
        context,
        files,
        FakeDispatcherProvider(UnconfinedTestDispatcher(scheduler)),
        null,
        platform,
        timeouts,
    )

    private suspend fun captureThrowable(block: suspend () -> Any?): Throwable? = try {
        block()
        null
    } catch (t: Throwable) {
        t
    }
}

private class FakeDispatcherProvider(override val main: CoroutineDispatcher) : DispatcherProvider {
    override val io: CoroutineDispatcher = Dispatchers.IO
    override val default: CoroutineDispatcher = Dispatchers.Default
    override val unconfined: CoroutineDispatcher = Dispatchers.Unconfined
}

private class SuspendGate {
    val started = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
}

private class FakeLifecycleOwner : LifecycleOwner {
    override val lifecycle: Lifecycle = LifecycleRegistry(this)
}

private fun previewView(context: Context): PreviewView {
    var view: PreviewView? = null
    InstrumentationRegistry.getInstrumentation().runOnMainSync { view = PreviewView(context) }
    return checkNotNull(view)
}

private class FakeCameraPlatform : CameraPlatform {
    val cameraProvider = FakeCameraProvider()
    val rotationViews = Collections.synchronizedList(mutableListOf<PreviewView>())
    val rotations = IdentityHashMap<PreviewView, Int>()
    @Volatile
    var providerGate: SuspendGate? = null
    val readyUnbinds = AtomicInteger()

    override suspend fun provider(): CameraProvider {
        val gate = providerGate
        if (gate != null) {
            providerGate = null
            gate.started.complete(Unit)
            gate.release.await()
        }
        return cameraProvider
    }

    override fun unbindAllIfReady() {
        readyUnbinds.incrementAndGet()
    }

    override fun rotation(view: PreviewView): Int {
        rotationViews += view
        return rotations[view] ?: Surface.ROTATION_0
    }
}

private class FakeCameraProvider : CameraProvider {
    val bindings = Collections.synchronizedList(mutableListOf<FakeCameraBinding>())
    val unbindCalls = AtomicInteger()

    @Volatile
    var nextBindFailure: Throwable? = null

    @Volatile
    var beforeBindFailure: (() -> Unit)? = null

    override fun hasCamera(config: CameraConfig): Boolean = true

    override fun unbindAll() {
        unbindCalls.incrementAndGet()
    }

    override fun bind(
        view: PreviewView,
        owner: LifecycleOwner,
        config: CameraConfig,
    ): CameraBinding {
        nextBindFailure?.let { failure ->
            nextBindFailure = null
            beforeBindFailure?.also { beforeBindFailure = null }?.invoke()
            throw failure
        }
        return FakeCameraBinding(view, owner, config).also { bindings += it }
    }
}

private class FakeCameraBinding(
    val view: PreviewView,
    val owner: LifecycleOwner,
    val config: CameraConfig,
) : CameraBinding {
    private val callbacks = Collections.synchronizedList(mutableListOf<CameraBinding.Callback>())
    val executors = Collections.synchronizedList(mutableListOf<Executor>())
    val takePictureCalls = AtomicInteger()
    val takePictureStarted = CompletableDeferred<Unit>()
    val flashConfigs = Collections.synchronizedList(mutableListOf<CameraConfig>())

    @Volatile
    private var rotation: Int = Int.MIN_VALUE

    override var targetRotation: Int
        get() = rotation
        set(value) {
            rotation = value
        }

    override fun setFlashMode(config: CameraConfig) {
        flashConfigs += config
    }

    override fun takePicture(target: File, executor: Executor, callback: CameraBinding.Callback) {
        takePictureCalls.incrementAndGet()
        executors += executor
        callbacks += callback
        takePictureStarted.complete(Unit)
    }

    fun succeed(index: Int) {
        callbacks[index].onSuccess()
    }
}

/** Real-path file-store fake with independently gated create/promote calls. */
private class FakeControllerFileStore(private val rootDir: File) : FileStorePort {
    @Volatile
    var createGate: SuspendGate? = null
    @Volatile
    var onCreated: (() -> Unit)? = null
    @Volatile
    var nestedTimeoutOnCreate: Boolean = false
    @Volatile
    var promoteGate: SuspendGate? = null
    @Volatile
    var onPromoted: (() -> Unit)? = null
    val promoteCalls = AtomicInteger()
    val deletedRefs = Collections.synchronizedList(mutableListOf<String>())

    override suspend fun createTempFile(): AppResult<String> {
        if (nestedTimeoutOnCreate) {
            nestedTimeoutOnCreate = false
            withTimeout(1) { awaitCancellation() }
        }
        val gate = createGate
        if (gate != null) {
            createGate = null
            gate.started.complete(Unit)
            gate.release.await()
        }
        val file = File(rootDir, "tmp/capture_${UUID.randomUUID()}.tmp")
        file.parentFile?.mkdirs()
        check(file.createNewFile()) { "Cannot create fake temp capture" }
        onCreated?.invoke()
        return Result.Success(file.absolutePath)
    }

    override suspend fun promoteTempFile(tempRef: String, mimeType: String): AppResult<StoredFile> {
        val gate = promoteGate
        if (gate != null) {
            promoteGate = null
            gate.started.complete(Unit)
            gate.release.await()
        }
        promoteCalls.incrementAndGet()
        val promoted = File(rootDir, "media/x.jpg").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1))
        }
        onPromoted?.invoke()
        return Result.Success(StoredFile(promoted.absolutePath, mimeType, 1))
    }

    override suspend fun delete(ref: String): AppResult<Unit> {
        deletedRefs += ref
        File(ref).delete()
        return Result.Success(Unit)
    }

    override suspend fun saveImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> = Result.Success(StoredFile(File(rootDir, "media/x.jpg").absolutePath, mimeType ?: "image/jpeg", 1))

    override suspend fun saveSurveyImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> = saveImageStream(input, mimeType, maxBytes)

    override suspend fun openReadStream(ref: String): AppResult<InputStream> =
        throw UnsupportedOperationException("not used by this fake")

    override suspend fun saveStreamToTemp(input: InputStream, maxBytes: Long): AppResult<StoredBlob> =
        throw UnsupportedOperationException("not used by this fake")

    override suspend fun promoteTempBlob(tempRef: String, mimeType: String): AppResult<StoredBlob> =
        throw UnsupportedOperationException("not used by this fake")

    override suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit> = Result.Success(Unit)

    override suspend fun listMediaRefs(): AppResult<List<String>> = Result.Success(emptyList())
}
