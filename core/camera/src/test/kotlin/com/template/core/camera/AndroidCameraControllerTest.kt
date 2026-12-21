package com.template.core.camera

import androidx.camera.view.PreviewView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.CameraState
import com.template.domain.media.model.StoredFile
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.port.FileStorePort
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.InputStream
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext

/**
 * [FileStorePort] fake whose refs are real writable absolute paths, per the
 * port contract: the controller resolves the temp ref from [createTempFile]
 * as a `java.io.File` to write the capture into, so a non-path ref (e.g. a
 * `private://` URI) would break it.
 */
private class FakeFileStore(private val rootDir: File) : FileStorePort {
    private fun ref(name: String): String = File(rootDir, name).absolutePath

    override suspend fun saveImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> = Result.Success(
        StoredFile(ref("media/x.jpg"), mimeType ?: "image/jpeg", 1),
    )

    override suspend fun saveSurveyImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> = saveImageStream(input, mimeType, maxBytes)

    override suspend fun createTempFile(): AppResult<String> = try {
        val file = File(rootDir, "tmp/capture_${UUID.randomUUID()}.tmp")
        file.parentFile?.mkdirs()
        check(file.createNewFile()) { "Cannot create temp capture file" }
        Result.Success(file.absolutePath)
    } catch (t: Exception) {
        Result.Failure(
            AppError.System(
                code = "ERR_FILE_IO_FAILED",
                message = t.javaClass.simpleName,
                subsystem = AppError.Subsystem.FILES,
                cause = t,
            ),
        )
    }

    override suspend fun promoteTempFile(tempRef: String, mimeType: String): AppResult<StoredFile> =
        Result.Success(StoredFile(ref("media/x.jpg"), mimeType, 1))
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

// Robolectric port (pass 29): all four tests exercise the
// never-attached controller state machine (no real CameraX binding).
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class AndroidCameraControllerTest {

    @Test
    fun close_is_idempotent_and_capture_after_close_fails_closed() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val controller = AndroidCameraController(
            context,
            FakeFileStore(context.cacheDir),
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
        val controller = AndroidCameraController(context, FakeFileStore(context.cacheDir))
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

    /**
     * Deterministic controller-level race: pause an in-flight capture at its
     * bind dispatch (gated main dispatcher), run [close] while it is paused,
     * then release it. The capture must fail closed and the state must remain
     * the terminal [CameraState.Unbound] — never a resurrected
     * Bound/Capturing/Failed. (Never-attached controller: no camera needed.)
     */
    @Test
    fun close_duringCaptureBind_neverResurrectsState() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val gatedMain = GatedMainDispatcher()
        val controller = AndroidCameraController(
            context,
            FakeFileStore(context.cacheDir),
            TestDispatcherProvider(gatedMain),
        )
        try {
            val captureDone = CountDownLatch(1)
            val captureResult = AtomicReference<AppResult<StoredFile>?>(null)
            val captureThread = thread {
                runBlocking { captureResult.set(controller.capture(CameraConfig())) }
                captureDone.countDown()
            }
            assertTrue(
                "capture never reached the bind dispatch",
                gatedMain.taskArrived.await(5, TimeUnit.SECONDS),
            )
            controller.close() // lands while the capture is paused mid-flight
            gatedMain.releaseTask.countDown()
            assertTrue("capture never completed", captureDone.await(5, TimeUnit.SECONDS))
            captureThread.join(5_000L)

            assertEquals(CameraState.Unbound, controller.state.value)
            val result = captureResult.get()
            assertTrue("capture must fail closed, was $result", result is Result.Failure)
            assertEquals("ERR_CAMERA_CLOSED", (result as Result.Failure).error.code)
        } finally {
            gatedMain.releaseTask.countDown()
            controller.close()
            gatedMain.shutdown()
        }
    }

    /**
     * Controller-level race coverage of the capture → failure() publication
     * path (reachable without a camera on a never-attached controller): across
     * many iterations, [close] racing [capture] must never leave a resurrected
     * Bound/Capturing/Failed state. A background main dispatcher widens the
     * window so close() lands mid-capture in some iterations.
     */
    @Test
    fun close_racingCapture_loop_neverResurrectsNonTerminalState() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val mainDispatcher = Executors.newSingleThreadExecutor { r ->
            Thread(r, "RaceMain").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        val dispatchers = TestDispatcherProvider(mainDispatcher)
        try {
            repeat(30) { iteration ->
                val controller = AndroidCameraController(context, FakeFileStore(context.cacheDir), dispatchers)
                val captureDone = CountDownLatch(1)
                val captureThread = thread {
                    runBlocking { controller.capture(CameraConfig()) }
                    captureDone.countDown()
                }
                controller.close()
                assertTrue(
                    "capture never completed (iteration $iteration)",
                    captureDone.await(5, TimeUnit.SECONDS),
                )
                captureThread.join(5_000L)
                assertEquals(
                    "iteration $iteration: non-terminal state resurrected after close",
                    CameraState.Unbound,
                    controller.state.value,
                )
                controller.close()
            }
        } finally {
            mainDispatcher.close()
        }
    }

    /**
     * Never-attached capture (no preview ever attached): the bind-if-needed
     * no-ops, the missing use case fails typed `ERR_CAMERA_NOT_BOUND`, and
     * the failure is published as the state (the busy flag is released —
     * a second capture is rejected nowhere). A background main dispatcher
     * mirrors the race-loop harness so the main-confined bind dispatch is
     * real. (Pass-46 probe: behaviour was implicit in the race loop but
     * never asserted.)
     */
    @Test
    fun capture_beforeAnyAttach_failsNotBound() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val mainDispatcher = Executors.newSingleThreadExecutor { r ->
            Thread(r, "NotBoundMain").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        val controller = AndroidCameraController(
            context,
            FakeFileStore(context.cacheDir),
            TestDispatcherProvider(mainDispatcher),
        )
        try {
            val result = runBlocking { controller.capture(CameraConfig()) }
            assertTrue("expected typed failure, was $result", result is Result.Failure)
            assertEquals("ERR_CAMERA_NOT_BOUND", (result as Result.Failure).error.code)
            val state = controller.state.value
            assertTrue("expected Failed state, was $state", state is CameraState.Failed)
            assertEquals(
                "ERR_CAMERA_NOT_BOUND",
                (state as CameraState.Failed).error.code,
            )

            // Busy flag released by the finally: a repeat capture reaches
            // the same typed failure instead of ERR_CAMERA_BUSY.
            val again = runBlocking { controller.capture(CameraConfig()) }
            assertTrue(again is Result.Failure)
            assertEquals("ERR_CAMERA_NOT_BOUND", (again as Result.Failure).error.code)
        } finally {
            controller.close()
            mainDispatcher.close()
        }
    }

    /**
     * updateConfig before any attach records the desired config and
     * succeeds without touching CameraX (attach applies it later); the
     * state stays Unbound — nothing is spuriously published.
     */
    @Test
    fun updateConfig_beforeAnyAttach_succeedsAndStaysUnbound() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val controller = AndroidCameraController(context, FakeFileStore(context.cacheDir))
        try {
            val result = controller.updateConfig(
                CameraConfig(
                    lensFacing = com.template.domain.camera.model.LensFacing.FRONT,
                    flashMode = com.template.domain.camera.model.FlashMode.AUTO,
                ),
            )
            assertTrue(result is Result.Success)
            assertEquals(CameraState.Unbound, controller.state.value)
        } finally {
            controller.close()
        }
    }
}

/** [DispatcherProvider] fake whose [main] runs on a controllable dispatcher. */
private class TestDispatcherProvider(override val main: CoroutineDispatcher) : DispatcherProvider {
    override val io: CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO
    override val default: CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Default
    override val unconfined: CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
}

/**
 * A main dispatcher that holds the FIRST dispatched task at a latch, so a
 * test can deterministically pause an in-flight operation (e.g. a capture at
 * its bind dispatch) and race [close] against it. Every await is bounded so a
 * choreography mistake fails the test instead of hanging it.
 */
private class GatedMainDispatcher : CoroutineDispatcher() {
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "GatedMain").apply { isDaemon = true }
    }
    val taskArrived = CountDownLatch(1)
    val releaseTask = CountDownLatch(1)
    private val gateNext = AtomicBoolean(true)

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        executor.execute {
            if (gateNext.compareAndSet(true, false)) {
                taskArrived.countDown()
                releaseTask.await(5, TimeUnit.SECONDS)
            }
            block.run()
        }
    }

    fun shutdown() {
        releaseTask.countDown()
        executor.shutdownNow()
    }
}
