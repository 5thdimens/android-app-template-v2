package com.template.core.files

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.media.port.FileStorePort
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppFileStoreOwnershipTest {

    private lateinit var context: Context
    private lateinit var store: AppFileStore

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        store = AppFileStore(context)
    }

    @After
    fun teardown() {
        for (dir in listOf("media", "tmp", "survey")) {
            File(context.filesDir, dir).listFiles()?.forEach { it.delete() }
        }
    }

    @Test
    fun createTempFile_cancellationAfterIoBeforeOuterResume_deletesUnclaimedFile() {
        val dispatchers = ControlledDispatchers()
        try {
            val controlledStore = AppFileStore(context, dispatchers)
            val operation = dispatchers.startAtOuterBoundary {
                controlledStore.createTempFile()
            }
            assertEquals("the IO producer must already have created the file", 1, files("tmp").size)

            dispatchers.cancelAtOuterBoundary(operation)

            assertTrue("an unclaimed temp capture must be deleted", files("tmp").isEmpty())
        } finally {
            dispatchers.close()
        }
    }

    @Test
    fun saveImageStream_cancellationAfterIoBeforeOuterResume_deletesPromotedFile() {
        val dispatchers = ControlledDispatchers()
        try {
            val controlledStore = AppFileStore(context, dispatchers)
            val operation = dispatchers.startAtOuterBoundary {
                controlledStore.saveImageStream(
                    ByteArrayInputStream(pngBytes()),
                    mimeType = "image/png",
                    maxBytes = 1024 * 1024,
                )
            }
            assertEquals("the IO producer must already have promoted the image", 1, files("media").size)
            assertTrue(files("tmp").isEmpty())

            dispatchers.cancelAtOuterBoundary(operation)

            assertTrue("an unclaimed promoted image must be deleted", files("media").isEmpty())
            assertTrue(files("tmp").isEmpty())
        } finally {
            dispatchers.close()
        }
    }

    @Test
    fun promoteTempFile_cancellationAfterIoBeforeOuterResume_deletesPromotedFile() {
        val dispatchers = ControlledDispatchers()
        try {
            val controlledStore = AppFileStore(context, dispatchers)
            val temp = File(directory("tmp"), "capture_controlled.tmp").apply { writeBytes(pngBytes()) }
            val operation = dispatchers.startAtOuterBoundary {
                controlledStore.promoteTempFile(temp.absolutePath, mimeType = "image/png")
            }
            assertFalse("promotion consumes the temp source", temp.exists())
            assertEquals("the IO producer must already have promoted the capture", 1, files("media").size)

            dispatchers.cancelAtOuterBoundary(operation)

            assertTrue("an unclaimed promoted capture must be deleted", files("media").isEmpty())
        } finally {
            dispatchers.close()
        }
    }

    @Test
    fun openReadStream_cancellationAfterIoBeforeOuterResume_closesUnclaimedStreamExactlyOnce() {
        val dispatchers = ControlledDispatchers()
        try {
            val controlledStore = AppFileStore(context, dispatchers)
            val target = File(directory("media"), "controlled-read.bin").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val opened = AtomicReference<TrackingInputStream?>()
            controlledStore.inputStreamOpener = { file ->
                TrackingInputStream(FileInputStream(file)).also { opened.set(it) }
            }
            val operation = dispatchers.startAtOuterBoundary {
                controlledStore.openReadStream(target.absolutePath)
            }
            val stream = checkNotNull(opened.get()) { "the IO producer must already have opened the stream" }
            assertEquals(0, stream.closeCount.get())

            dispatchers.cancelAtOuterBoundary(operation)

            assertEquals("the discarded stream must be closed", 1, stream.closeCount.get())
            assertTrue("closing an unclaimed stream must not delete the caller's file", target.exists())
            operation.cancel()
            dispatchers.caller.runAll()
            assertEquals("terminal cleanup must remain a one-time claim", 1, stream.closeCount.get())
        } finally {
            dispatchers.close()
        }
    }

    @Test
    fun saveStreamToTemp_cancellationAfterIoBeforeOuterResume_deletesUnclaimedTemp() {
        val dispatchers = ControlledDispatchers()
        try {
            val controlledStore = AppFileStore(context, dispatchers)
            val operation = dispatchers.startAtOuterBoundary {
                controlledStore.saveStreamToTemp(
                    ByteArrayInputStream(byteArrayOf(1, 2, 3)),
                    maxBytes = 3,
                )
            }
            assertEquals("the IO producer must already have written the temp blob", 1, files("tmp").size)

            dispatchers.cancelAtOuterBoundary(operation)

            assertTrue("an unclaimed temp blob must be deleted", files("tmp").isEmpty())
        } finally {
            dispatchers.close()
        }
    }

    @Test
    fun promoteTempBlob_cancellationAfterIoBeforeOuterResume_deletesPromotedFile() {
        val dispatchers = ControlledDispatchers()
        try {
            val controlledStore = AppFileStore(context, dispatchers)
            val temp = File(directory("tmp"), "blob_controlled.tmp").apply { writeBytes(byteArrayOf(4, 5, 6)) }
            val operation = dispatchers.startAtOuterBoundary {
                controlledStore.promoteTempBlob(temp.absolutePath, mimeType = "application/octet-stream")
            }
            assertFalse("promotion consumes the temp source", temp.exists())
            assertEquals("the IO producer must already have promoted the blob", 1, files("media").size)

            dispatchers.cancelAtOuterBoundary(operation)

            assertTrue("an unclaimed promoted blob must be deleted", files("media").isEmpty())
        } finally {
            dispatchers.close()
        }
    }

    @Test
    fun openReadStream_successTransfersOwnershipWithoutPrematureClose() {
        val dispatchers = ControlledDispatchers()
        try {
            val controlledStore = AppFileStore(context, dispatchers)
            val target = File(directory("media"), "successful-read.bin").apply { writeBytes(byteArrayOf(7, 8, 9)) }
            val opened = AtomicReference<TrackingInputStream?>()
            controlledStore.inputStreamOpener = { file ->
                TrackingInputStream(FileInputStream(file)).also { opened.set(it) }
            }
            val resultRef = AtomicReference<AppResult<InputStream>?>()
            val operation = dispatchers.startAtOuterBoundary {
                controlledStore.openReadStream(target.absolutePath).also { resultRef.set(it) }
            }

            dispatchers.caller.runAll()

            assertTrue(operation.isCompleted)
            assertFalse(operation.isCancelled)
            val result = checkNotNull(resultRef.get())
            assertTrue("normal resume must deliver Success", result is Result.Success)
            val tracked = checkNotNull(opened.get())
            assertEquals("Success must transfer, not clean, the stream", 0, tracked.closeCount.get())
            val stream = (result as Result.Success).value
            assertTrue(byteArrayOf(7, 8, 9).contentEquals(stream.readBytes()))
            stream.close()
            assertEquals("the caller now owns the one close", 1, tracked.closeCount.get())
        } finally {
            dispatchers.close()
        }
    }

    @Test
    fun saveStreamToTemp_errorAfterTempOffer_cleansFileAndPreservesPrimaryError() {
        val dispatchers = ControlledDispatchers()
        try {
            val controlledStore = AppFileStore(context, dispatchers)
            val expected = AssertionError("controlled copy failure")
            val input = object : InputStream() {
                override fun read(): Int = throw expected
                override fun read(b: ByteArray, off: Int, len: Int): Int = throw expected
            }
            val operation = dispatchers.startAtOuterBoundary {
                controlledStore.saveStreamToTemp(input, maxBytes = 1024)
            }
            val completion = AtomicReference<Throwable?>()
            operation.invokeOnCompletion { completion.set(it) }

            dispatchers.caller.runAll()
            // Pass-63 (S3): the outer catch re-dispatches the (already
            // claimed, no-op) cleanup to IO; drain IO + caller resume.
            dispatchers.ioDispatcher.runAll()
            dispatchers.caller.runAll()

            assertTrue(operation.isCompleted)
            // Job.isCancelled also covers exceptional completion; the cause
            // assertion below is the authoritative primary-outcome check.
            val actual = completion.get()
            assertTrue("primary Error type must survive cleanup", actual is AssertionError)
            assertEquals("controlled copy failure", actual?.message)
            assertTrue("Error after the temp offer must clean the partial file", files("tmp").isEmpty())
        } finally {
            dispatchers.close()
        }
    }

    @Test
    fun saveStreamToTemp_sizeCapIsInclusiveAndOverCapLeavesNoTemp() = runTest {
        val atCap = store.saveStreamToTemp(
            ByteArrayInputStream(ByteArray(8) { 1 }),
            maxBytes = 8,
        )
        assertTrue("exactly maxBytes must be accepted: $atCap", atCap is Result.Success)
        store.delete((atCap as Result.Success).value.ref)

        val overCap = store.saveStreamToTemp(
            ByteArrayInputStream(ByteArray(9) { 1 }),
            maxBytes = 8,
        )

        assertTrue(overCap is Result.Failure)
        assertEquals("ERR_FILE_TOO_LARGE", (overCap as Result.Failure).error.code)
        assertTrue(files("tmp").isEmpty())
    }

    @Test
    fun promoteTempBlob_sizeCapUsesCallerValueAtExactBoundary() = runTest {
        val port: FileStorePort = store
        val atCapTemp = (store.saveStreamToTemp(
            ByteArrayInputStream(ByteArray(8) { 2 }),
            maxBytes = 8,
        ) as Result.Success).value
        val atCap = port.promoteTempBlob(
            atCapTemp.ref,
            mimeType = "application/octet-stream",
            maxBytes = 8,
        )
        assertTrue("exactly the caller's maxBytes must promote: $atCap", atCap is Result.Success)
        store.delete((atCap as Result.Success).value.ref)

        // Save under a larger cap, then verify promotion enforces the cap its
        // caller supplies instead of silently substituting the 100 MiB default.
        val overCapTemp = (store.saveStreamToTemp(
            ByteArrayInputStream(ByteArray(9) { 2 }),
            maxBytes = 9,
        ) as Result.Success).value
        val overCap = port.promoteTempBlob(
            overCapTemp.ref,
            mimeType = "application/octet-stream",
            maxBytes = 8,
        )

        assertTrue(overCap is Result.Failure)
        assertEquals("ERR_FILE_TOO_LARGE", (overCap as Result.Failure).error.code)
        assertTrue("pre-promotion Failure leaves the temp caller-owned", File(overCapTemp.ref).exists())
        assertTrue(files("media").isEmpty())
        store.delete(overCapTemp.ref)
    }

    private fun pngBytes(): ByteArray {
        val bitmap = Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun directory(name: String): File =
        File(context.filesDir, name).apply { mkdirs() }

    private fun files(name: String): List<File> =
        directory(name).listFiles()?.toList().orEmpty()
}

/** Runs a producer through IO completion but holds the outer caller resume. */
private fun <T> ControlledDispatchers.startAtOuterBoundary(
    operation: suspend () -> T,
): Deferred<T> {
    val deferred = async(operation)
    caller.runNext() // Enter the store and enqueue its withContext IO block.
    ioDispatcher.runAll() // Compute the result; queue (but do not run) caller resume.
    assertTrue("the outer caller resume must still be queued", caller.hasPendingTasks)
    assertFalse("the caller must not receive the result before the controlled cancellation", deferred.isCompleted)
    return deferred
}

private fun ControlledDispatchers.cancelAtOuterBoundary(operation: Deferred<*>) {
    operation.cancel() // Cancellation wins after IO computed, before caller resume.
    caller.runAll()
    // Pass-63 (S3): discarded-Success cleanup is dispatched to IO under
    // NonCancellable (never synchronously on the caller thread), so drain
    // the IO queue and then the caller queue its completion resumes into.
    ioDispatcher.runAll()
    caller.runAll()
    assertTrue("cancellation must still propagate", operation.isCancelled)
    assertTrue(operation.isCompleted)
}

private class ControlledDispatchers : DispatcherProvider {
    val caller = QueuedDispatcher()
    val ioDispatcher = QueuedDispatcher()

    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + caller)

    override val main: CoroutineDispatcher get() = caller
    override val io: CoroutineDispatcher get() = ioDispatcher
    override val default: CoroutineDispatcher get() = caller
    override val unconfined: CoroutineDispatcher = Dispatchers.Unconfined

    fun <T> async(operation: suspend () -> T): Deferred<T> = scope.async { operation() }

    fun close() {
        scope.cancel()
    }
}

/** A dispatcher whose tasks run only when the test explicitly drains its queue. */
private class QueuedDispatcher : CoroutineDispatcher() {
    private val tasks = ConcurrentLinkedQueue<Runnable>()

    val hasPendingTasks: Boolean get() = tasks.isNotEmpty()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        tasks.add(block)
    }

    fun runNext() {
        val task = tasks.poll() ?: throw AssertionError("Expected a queued coroutine task")
        task.run()
    }

    fun runAll() {
        var count = 0
        while (true) {
            val task = tasks.poll() ?: return
            task.run()
            if (++count > 100) throw AssertionError("Coroutine task queue did not quiesce")
        }
    }
}

private class TrackingInputStream(
    private val delegate: InputStream,
) : InputStream() {
    val closeCount = AtomicInteger()

    override fun read(): Int = delegate.read()

    override fun read(b: ByteArray, off: Int, len: Int): Int = delegate.read(b, off, len)

    override fun close() {
        closeCount.incrementAndGet()
        delegate.close()
    }
}
