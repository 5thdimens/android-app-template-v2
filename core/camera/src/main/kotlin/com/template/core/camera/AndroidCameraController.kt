package com.template.core.camera

import android.content.Context
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.foundation.error.AppError
import com.template.core.foundation.log.Logger
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.CameraState
import com.template.domain.camera.port.CameraPort
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * CameraX-backed [CameraPort].
 *
 * Lifecycle: the Compose `CameraPreview` (same module) calls [attach] with a
 * `PreviewView` + `LifecycleOwner`, which binds `Preview` + `ImageCapture`.
 * [capture] then writes one JPEG into private temp storage via
 * [FileStorePort] and promotes it into the private media area — the public
 * gallery/MediaStore is never touched.
 *
 * Binding is serialized with a [Mutex]; all provider work runs on the main
 * dispatcher (CameraX requirement), file IO on the injected IO dispatcher.
 *
 * This controller is a process-lifetime singleton (see `:app` wiring): the
 * internal scope/executor are intentionally never shut down; [detach] only
 * unbinds use cases, and a later [attach] rebinds on the same instance.
 */
class AndroidCameraController(
    context: Context,
    private val fileStore: FileStorePort,
    private val dispatchers: DispatcherProvider = DispatcherProvider.Default,
    private val logger: Logger? = null,
) : CameraPort, PreviewController {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val bindMutex = Mutex()
    private val capturing = AtomicBoolean(false)

    private val _state = MutableStateFlow<CameraState>(CameraState.Unbound)
    override val state: StateFlow<CameraState> = _state.asStateFlow()

    // Written during main-thread binds, read by capture()/updateConfig()
    // on caller threads: volatile gives the required cross-thread visibility.
    @Volatile
    private var previewView: PreviewView? = null

    @Volatile
    private var lifecycleOwner: LifecycleOwner? = null

    @Volatile
    private var imageCapture: ImageCapture? = null

    @Volatile
    private var boundConfig: CameraConfig? = null

    /** Identity of the view/owner [imageCapture] was actually bound to. */
    private var boundView: PreviewView? = null
    private var boundOwner: LifecycleOwner? = null

    /** Latest requested config; applied on attach and on every rebind. */
    @Volatile
    private var desiredConfig: CameraConfig = CameraConfig()

    // -- preview attachment (called by CameraPreview composable) ----------

    override fun attach(previewView: PreviewView, lifecycleOwner: LifecycleOwner) {
        this.previewView = previewView
        this.lifecycleOwner = lifecycleOwner
        scope.launch { bindInternal(desiredConfig) }
    }

    /**
     * Detaches [detachedView] (identity-checked): a queued detach for an old
     * preview must never clobber a newer [attach] that already replaced it
     * (navigate away/back quickly). `null` detaches whatever is current.
     */
    override fun detach(detachedView: PreviewView?) {
        scope.launch { detachInternal(detachedView) }
    }

    private suspend fun detachInternal(detachedView: PreviewView?) {
        // unbindAll is main-thread-only CameraX API; detachInternal may be
        // reached from any dispatcher (e.g. a queued detach).
        withContext(dispatchers.main) {
            bindMutex.withLock {
                if (detachedView != null && previewView !== detachedView) return@withLock
                runCatching { cameraProvider().unbindAll() }
                clearBinding()
                previewView = null
                lifecycleOwner = null
                _state.value = CameraState.Unbound
            }
        }
    }

    private fun clearBinding() {
        imageCapture = null
        boundConfig = null
        boundView = null
        boundOwner = null
    }

    // -- CameraPort ----------------------------------------------------------

    override suspend fun updateConfig(config: CameraConfig): AppResult<Unit> {
        desiredConfig = config
        if (previewView == null || lifecycleOwner == null) {
            // Not attached yet: config is queued and applied by attach().
            return Result.Success(Unit)
        }
        if (capturing.get()) {
            // Rebinding now would unbind the ImageCapture a capture is using.
            // desiredConfig is recorded above; capture completion rebinds.
            return Result.Success(Unit)
        }
        return bindInternal(config)
    }

    override suspend fun capture(config: CameraConfig): AppResult<StoredFile> {
        if (boundConfig != config) {
            val applied = updateConfig(config)
            if (applied is Result.Failure) return applied
        }
        // Re-read AFTER any rebind: updateConfig replaces the ImageCapture
        // instance, so a reference captured before it would be unbound/stale.
        val capture = imageCapture
            ?: return failure("ERR_CAMERA_NOT_BOUND", "Camera is not bound (no preview attached)")
        if (!capturing.compareAndSet(false, true)) {
            // Must not touch _state: the in-flight capture owns it (Capturing).
            return failure("ERR_CAMERA_BUSY", "A capture is already in progress", updateState = false)
        }

        _state.value = CameraState.Capturing(config)
        var tempRef: String? = null
        try {
            tempRef = when (val created = fileStore.createTempFile()) {
                is Result.Success -> created.value
                is Result.Failure -> {
                    _state.value = CameraState.Failed(created.error)
                    return created
                }
            }

            val target = File(tempRef)
            val captured = captureToFile(capture, target)
            if (captured is Result.Failure) {
                fileStore.delete(tempRef)
                _state.value = CameraState.Failed(captured.error)
                return captured
            }

            val promoted = fileStore.promoteTempFile(tempRef, MIME_JPEG)
            if (promoted is Result.Failure) {
                fileStore.delete(tempRef)
                _state.value = CameraState.Failed(promoted.error)
                return promoted
            }

            _state.value = CameraState.Bound(config)
            return promoted
        } catch (t: Throwable) {
            if (t is CancellationException) {
                // The half-written temp capture must not leak until the
                // hourly sweep; remove it best-effort before propagating.
                tempRef?.let { ref ->
                    runCatching {
                        withContext(NonCancellable) { fileStore.delete(ref) }
                    }
                }
                if (_state.value is CameraState.Capturing) {
                    _state.value = boundConfig?.let { CameraState.Bound(it) } ?: CameraState.Unbound
                }
                throw t
            }
            val error = cameraError("ERR_CAMERA_CAPTURE_FAILED", t)
            _state.value = CameraState.Failed(error)
            return Result.Failure(error)
        } finally {
            capturing.set(false)
            maybeRebindAfterCapture()
        }
    }

    /** Applies a config change that arrived (and was deferred) mid-capture. */
    private fun maybeRebindAfterCapture() {
        val desired = desiredConfig
        if (desired == boundConfig) return
        if (previewView == null || lifecycleOwner == null) return
        scope.launch { bindInternal(desired) }
    }

    // -- internals ------------------------------------------------------------

    private suspend fun bindInternal(config: CameraConfig): AppResult<Unit> =
        // bindToLifecycle must happen on the main thread, but port callers
        // may be on any dispatcher: confine the whole bind (mutex included).
        withContext(dispatchers.main) { bindLocked(config) }

    private suspend fun bindLocked(config: CameraConfig): AppResult<Unit> =
        bindMutex.withLock {
            desiredConfig = config
            val view = previewView
            val owner = lifecycleOwner
            if (view == null || owner == null) return@withLock Result.Success(Unit)
            if (capturing.get()) return@withLock Result.Success(Unit)

            // Already bound to exactly this target: skip the unbind/rebind
            // cycle. Config changes reach this method from several callers
            // (preview effect, prefs collector, capture), so without the
            // identity check a single flip would restart the camera 3x.
            if (boundConfig == config && imageCapture != null &&
                boundView === view && boundOwner === owner
            ) {
                _state.value = CameraState.Bound(config)
                return@withLock Result.Success(Unit)
            }

            try {
                val provider = cameraProvider()
                val selector = CameraSelector.Builder()
                    .requireLensFacing(CameraMappings.lensFacingToSelector(config.lensFacing))
                    .build()

                if (!provider.hasCamera(selector)) {
                    val error = AppError.System(
                        code = "ERR_CAMERA_UNAVAILABLE",
                        message = "No camera available for lens facing ${config.lensFacing}",
                        subsystem = AppError.Subsystem.CAMERA,
                    )
                    runCatching { provider.unbindAll() }
                    clearBinding()
                    _state.value = CameraState.Failed(error)
                    return@withLock Result.Failure(error)
                }

                val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setFlashMode(CameraMappings.flashModeToCaptureMode(config.flashMode))
                    .build()

                provider.unbindAll()
                provider.bindToLifecycle(owner, selector, preview, capture)

                imageCapture = capture
                boundConfig = config
                boundView = view
                boundOwner = owner
                _state.value = CameraState.Bound(config)
                Result.Success(Unit)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                // A failed (re)bind may have unbound the previous use cases;
                // forget them so state/capture never refer to dead objects
                // and the next bind attempt is not skipped by the guard above.
                clearBinding()
                val error = cameraError("ERR_CAMERA_BIND_FAILED", t)
                logger?.error(TAG, "Camera bind failed", t)
                _state.value = CameraState.Failed(error)
                Result.Failure(error)
            }
        }

    private suspend fun captureToFile(
        capture: ImageCapture,
        target: File,
    ): AppResult<Unit> = try {
            withTimeout(CAPTURE_TIMEOUT_MS) {
                // CameraX requires takePicture to be invoked on the main
                // thread; the actual encoding/writing runs on cameraExecutor.
                withContext(dispatchers.main) {
                    // CameraX use-case configuration is main-thread confined;
                    // set the rotation here, not on the caller's dispatcher.
                    capture.targetRotation =
                        previewView?.display?.rotation ?: android.view.Surface.ROTATION_0
                    suspendCancellableCoroutine<Unit> { continuation ->
                        continuation.invokeOnCancellation {
                            // CameraX offers no abort for an in-flight write:
                            // the temp file is removed by the caller (or the
                            // stale-temp sweep if the write lands late).
                            logger?.warn(TAG, "Capture cancelled while CameraX was writing")
                        }
                        val options = ImageCapture.OutputFileOptions.Builder(target).build()
                        capture.takePicture(
                            options,
                            cameraExecutor,
                            object : ImageCapture.OnImageSavedCallback {
                                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                    if (continuation.isActive) continuation.resume(Unit)
                                }

                                override fun onError(exception: ImageCaptureException) {
                                    if (continuation.isActive) continuation.resumeWithException(exception)
                                }
                            },
                        )
                    }
                }
            }
            Result.Success(Unit)
        } catch (t: TimeoutCancellationException) {
            Result.Failure(cameraError("ERR_CAMERA_CAPTURE_TIMEOUT", t))
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            Result.Failure(cameraError("ERR_CAMERA_CAPTURE_FAILED", t))
        }

    private suspend fun cameraProvider(): ProcessCameraProvider {
        val future = ProcessCameraProvider.getInstance(appContext)
        return suspendCancellableCoroutine { continuation ->
            future.addListener(
                {
                    runCatching { future.get() }
                        .onSuccess { if (continuation.isActive) continuation.resume(it) }
                        .onFailure { if (continuation.isActive) continuation.resumeWithException(it) }
                },
                ContextCompat.getMainExecutor(appContext),
            )
        }
    }

    private fun failure(
        code: String,
        message: String,
        updateState: Boolean = true,
    ): AppResult<Nothing> {
        val error = AppError.System(code = code, message = message, subsystem = AppError.Subsystem.CAMERA)
        if (updateState) _state.value = CameraState.Failed(error)
        return Result.Failure(error)
    }

    private fun cameraError(code: String, t: Throwable): AppError = AppError.System(
        code = code,
        message = t.message ?: t.javaClass.simpleName,
        subsystem = AppError.Subsystem.CAMERA,
        cause = t,
    )

    private companion object {
        const val TAG = "CameraController"
        const val MIME_JPEG = "image/jpeg"

        /** A takePicture that never calls back must not wedge the camera busy. */
        const val CAPTURE_TIMEOUT_MS = 30_000L
    }
}
