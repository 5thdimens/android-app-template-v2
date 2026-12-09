package com.template.core.camera

import android.content.Context
import android.util.Size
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
import java.util.concurrent.atomic.AtomicInteger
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
 * Concurrency protocol (the subtle part):
 *  - All binding work is serialized by [bindMutex] and runs on the main
 *    dispatcher (CameraX requirement); file IO runs on the injected IO
 *    dispatcher.
 *  - [capture] CAS-acquires the busy flag FIRST (a second capture is
 *    rejected as busy without touching state or rebinding), then performs
 *    bind-if-needed + shoot while HOLDING [bindMutex]. Holding the lock for
 *    the whole capture means a concurrent detach (Back press), lens flip or
 *    config change queues behind the in-flight shot instead of unbinding
 *    the `ImageCapture` being written to or shooting with a stale config;
 *    queued config changes apply (identity-guarded) right after.
 *  - Attach/detach carry a generation counter: a detach queued by a
 *    disposed preview can never clobber a newer attach of the *same* view
 *    under a *new* owner.
 *  - A failed capture restores [CameraState.Bound] when the camera is still
 *    bound (the error is returned to the caller; the preview is fine);
 *    [CameraState.Failed] is reserved for bind failures / not-bound.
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

    /** Monotonic attach generation; see [attach]/[detach]. */
    private val attachGeneration = AtomicInteger(0)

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
    @Volatile
    private var boundView: PreviewView? = null

    @Volatile
    private var boundOwner: LifecycleOwner? = null

    /** Latest requested config; applied on attach and on every rebind. */
    @Volatile
    private var desiredConfig: CameraConfig = CameraConfig()

    // -- preview attachment (called by CameraPreview composable) ----------

    override fun attach(previewView: PreviewView, lifecycleOwner: LifecycleOwner): Int {
        this.previewView = previewView
        this.lifecycleOwner = lifecycleOwner
        val generation = attachGeneration.incrementAndGet()
        scope.launch { bindInternal(desiredConfig) }
        return generation
    }

    /**
     * Detaches [detachedView] (identity + generation checked): a queued
     * detach for an old preview must never clobber a newer [attach] that
     * already replaced it (navigate away/back quickly, or the same view
     * re-attached under a new lifecycle owner). `null` detaches whatever
     * is current. A detach requested mid-capture queues on [bindMutex]
     * behind the in-flight shot and applies right after it settles.
     */
    override fun detach(detachedView: PreviewView?, generation: Int?) {
        scope.launch { detachInternal(detachedView, generation) }
    }

    private suspend fun detachInternal(detachedView: PreviewView?, generation: Int?) {
        // unbindAll is main-thread-only CameraX API; detachInternal may be
        // reached from any dispatcher (e.g. a queued detach).
        withContext(dispatchers.main) {
            bindMutex.withLock {
                if (generation != null && generation != attachGeneration.get()) return@withLock
                if (detachedView != null && previewView !== detachedView) return@withLock
                try {
                    cameraProvider().unbindAll()
                } catch (t: CancellationException) {
                    throw t
                } catch (t: Throwable) {
                    logger?.warn(TAG, "unbindAll during detach failed: ${t.javaClass.simpleName}")
                }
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
            // Rebinding now would queue behind the in-flight capture on
            // bindMutex anyway, which applies it right after; recording
            // desiredConfig above is sufficient and avoids the queue.
            return Result.Success(Unit)
        }
        return bindInternal(config)
    }

    override suspend fun capture(config: CameraConfig): AppResult<StoredFile> {
        // Busy FIRST: a second capture must not rebind (which could queue a
        // config change mid-shot) nor touch the state the in-flight capture
        // owns. It is rejected immediately as ERR_CAMERA_BUSY.
        if (!capturing.compareAndSet(false, true)) {
            return failure("ERR_CAMERA_BUSY", "A capture is already in progress", updateState = false)
        }
        try {
            // Bind-if-needed + shoot atomically under bindMutex: no detach,
            // flip or rebind can interleave, and the ImageCapture shot with
            // is guaranteed to be the one bound for exactly [config].
            return bindMutex.withLock {
                desiredConfig = config
                if (boundConfig != config || imageCapture == null) {
                    val bound = withContext(dispatchers.main) { bindLockedBody(config) }
                    if (bound is Result.Failure) {
                        return@withLock Result.Failure(bound.error)
                    }
                }
                val useCase = imageCapture
                    ?: return@withLock failure("ERR_CAMERA_NOT_BOUND", "Camera is not bound (no preview attached)")
                _state.value = CameraState.Capturing(config)
                shootLocked(config, useCase)
            }
        } finally {
            capturing.set(false)
            maybeRebindAfterCapture()
        }
    }

    /** One capture attempt; caller holds [bindMutex] and state is Capturing. */
    private suspend fun shootLocked(config: CameraConfig, capture: ImageCapture): AppResult<StoredFile> {
        var tempRef: String? = null
        try {
            tempRef = when (val created = fileStore.createTempFile()) {
                is Result.Success -> created.value
                is Result.Failure -> {
                    restoreBoundOrFailed(created.error)
                    return created
                }
            }

            val captured = captureToFile(capture, File(tempRef))
            if (captured is Result.Failure) {
                // On timeout the CameraX write may still land late; the
                // executor-ordered delete queued in captureToFile removes
                // the recreated file after the write. This immediate delete
                // covers the ordinary (non-timeout) failure paths.
                removeTempQuietly(tempRef)
                restoreBoundOrFailed(captured.error)
                return captured
            }

            val promoted = fileStore.promoteTempFile(tempRef, MIME_JPEG)
            if (promoted is Result.Failure) {
                removeTempQuietly(tempRef)
                restoreBoundOrFailed(promoted.error)
                return promoted
            }

            _state.value = CameraState.Bound(config)
            return promoted
        } catch (t: Throwable) {
            if (t is CancellationException) {
                // The half-written temp capture must not leak until the
                // stale-temp sweep; remove it best-effort before propagating.
                // (captureToFile also queued an executor-ordered delete.)
                tempRef?.let { removeTempQuietly(it) }
                if (_state.value is CameraState.Capturing) {
                    _state.value = boundConfig?.let { CameraState.Bound(it) } ?: CameraState.Unbound
                }
                throw t
            }
            val error = cameraError("ERR_CAMERA_CAPTURE_FAILED", t)
            restoreBoundOrFailed(error)
            return Result.Failure(error)
        }
    }

    /**
     * After a failed capture the preview is usually still bound and usable:
     * restore [CameraState.Bound] so the user can simply retake. Reserve
     * [CameraState.Failed] for cases where there is nothing bound to shoot
     * with (bind failures set it directly in [bindLockedBody]).
     */
    private fun restoreBoundOrFailed(error: AppError) {
        val bound = boundConfig
        _state.value = if (bound != null && imageCapture != null) {
            CameraState.Bound(bound)
        } else {
            CameraState.Failed(error)
        }
    }

    private suspend fun removeTempQuietly(ref: String) {
        try {
            val result = withContext(NonCancellable) { fileStore.delete(ref) }
            if (result is Result.Failure) {
                logger?.warn(TAG, "Temp cleanup failed: ${result.error.code}")
            }
        } catch (t: Throwable) {
            logger?.warn(TAG, "Temp cleanup threw: ${t.javaClass.simpleName}")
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
            if (capturing.get()) return@withLock Result.Success(Unit)
            bindLockedBody(config)
        }

    /**
     * Binds for [config]. Caller must hold [bindMutex] and already be
     * on the main dispatcher (CameraX confinement). Includes the identity
     * shortcut (already bound to exactly this target) and the flash-only
     * fast path (mutating `ImageCapture.flashMode` needs no rebind).
     */
    private suspend fun bindLockedBody(config: CameraConfig): AppResult<Unit> {
        desiredConfig = config
        val view = previewView
        val owner = lifecycleOwner
        if (view == null || owner == null) return Result.Success(Unit)

        val bound = boundConfig
        val current = imageCapture
        if (bound != null && current != null && boundView === view && boundOwner === owner) {
            if (bound == config) {
                _state.value = CameraState.Bound(config)
                return Result.Success(Unit)
            }
            if (!CameraMappings.needsFullRebind(bound, config)) {
                // Flash-only change: no unbind/rebind, no preview restart.
                current.flashMode = CameraMappings.flashModeToCaptureMode(config.flashMode)
                boundConfig = config
                _state.value = CameraState.Bound(config)
                return Result.Success(Unit)
            }
        }

        return try {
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
                try {
                    provider.unbindAll()
                } catch (t: Throwable) {
                    logger?.warn(TAG, "unbindAll after unavailable lens failed: ${t.javaClass.simpleName}")
                }
                clearBinding()
                _state.value = CameraState.Failed(error)
                return Result.Failure(error)
            }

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
                                Size(MAX_CAPTURE_WIDTH_PX, MAX_CAPTURE_HEIGHT_PX),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                            ),
                        )
                        .build(),
                )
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
                            // the temp file may be created *after* any
                            // immediate caller-side delete. Queue the delete
                            // on the same single-thread executor, after the
                            // write task, so a late-landing file is removed
                            // instead of resurrecting in tmp/.
                            logger?.warn(TAG, "Capture cancelled while CameraX was writing")
                            cameraExecutor.execute { runCatching { target.delete() } }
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

    private suspend fun cameraProvider(): ProcessCameraProvider = try {
        withTimeout(PROVIDER_TIMEOUT_MS) {
            val future = ProcessCameraProvider.getInstance(appContext)
            suspendCancellableCoroutine { continuation ->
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
    } catch (t: TimeoutCancellationException) {
        // A hung HAL/init must fail the bind (typed, retryable) instead of
        // wedging every later bind/detach/capture behind bindMutex forever.
        throw IllegalStateException("Camera provider timed out after ${PROVIDER_TIMEOUT_MS}ms", t)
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

        /** Provider acquisition must not hang the bind mutex forever. */
        const val PROVIDER_TIMEOUT_MS = 10_000L

        /** Still-image ceiling (~12 MP) enforced via resolution selector. */
        const val MAX_CAPTURE_WIDTH_PX = 4032
        const val MAX_CAPTURE_HEIGHT_PX = 3024
    }
}
