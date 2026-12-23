package com.template.core.camera

import android.content.Context
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.template.domain.camera.model.CameraConfig
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Small CameraX boundary used by [AndroidCameraController].
 *
 * The production implementation is [CameraXPlatform].  Keeping provider
 * acquisition, binding, rotation and the asynchronous still-capture call
 * behind this interface lets the controller's concurrency tests use a fake
 * attached camera without shadowing or mocking final CameraX classes.
 * Implementations must keep CameraX calls on the dispatcher chosen by the
 * controller; none of these methods may do file-store work.
 */
internal interface CameraPlatform {
    suspend fun provider(): CameraProvider

    /** Best-effort, non-suspending unbind used by terminal [AndroidCameraController.close]. */
    fun unbindAllIfReady()

    fun rotation(view: PreviewView): Int
}

internal interface CameraProvider {
    fun hasCamera(config: CameraConfig): Boolean
    fun unbindAll()
    fun bind(view: PreviewView, owner: LifecycleOwner, config: CameraConfig): CameraBinding
}

/** A bound still-capture use case, rather than the CameraX class itself. */
internal interface CameraBinding {
    var targetRotation: Int

    fun setFlashMode(config: CameraConfig)

    /**
     * Starts an asynchronous still capture. Implementations must return
     * without doing file I/O on the caller and must deliver [callback] from
     * [executor] (never inline), matching CameraX's takePicture contract.
     */
    fun takePicture(target: File, executor: Executor, callback: Callback)

    interface Callback {
        fun onSuccess()
        fun onError(error: Throwable)
    }
}

/** Default CameraX implementation; all still-image bytes still go to the supplied executor. */
internal class CameraXPlatform(private val appContext: Context) : CameraPlatform {
    override suspend fun provider(): CameraProvider {
        val future = ProcessCameraProvider.getInstance(appContext)
        val provider = suspendCancellableCoroutine<ProcessCameraProvider> { continuation ->
            // On timeout/cancel the listener stays registered on the
            // process-lived future; clear the retained continuation so a
            // never-completing future cannot accumulate closures.
            val retained =
                AtomicReference<CancellableContinuation<ProcessCameraProvider>?>(continuation)
            continuation.invokeOnCancellation { retained.set(null) }
            future.addListener(
                {
                    val active = retained.get()
                    if (active != null && active.isActive) {
                        runCatching { future.get() }
                            .onSuccess { active.resume(it) }
                            .onFailure { active.resumeWithException(it) }
                    }
                },
                ContextCompat.getMainExecutor(appContext),
            )
        }
        return CameraXProvider(provider)
    }

    override fun unbindAllIfReady() {
        val future = ProcessCameraProvider.getInstance(appContext)
        // isDone-only: never block the main thread on provider initialization.
        if (future.isDone) future.get()?.unbindAll()
    }

    override fun rotation(view: PreviewView): Int =
        view.display?.rotation ?: Surface.ROTATION_0
}

private class CameraXProvider(
    private val provider: ProcessCameraProvider,
) : CameraProvider {
    override fun hasCamera(config: CameraConfig): Boolean =
        provider.hasCamera(selector(config))

    override fun unbindAll() {
        provider.unbindAll()
    }

    override fun bind(
        view: PreviewView,
        owner: LifecycleOwner,
        config: CameraConfig,
    ): CameraBinding {
        val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setFlashMode(CameraMappings.flashModeToCaptureMode(config.flashMode))
            // Cap stills at ~12 MP so files stay well under the file
            // store's 25 MiB single-image ceiling on high-MP devices.
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            android.util.Size(MAX_CAPTURE_WIDTH_PX, MAX_CAPTURE_HEIGHT_PX),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                        ),
                    )
                    .build(),
            )
            .build()

        provider.unbindAll()
        provider.bindToLifecycle(owner, selector(config), preview, capture)
        return CameraXBinding(capture)
    }

    private fun selector(config: CameraConfig): CameraSelector =
        CameraSelector.Builder()
            .requireLensFacing(CameraMappings.lensFacingToSelector(config.lensFacing))
            .build()
}

private class CameraXBinding(
    private val imageCapture: ImageCapture,
) : CameraBinding {
    override var targetRotation: Int
        get() = imageCapture.targetRotation
        set(value) {
            imageCapture.targetRotation = value
        }

    override fun setFlashMode(config: CameraConfig) {
        imageCapture.flashMode = CameraMappings.flashModeToCaptureMode(config.flashMode)
    }

    override fun takePicture(target: File, executor: Executor, callback: CameraBinding.Callback) {
        val options = ImageCapture.OutputFileOptions.Builder(target).build()
        imageCapture.takePicture(
            options,
            executor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    callback.onSuccess()
                }

                override fun onError(exception: ImageCaptureException) {
                    callback.onError(exception)
                }
            },
        )
    }
}

private const val MAX_CAPTURE_WIDTH_PX = 4032
private const val MAX_CAPTURE_HEIGHT_PX = 3024
