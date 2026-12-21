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
import com.template.core.foundation.error.typeDisplayName
import com.template.core.foundation.log.Logger
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.CameraState
import com.template.domain.camera.port.CameraPort
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.cancel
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
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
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
 *    under a *new* owner. Identity/generation are RE-validated after every
 *    suspension (provider acquisition): `attach` mutates the volatile
 *    fields off-mutex, so a check taken before a suspend is not enough.
 *  - A failed capture restores [CameraState.Bound] when the camera is still
 *    bound (the error is returned to the caller; the preview is fine);
 *    [CameraState.Failed] is reserved for bind failures / not-bound.
 *  - Config slots and close-vs-publication arbitration live in
 *    [CameraBindArbiter] (CameraX-free, JVM-tested): the desired config is
 *    written only by [updateConfig] — a one-shot capture config never
 *    clobbers it — a config requested mid-capture queues on [bindMutex] and
 *    is applied before [updateConfig] returns Success (never a false Success
 *    for a merely-deferred config), and EVERY state/bound-slot publication
 *    (bind identity/flash/full paths, capture/shoot/cancel/restore/failure
 *    paths) funnels through the arbiter's close-aware guard, so a close()
 *    racing any of them is never followed by a resurrected Bound/Capturing/
 *    Failed state or bound slot.
 *
 * This controller is a process-lifetime singleton (see `:app` wiring): in
 * production the internal scope/executor are intentionally never shut down;
 * [detach] only unbinds use cases, and a later [attach] rebinds on the same
 * instance. [close] exists for tests/preview instances that are NOT the
 * singleton: it cancels the scope and shuts the executor down (terminal —
 * a closed instance must be discarded, not re-attached).
 */
class AndroidCameraController(
    context: Context,
    private val fileStore: FileStorePort,
    private val dispatchers: DispatcherProvider = DispatcherProvider.Default,
    private val logger: Logger? = null,
) : CameraPort, PreviewController, Closeable {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)

    // Volatile + replaceable: a capture write that wedges the single thread
    // past the capture timeout is abandoned (shutdownNow) and replaced, so
    // later captures never queue forever behind a dead HAL write.
    // [executorLock] makes replace-vs-close atomic: without it, a timeout
    // racing close() could install a fresh executor after close() already
    // shut the old one down, leaking the new thread in test instances.
    @Volatile
    private var cameraExecutor: ExecutorService =
        Executors.newSingleThreadExecutor(NamedDaemonThreadFactory())
    private val executorLock = Any()
    private val bindMutex = Mutex()
    // Owns the closed/desired/bound/capturing arbitration state — see
    // [CameraBindArbiter] for the slot-separation, busy-CAS and
    // close-vs-publish contracts. The controller delegates every decision
    // to it; CameraX calls and the state flow stay here.
    private val arbiter = CameraBindArbiter()

    /**
     * Releases the internal scope + capture executor. Idempotent. The
     * production singleton is never closed (process lifetime by design);
     * tests/previews that construct their own instance must call this so
     * the executor thread does not outlive the instance.
     */
    override fun close() {
        // Terminal and consistent: forget the binding/state synchronously
        // and post the CameraX unbind to the main executor BEFORE cancelling
        // the scope (a launched detach would be cancelled with it). The
        // provider future's getNow() is null when initialization never
        // finished — then there is nothing bound to unbind.
        //
        // markClosed runs the teardown under the arbiter's publication
        // lock, atomically against a racing bind's tryPublishBound: the
        // bind either publishes entirely before this teardown (and is then
        // cleared) or is refused outright — Bound can never resurrect
        // after closed.
        if (!arbiter.markClosed {
            clearBinding()
            previewView = null
            lifecycleOwner = null
            _state.value = CameraState.Unbound
        }) return
        runCatching {
            ContextCompat.getMainExecutor(appContext).execute {
                runCatching {
                    val future = ProcessCameraProvider.getInstance(appContext)
                    // isDone-only: never block the main thread on init.
                    if (future.isDone) future.get()?.unbindAll()
                }
            }
        }
        scope.cancel()
        synchronized(executorLock) { cameraExecutor.shutdownNow() }
    }

    private fun closedFailure(): AppResult<Nothing> =
        failure("ERR_CAMERA_CLOSED", "Camera controller is closed", updateState = false)

    /** Abandons a wedged capture executor and installs a fresh one. */
    private fun replaceCameraExecutor(reason: String) {
        synchronized(executorLock) {
            // Closed concurrently: do not install a fresh executor nobody
            // will ever shut down (close() may have already passed its
            // shutdown of the previous one).
            if (arbiter.isClosed()) return
            val old = cameraExecutor
            cameraExecutor = Executors.newSingleThreadExecutor(NamedDaemonThreadFactory())
            try {
                old.shutdownNow()
            } catch (t: Throwable) {
                logger?.warn(TAG, "Wedged executor shutdown threw: ${t.typeDisplayName()}")
            }
        }
        logger?.warn(TAG, reason)
    }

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

    /** Identity of the view/owner [imageCapture] was actually bound to. */
    @Volatile
    private var boundView: PreviewView? = null

    @Volatile
    private var boundOwner: LifecycleOwner? = null

    // The bound config and the latest requested (desired) config live in
    // [arbiter] — see [CameraBindArbiter] for why the two slots are separate.

    // -- preview attachment (called by CameraPreview composable) ----------

    override fun attach(previewView: PreviewView, lifecycleOwner: LifecycleOwner): Int {
        // Terminal after close(): recording fields / returning a generation
        // for a bind that can never run would resurrect a dead instance.
        if (arbiter.isClosed()) return attachGeneration.get()
        this.previewView = previewView
        this.lifecycleOwner = lifecycleOwner
        val generation = attachGeneration.incrementAndGet()
        scope.launch { bindInternal(arbiter.desiredConfig()) }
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
        // After close() the binding is already cleared there; a launched
        // detach would also land in the cancelled scope and never run.
        if (arbiter.isClosed()) return
        scope.launch { detachInternal(detachedView, generation) }
    }

    private suspend fun detachInternal(detachedView: PreviewView?, generation: Int?) {
        // unbindAll is main-thread-only CameraX API; detachInternal may be
        // reached from any dispatcher (e.g. a queued detach).
        withContext(dispatchers.main) {
            bindMutex.withLock {
                if (arbiter.isClosed()) return@withLock
                if (generation != null && generation != attachGeneration.get()) return@withLock
                if (detachedView != null && previewView !== detachedView) return@withLock
                try {
                    val provider = cameraProvider()
                    // RE-validate after the suspension: attach() is not
                    // mutex-guarded and may have replaced view/owner (and
                    // bumped the generation) while the provider awaited. A
                    // queued detach that clobbered the newer attach here
                    // left a permanently dead/black preview.
                    if (arbiter.isClosed()) return@withLock
                    if (generation != null && generation != attachGeneration.get()) return@withLock
                    if (detachedView != null && previewView !== detachedView) return@withLock
                    provider.unbindAll()
                } catch (t: CancellationException) {
                    throw t
                } catch (t: Throwable) {
                    logger?.warn(TAG, "unbindAll during detach failed: ${t.typeDisplayName()}")
                }
                clearBinding()
                previewView = null
                lifecycleOwner = null
                // Close-aware: detach only ever publishes the terminal
                // Unbound state, but funnel it through the guard so a close()
                // racing the detach is never followed by any write.
                arbiter.publishIfActive { _state.value = CameraState.Unbound }
            }
        }
    }

    private fun clearBinding() {
        imageCapture = null
        arbiter.recordBound(null)
        boundView = null
        boundOwner = null
    }

    // -- CameraPort ----------------------------------------------------------

    override suspend fun updateConfig(config: CameraConfig): AppResult<Unit> {
        if (arbiter.isClosed()) return closedFailure()
        // The desired slot is written HERE only — never by capture() or the
        // bind path: a one-shot shoot config must not clobber a config
        // request that arrived mid-capture (capture() used to overwrite
        // desiredConfig, losing the deferred request).
        arbiter.requestConfig(config)
        if (previewView == null || lifecycleOwner == null) {
            // Not attached yet: config is queued and applied by attach().
            return Result.Success(Unit)
        }
        // No mid-capture early-Success: bindInternal queues on bindMutex
        // behind the in-flight shot and applies the config before
        // returning, so Success always means the config was actually
        // applied — never merely deferred (preserving
        // UpdateCameraConfigUseCase's persisted+applied invariant).
        return bindInternal(config)
    }

    override suspend fun capture(config: CameraConfig): AppResult<StoredFile> {
        if (arbiter.isClosed()) {
            return failure("ERR_CAMERA_CLOSED", "Camera controller is closed", updateState = false)
        }
        // Busy FIRST: a second capture must not rebind (which could queue a
        // config change mid-shot) nor touch the state the in-flight capture
        // owns. It is rejected immediately as ERR_CAMERA_BUSY.
        if (!arbiter.beginCapture()) {
            return failure("ERR_CAMERA_BUSY", "A capture is already in progress", updateState = false)
        }
        try {
            // Bind-if-needed + shoot atomically under bindMutex: no detach,
            // flip or rebind can interleave, and the ImageCapture shot with
            // is guaranteed to be the one bound for exactly [config].
            return bindMutex.withLock {
                // NOTE: the capture config is one-shot — it is deliberately
                // NOT written to the desired slot (see [CameraBindArbiter]);
                // doing so used to clobber a config request that arrived
                // mid-capture.
                // Bind-if-needed must be identity-aware, not config-only:
                // attach() can replace view/owner off-mutex (fast
                // navigate-away/back) while its bind queues behind this
                // capture — the shot must never use the use case bound to
                // the previous preview/destroyed owner.
                if (
                    arbiter.boundConfig() != config || imageCapture == null ||
                    boundView !== previewView || boundOwner !== lifecycleOwner
                ) {
                    val bound = withContext(dispatchers.main) { bindLockedBody(config) }
                    if (bound is Result.Failure) {
                        return@withLock Result.Failure(bound.error)
                    }
                }
                val useCase = imageCapture
                if (
                    useCase == null ||
                    boundView !== previewView || boundOwner !== lifecycleOwner
                ) {
                    return@withLock failure(
                        "ERR_CAMERA_NOT_BOUND",
                        "Camera is not bound (no preview attached)",
                    )
                }
                // Close-aware: a close() racing the capture must not be
                // followed by a Capturing resurrection — abort closed instead.
                if (!arbiter.publishIfActive { _state.value = CameraState.Capturing(config) }) {
                    return@withLock closedFailure()
                }
                shootLocked(config, useCase)
            }
        } finally {
            arbiter.endCapture()
            maybeRebindAfterCapture()
        }
    }

    /** One capture attempt; caller holds [bindMutex] and state is Capturing. */
    private suspend fun shootLocked(config: CameraConfig, capture: ImageCapture): AppResult<StoredFile> {
        var tempRef: String? = null
        try {
            // File-store work runs while bindMutex is held (capture atomicity);
            // bound it so one hung store call cannot wedge every later
            // bind/capture/detach behind the mutex for process life.
            val created = try {
                withFileOpTimeout("createTempFile") { fileStore.createTempFile() }
            } catch (t: FileOpTimeoutException) {
                val error = cameraError("ERR_CAMERA_FILE_TIMEOUT", t)
                restoreBoundOrFailed(error)
                return Result.Failure(error)
            }
            tempRef = when (created) {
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

            val promoted = try {
                withFileOpTimeout("promoteTempFile") { fileStore.promoteTempFile(tempRef, MIME_JPEG) }
            } catch (t: FileOpTimeoutException) {
                removeTempQuietly(tempRef)
                val error = cameraError("ERR_CAMERA_FILE_TIMEOUT", t)
                restoreBoundOrFailed(error)
                return Result.Failure(error)
            }
            if (promoted is Result.Failure) {
                removeTempQuietly(tempRef)
                restoreBoundOrFailed(promoted.error)
                return promoted
            }

            // Close-aware: the capture genuinely succeeded (return the
            // promoted file), but a close() racing it must not be followed
            // by a Bound resurrection — skip the state write when closed.
            arbiter.publishIfActive { _state.value = CameraState.Bound(config) }
            return promoted
        } catch (t: Throwable) {
            if (t is CancellationException) {
                // The half-written temp capture must not leak until the
                // stale-temp sweep; remove it best-effort before propagating.
                // (captureToFile also queued an executor-ordered delete.)
                tempRef?.let { removeTempQuietly(it) }
                if (_state.value is CameraState.Capturing) {
                    // Close-aware restore: skip when closed (close() already
                    // set the terminal state).
                    arbiter.publishIfActive {
                        _state.value = arbiter.boundConfig()?.let { CameraState.Bound(it) } ?: CameraState.Unbound
                    }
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
        // Close-aware: a close() racing the capture's failure must not be
        // followed by a Bound/Failed resurrection — skip when closed.
        arbiter.publishIfActive {
            val bound = arbiter.boundConfig()
            _state.value = if (bound != null && imageCapture != null) {
                CameraState.Bound(bound)
            } else {
                CameraState.Failed(error)
            }
        }
    }

    private suspend fun removeTempQuietly(ref: String) {
        try {
            val result = withContext(NonCancellable) {
                withTimeoutOrNull(FILE_OP_TIMEOUT_MS) { fileStore.delete(ref) }
            }
            when {
                result == null ->
                    logger?.warn(TAG, "Temp cleanup timed out after ${FILE_OP_TIMEOUT_MS}ms")
                result is Result.Failure ->
                    logger?.warn(TAG, "Temp cleanup failed: ${result.error.code}")
            }
        } catch (t: Throwable) {
            logger?.warn(TAG, "Temp cleanup threw: ${t.typeDisplayName()}")
        }
    }

    /**
     * Bounds one file-store call made under [bindMutex]. A deadline hit
     * raises [FileOpTimeoutException] (a typed, retryable failure for the
     * caller); genuine parent cancellation still propagates as
     * [CancellationException] via the ensureActive re-check.
     */
    private suspend fun <T> withFileOpTimeout(op: String, block: suspend () -> T): T = try {
        withTimeout(FILE_OP_TIMEOUT_MS) { block() }
    } catch (t: TimeoutCancellationException) {
        currentCoroutineContext().ensureActive()
        throw FileOpTimeoutException(op)
    }

    private class FileOpTimeoutException(op: String) :
        IllegalStateException("$op timed out after ${FILE_OP_TIMEOUT_MS}ms")

    /**
     * Re-applies the desired config after a capture: a one-shot capture may
     * have bound a *different* config than the user's desired one (the slots
     * are separate — see [CameraBindArbiter]), and a bind requested during
     * the capture for a NEW view/owner must not be dropped either.
     */
    private fun maybeRebindAfterCapture() {
        if (arbiter.isClosed()) return
        val desired = arbiter.desiredConfig()
        // Identity, not just config: a bind requested during the capture
        // for a NEW view/owner (same config) must not be dropped here.
        val identityMatches = boundView === previewView && boundOwner === lifecycleOwner
        if (desired == arbiter.boundConfig() && identityMatches && imageCapture != null) return
        if (previewView == null || lifecycleOwner == null) return
        scope.launch { bindInternal(desired) }
    }

    // -- internals ------------------------------------------------------------

    private suspend fun bindInternal(config: CameraConfig): AppResult<Unit> =
        // bindToLifecycle must happen on the main thread, but port callers
        // may be on any dispatcher: confine the whole bind (mutex included).
        if (arbiter.isClosed()) {
            closedFailure()
        } else {
            withContext(dispatchers.main) { bindLocked(config) }
        }

    private suspend fun bindLocked(config: CameraConfig): AppResult<Unit> =
        bindMutex.withLock {
            // No capturing shortcut: a config requested mid-capture queues
            // on bindMutex behind the in-flight shot and is applied before
            // this returns — Success always means applied, never merely
            // deferred. (The desired slot itself is written only by
            // updateConfig; see [CameraBindArbiter].)
            bindLockedBody(config)
        }

    /**
     * Binds for [config]. Caller must hold [bindMutex] and already be
     * on the main dispatcher (CameraX confinement). Includes the identity
     * shortcut (already bound to exactly this target) and the flash-only
     * fast path (mutating `ImageCapture.flashMode` needs no rebind).
     */
    private suspend fun bindLockedBody(config: CameraConfig): AppResult<Unit> {
        if (arbiter.isClosed()) return closedFailure()
        // NOTE: no desired-slot write here — this body is also the capture
        // path's bind-if-needed, and a one-shot shoot config must not
        // clobber the user's desired config (see [CameraBindArbiter]).
        val view = previewView
        val owner = lifecycleOwner
        if (view == null || owner == null) return Result.Success(Unit)

        val bound = arbiter.boundConfig()
        val current = imageCapture
        if (bound != null && current != null && boundView === view && boundOwner === owner) {
            if (bound == config) {
                // Close-aware identity publication: a close() racing this
                // shortcut must not be followed by a Bound resurrection.
                if (!arbiter.publishIfActive { _state.value = CameraState.Bound(config) }) {
                    return closedFailure()
                }
                return Result.Success(Unit)
            }
            if (!CameraMappings.needsFullRebind(bound, config)) {
                // Flash-only change: no unbind/rebind, no preview restart.
                // The bound-slot + state publication (and the flashMode
                // mutation) funnel through the close-aware guard so a close()
                // racing this fast path is never followed by a resurrection.
                val published = arbiter.tryPublishBound(config) {
                    current.flashMode = CameraMappings.flashModeToCaptureMode(config.flashMode)
                    _state.value = CameraState.Bound(config)
                }
                if (!published) return closedFailure()
                return Result.Success(Unit)
            }
        }

        return try {
            val provider = cameraProvider()
            // Re-validate the snapshot after the suspension: attach() may
            // have swapped view/owner meanwhile. Abort as a no-op success —
            // the newer attach's queued bind owns the binding now. (A
            // capture caller re-checks bound identity before shooting.)
            if (arbiter.isClosed()) return closedFailure()
            if (previewView !== view || lifecycleOwner !== owner) return Result.Success(Unit)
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
                    logger?.warn(TAG, "unbindAll after unavailable lens failed: ${t.typeDisplayName()}")
                }
                clearBinding()
                // Close-aware: skip the Failed write when closed.
                arbiter.publishIfActive { _state.value = CameraState.Failed(error) }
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

            // Publish atomically against close(): tryPublishBound re-checks
            // closed under the arbiter lock and runs the field/state
            // assignment inside it, so a close() racing the platform bind
            // can never resurrect Bound after closed.
            val published = arbiter.tryPublishBound(config) {
                imageCapture = capture
                boundView = view
                boundOwner = owner
                _state.value = CameraState.Bound(config)
            }
            if (!published) {
                // close() won the race: unbind what we just bound and fail
                // closed (closedFailure does not touch the state close()
                // already set).
                try {
                    provider.unbindAll()
                } catch (t: Throwable) {
                    logger?.warn(TAG, "unbindAll after close-during-bind failed: ${t.typeDisplayName()}")
                }
                clearBinding()
                return closedFailure()
            }
            Result.Success(Unit)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            // A failed (re)bind may have unbound the previous use cases;
            // forget them so state/capture never refer to dead objects
            // and the next bind attempt is not skipped by the guard above.
            clearBinding()
            val error = cameraError("ERR_CAMERA_BIND_FAILED", t)
            logger?.error(TAG, "Camera bind failed", t)
            // Close-aware: skip the Failed write when closed.
            arbiter.publishIfActive { _state.value = CameraState.Failed(error) }
            Result.Failure(error)
        }
    }

    private suspend fun captureToFile(
        capture: ImageCapture,
        target: File,
    ): AppResult<Unit> {
        // The executor running this capture's write: captured up front so
        // the timeout path can own cleanup of the abandoned executor (see
        // the TimeoutCancellationException branch below).
        val captureExecutor = cameraExecutor
        return try {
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
                            try {
                                captureExecutor.execute { runCatching { target.delete() } }
                            } catch (t: RejectedExecutionException) {
                                // Executor already shut down (close() raced the
                                // cancellation): the stale-temp sweep owns the file.
                                logger?.warn(TAG, "Capture executor rejected cleanup delete")
                            }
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
            // The wedged write may still occupy the single capture thread:
            // abandon that executor (later captures must not queue behind
            // it forever) and forget the use cases so the next bind/capture
            // rebinds fresh ones. A late-landing file from the abandoned
            // write is owned by the stale-temp sweep.
            clearBinding()
            replaceCameraExecutor("Capture executor replaced after timeout (wedged write)")
            // replaceCameraExecutor's shutdownNow DISCARDS the cleanup
            // delete queued by invokeOnCancellation (shutdownNow drops
            // queued tasks), and the caller's immediate delete can run
            // before a late-landing write recreates the temp. Own the
            // cleanup deterministically: a daemon waits for the abandoned
            // executor to drain, then deletes. A write wedged past the
            // bound still leaks to the stale-temp sweep (bounded, rare).
            Thread(
                {
                    try {
                        captureExecutor.awaitTermination(2, TimeUnit.MINUTES)
                    } catch (_: InterruptedException) {
                        // Proceed to the delete regardless.
                    }
                    runCatching { target.delete() }
                },
                "camera-temp-cleanup",
            ).apply { isDaemon = true }.start()
            Result.Failure(cameraError("ERR_CAMERA_CAPTURE_TIMEOUT", t))
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            Result.Failure(cameraError("ERR_CAMERA_CAPTURE_FAILED", t))
        }
    }

    private suspend fun cameraProvider(): ProcessCameraProvider = try {
        withTimeout(PROVIDER_TIMEOUT_MS) {
            val future = ProcessCameraProvider.getInstance(appContext)
            suspendCancellableCoroutine { continuation ->
                // On timeout/cancel the listener stays registered on the
                // process-lived future; clear the retained continuation so
                // a never-completing future cannot accumulate closures.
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
        // Close-aware: a close() racing this failure must not be followed by
        // a Failed resurrection — skip the state write when closed.
        if (updateState) arbiter.publishIfActive { _state.value = CameraState.Failed(error) }
        return Result.Failure(error)
    }

    private fun cameraError(code: String, t: Throwable): AppError = AppError.System(
        code = code,
        // Class name only (mirrors AppError.fromThrowable): CameraX/HAL
        // throwable messages can embed paths and must never surface in the
        // documented PII-free message field.
        message = t.typeDisplayName(),
        subsystem = AppError.Subsystem.CAMERA,
        cause = t,
    )

    private class NamedDaemonThreadFactory : ThreadFactory {
        override fun newThread(runnable: Runnable): Thread =
            Thread(runnable, "CameraCaptureIo").apply { isDaemon = true }
    }

    private companion object {
        const val TAG = "CameraController"
        const val MIME_JPEG = "image/jpeg"

        /** A takePicture that never calls back must not wedge the camera busy. */
        const val CAPTURE_TIMEOUT_MS = 30_000L

        /** Provider acquisition must not hang the bind mutex forever. */
        const val PROVIDER_TIMEOUT_MS = 10_000L

        /** A file-store call under bindMutex must not wedge it forever. */
        const val FILE_OP_TIMEOUT_MS = 15_000L

        /** Still-image ceiling (~12 MP) enforced via resolution selector. */
        const val MAX_CAPTURE_WIDTH_PX = 4032
        const val MAX_CAPTURE_HEIGHT_PX = 3024
    }
}
