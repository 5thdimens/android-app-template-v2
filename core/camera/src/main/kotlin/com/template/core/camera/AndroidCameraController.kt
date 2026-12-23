package com.template.core.camera

import android.content.Context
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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

/** Internal deterministic timeout seam; production defaults match the former controller constants. */
internal data class CameraControllerTimeouts(
    val captureMs: Long = 30_000L,
    val providerMs: Long = 10_000L,
    val fileOpMs: Long = 15_000L,
)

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
 *  - [capture] acquires the busy flag FIRST (a second capture is rejected as
 *    busy without touching state or rebinding), then performs bind-if-needed
 *    + shoot while HOLDING [bindMutex]. A concurrent detach, lens flip or
 *    config change queues behind the in-flight shot instead of unbinding the
 *    `ImageCapture` being written to or shooting with a stale config.
 *  - Attachment and binding identities are immutable tokens, not independent
 *    view/owner reads. Every provider/file-store suspension is followed by an
 *    identity check; the final rotation + takePicture invocation is a short
 *    arbiter-critical-section so attach/close cannot replace the identity
 *    between that check and the asynchronous CameraX call. Rotation is read
 *    from the token's view, never from a newer attachment.
 *  - A failed capture restores [CameraState.Bound] when the same camera is
 *    still bound (the error is returned to the caller; the preview is fine);
 *    [CameraState.Failed] is reserved for bind failures / not-bound.
 *  - Config slots and close-vs-publication arbitration live in
 *    [CameraBindArbiter]. Attachment, desired-config mutation, bound-slot and
 *    state publication all use its lock, so close is linearizable against
 *    them without acquiring bindMutex or doing disk/provider waits on main.
 *  - Timeouts have an owned wrapper. A [TimeoutCancellationException] from a
 *    caller's parent job is rethrown before any internal-timeout cleanup,
 *    executor replacement, or timeout error mapping/publication. The existing
 *    ordinary-cancellation temp/Bound restoration still runs.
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
    private var platform: CameraPlatform = CameraXPlatform(appContext)
    private var timeouts: CameraControllerTimeouts = CameraControllerTimeouts()
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)

    /**
     * Internal fake-platform seam. The public constructor always installs
     * [CameraXPlatform]; module tests use this secondary constructor before
     * attaching, so no CameraX shadows or final-class mocks are needed.
     */
    internal constructor(
        context: Context,
        fileStore: FileStorePort,
        dispatchers: DispatcherProvider,
        logger: Logger?,
        platform: CameraPlatform,
        timeouts: CameraControllerTimeouts = CameraControllerTimeouts(),
    ) : this(context, fileStore, dispatchers, logger) {
        this.platform = platform
        this.timeouts = timeouts
    }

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
        // platform's isDone-only unbind never waits for provider init.
        //
        // markClosed runs teardown under the same arbiter lock as attach,
        // config, bound and state mutations. A mutation either completes
        // before this teardown (and is cleared) or is refused outright.
        if (!arbiter.markClosed {
            clearBinding()
            currentAttachment = null
            _state.value = CameraState.Unbound
        }) return
        runCatching {
            ContextCompat.getMainExecutor(appContext).execute {
                runCatching { platform.unbindAllIfReady() }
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

    /** Immutable desired attachment; one volatile read cannot mix view/owner. */
    private data class Attachment(
        val view: PreviewView,
        val owner: LifecycleOwner,
        val generation: Int,
    )

    /** Immutable identity of the use case actually bound by CameraX. */
    private data class BoundCapture(
        val attachment: Attachment,
        val useCase: CameraBinding,
    )

    /** The complete identity a capture must retain across every suspension. */
    private data class CaptureSession(
        val attachment: Attachment,
        val binding: BoundCapture,
        val config: CameraConfig,
    )

    @Volatile
    private var currentAttachment: Attachment? = null

    @Volatile
    private var currentBinding: BoundCapture? = null

    // Read-only compatibility view for the state machine below. All writes
    // go through the immutable tokens and the arbiter lock.
    private val imageCapture: CameraBinding?
        get() = currentBinding?.useCase

    // -- preview attachment (called by CameraPreview composable) ----------

    override fun attach(previewView: PreviewView, lifecycleOwner: LifecycleOwner): Int {
        // Terminal after close(): recording fields / returning a generation
        // for a bind that can never run would resurrect a dead instance.
        // The closed check and both identity fields + generation are one
        // arbiter critical section, so close cannot interleave between them.
        val generation = arbiter.tryPublishAttachment {
            val next = attachGeneration.incrementAndGet()
            currentAttachment = Attachment(previewView, lifecycleOwner, next)
            next
        } ?: return attachGeneration.get()
        // If close wins immediately after publication, it clears the token
        // and cancels this scope; the launched bind then fails closed.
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
                if (!detachIdentityMatches(detachedView, generation)) return@withLock
                try {
                    val provider = cameraProvider()
                    // RE-validate after the provider suspension: attach() is
                    // not mutex-guarded and may have replaced view/owner (and
                    // bumped the generation) while provider acquisition awaited.
                    if (!detachIdentityMatches(detachedView, generation)) return@withLock
                    provider.unbindAll()
                } catch (t: CancellationException) {
                    throw t
                } catch (t: Throwable) {
                    currentCoroutineContext().ensureActive()
                    logger?.warn(TAG, "unbindAll during detach failed: ${t.typeDisplayName()}")
                }
                currentCoroutineContext().ensureActive()
                // The final selector check + field/state mutation is atomic
                // against attach and close. Null selectors retain their
                // original "detach whatever is current" meaning.
                arbiter.tryRunIfActive {
                    if (!detachIdentityMatches(detachedView, generation)) {
                        return@tryRunIfActive false
                    }
                    clearBinding()
                    currentAttachment = null
                    _state.value = CameraState.Unbound
                    true
                }
            }
        }
    }

    private fun detachIdentityMatches(detachedView: PreviewView?, generation: Int?): Boolean {
        if (arbiter.isClosed()) return false
        if (generation != null && generation != attachGeneration.get()) return false
        if (detachedView != null && currentAttachment?.view !== detachedView) return false
        return true
    }

    private fun clearBinding() {
        // clearBound always clears, including during close teardown, and
        // serializes the field write with bind publication.
        arbiter.clearBound { currentBinding = null }
    }

    // -- CameraPort ----------------------------------------------------------

    override suspend fun updateConfig(config: CameraConfig): AppResult<Unit> {
        currentCoroutineContext().ensureActive()
        // Recording the desired config and snapshotting the attachment are
        // one close/attach-linearized action. In particular, do not perform
        // an isClosed check here and write the slot afterwards: close could
        // win in between and this method would still return Success for a
        // mutation on a terminal controller.
        var snapshot: Attachment? = null
        if (!arbiter.requestConfigAnd(config) { snapshot = currentAttachment }) {
            return closedFailure()
        }
        val attachment = snapshot
        if (attachment == null) {
            // Not attached yet: config is queued and applied by attach().
            // Recheck close after the locked snapshot; a request starting
            // after close is refused by requestConfigAnd above.
            if (arbiter.isClosed()) return closedFailure()
            return Result.Success(Unit)
        }
        // No mid-capture early-Success: bindInternal queues on bindMutex
        // behind the in-flight shot and applies the config before returning.
        return bindInternal(config)
    }

    override suspend fun capture(config: CameraConfig): AppResult<StoredFile> {
        currentCoroutineContext().ensureActive()
        // Busy and closed are acquired in one arbiter critical section. A
        // second capture must not rebind or touch the in-flight capture.
        if (!arbiter.beginCapture()) {
            return if (arbiter.isClosed()) {
                closedFailure()
            } else {
                failure("ERR_CAMERA_BUSY", "A capture is already in progress", updateState = false)
            }
        }
        try {
            // Bind-if-needed + shoot atomically under bindMutex: no detach,
            // flip or rebind can interleave. Attachment itself remains
            // off-mutex, so every later suspension revalidates its token.
            return bindMutex.withLock {
                val initialAttachment = currentAttachment
                val initialBinding = currentBinding
                if (
                    initialAttachment == null || initialBinding == null ||
                    arbiter.boundConfig() != config ||
                    initialBinding.attachment !== initialAttachment
                ) {
                    val bound = withContext(dispatchers.main) { bindLockedBody(config) }
                    currentCoroutineContext().ensureActive()
                    if (bound is Result.Failure) {
                        return@withLock Result.Failure(bound.error)
                    }
                }

                val attachment = currentAttachment
                val binding = currentBinding
                if (
                    attachment == null || binding == null ||
                    binding.attachment !== attachment ||
                    arbiter.boundConfig() != config
                ) {
                    // Preserve the original never-attached failure/state
                    // contract, but do not publish an old identity's failure
                    // over a newer attach/detach.
                    if (initialAttachment == null && currentAttachment == null && !arbiter.isClosed()) {
                        return@withLock failure(
                            "ERR_CAMERA_NOT_BOUND",
                            "Camera is not bound (no preview attached)",
                        )
                    }
                    return@withLock staleCaptureFailure()
                }
                val session = CaptureSession(attachment, binding, config)
                // Capturing publication and its identity precondition are
                // atomic against attach/close.
                val published = arbiter.tryRunIfActive {
                    if (!isCaptureIdentityCurrent(session)) return@tryRunIfActive false
                    _state.value = CameraState.Capturing(config)
                    true
                }
                if (!published) return@withLock staleCaptureFailure()
                shootLocked(session)
            }
        } finally {
            arbiter.endCapture()
            // Even after caller cancellation/deadline, restore the desired
            // config when the controller is still open and attached. The
            // rebind runs on the controller scope and is itself guarded by
            // closed/identity checks.
            maybeRebindAfterCapture()
        }
    }

    private fun staleCaptureFailure(): AppResult<Nothing> {
        if (arbiter.isClosed()) return closedFailure()
        return failure(
            "ERR_CAMERA_NOT_BOUND",
            "Camera is not bound (no preview attached)",
            updateState = false,
        )
    }

    private fun isAttachmentCurrent(attachment: Attachment): Boolean =
        !arbiter.isClosed() && currentAttachment === attachment

    private fun isCaptureIdentityCurrent(session: CaptureSession): Boolean =
        isAttachmentCurrent(session.attachment) &&
            session.binding.attachment === session.attachment &&
            currentBinding === session.binding

    /** One capture attempt; caller holds [bindMutex] and state is Capturing. */
    private suspend fun shootLocked(session: CaptureSession): AppResult<StoredFile> {
        val config = session.config
        var tempRef: String? = null
        var promotedRef: String? = null
        try {
            if (!isCaptureIdentityCurrent(session)) return staleCaptureFailure()
            // File-store work runs while bindMutex is held (capture atomicity);
            // bound it so one hung store call cannot wedge every later
            // bind/capture/detach behind the mutex for process life.
            val created = try {
                withFileOpTimeout("createTempFile") {
                    fileStore.createTempFile().also { result ->
                        // Record ownership inside the timeout block before any
                        // post-result cancellation check can throw.
                        if (result is Result.Success) tempRef = result.value
                    }
                }
            } catch (t: FileOpTimeoutException) {
                tempRef?.let { removeTempQuietly(it) }
                tempRef = null
                currentCoroutineContext().ensureActive()
                if (!isCaptureIdentityCurrent(session)) return staleCaptureFailure()
                val error = cameraError("ERR_CAMERA_FILE_TIMEOUT", t)
                restoreBoundOrFailed(error, session.attachment)
                return Result.Failure(error)
            }

            // This check is deliberately immediately after the file-store
            // suspension and before consuming its result or taking a picture.
            currentCoroutineContext().ensureActive()
            if (!isCaptureIdentityCurrent(session)) {
                if (created is Result.Success) removeTempQuietly(created.value)
                return staleCaptureFailure()
            }
            val ref = when (created) {
                is Result.Success -> created.value
                is Result.Failure -> {
                    restoreBoundOrFailed(created.error, session.attachment)
                    return created
                }
            }
            tempRef = ref

            // Recheck at the shoot boundary as well; captureToFile repeats the
            // check on main immediately before rotation and takePicture.
            if (!isCaptureIdentityCurrent(session)) {
                removeTempQuietly(ref)
                return staleCaptureFailure()
            }
            val captured = captureToFile(session, File(ref))
            if (captured is Result.Failure) {
                // On timeout the CameraX write may still land late; the
                // executor-ordered delete queued in captureToFile removes
                // the recreated file after the write. This immediate delete
                // covers the ordinary (non-timeout) failure paths.
                removeTempQuietly(ref)
                currentCoroutineContext().ensureActive()
                restoreBoundOrFailed(captured.error, session.attachment)
                return captured
            }

            // The CameraX callback was another suspension. Do not promote or
            // publish into a newer attachment if it changed during the write.
            currentCoroutineContext().ensureActive()
            if (!isCaptureIdentityCurrent(session)) {
                removeTempQuietly(ref)
                return staleCaptureFailure()
            }
            val promoted = try {
                withFileOpTimeout("promoteTempFile") {
                    fileStore.promoteTempFile(ref, MIME_JPEG).also { result ->
                        // Promotion moves the file into media storage; record
                        // the destination before any post-result cancellation
                        // check so cleanup can remove it if delivery is lost.
                        if (result is Result.Success) promotedRef = result.value.ref
                    }
                }
            } catch (t: FileOpTimeoutException) {
                removeTempQuietly(ref)
                tempRef = null
                promotedRef?.let { removeTempQuietly(it) }
                promotedRef = null
                currentCoroutineContext().ensureActive()
                if (!isAttachmentCurrent(session.attachment)) return staleCaptureFailure()
                val error = cameraError("ERR_CAMERA_FILE_TIMEOUT", t)
                restoreBoundOrFailed(error, session.attachment)
                return Result.Failure(error)
            }
            // Revalidate after the second file-store suspension before any
            // state publication. A genuinely promoted file is still returned
            // if close/attach raced the already-started capture; only the stale
            // state write is suppressed.
            currentCoroutineContext().ensureActive()
            if (promoted is Result.Failure) {
                removeTempQuietly(ref)
                restoreBoundOrFailed(promoted.error, session.attachment)
                return promoted
            }
            arbiter.tryRunIfActive {
                if (!isCaptureIdentityCurrent(session)) return@tryRunIfActive false
                _state.value = CameraState.Bound(config)
                true
            }
            return promoted
        } catch (t: Throwable) {
            if (t is CancellationException) {
                // This is the controller's existing ordinary-cancellation
                // path, not owned-timeout handling: owned timeouts are wrapped
                // and returned above, while caller cancellation propagates
                // after the established best-effort temp/Bound cleanup. No
                // binding clear, executor replacement or timeout error mapping
                // is performed for a caller deadline.
                tempRef?.let { removeTempQuietly(it) }
                promotedRef?.let { removeTempQuietly(it) }
                arbiter.tryRunIfActive {
                    if (!isAttachmentCurrent(session.attachment)) return@tryRunIfActive false
                    if (_state.value is CameraState.Capturing) {
                        _state.value = arbiter.boundConfig()?.let { CameraState.Bound(it) }
                            ?: CameraState.Unbound
                    }
                    true
                }
                throw t
            }
            val error = cameraError("ERR_CAMERA_CAPTURE_FAILED", t)
            restoreBoundOrFailed(error, session.attachment)
            return Result.Failure(error)
        }
    }

    /**
     * After a failed capture the preview is usually still bound and usable:
     * restore [CameraState.Bound] so the user can simply retake. Reserve
     * [CameraState.Failed] for cases where there is nothing bound to shoot
     * with (bind failures set it directly in [bindLockedBody]). If an attach
     * replaced the token, the old capture must not publish over the new one.
     */
    private fun restoreBoundOrFailed(error: AppError, attachment: Attachment) {
        arbiter.tryRunIfActive {
            if (!isAttachmentCurrent(attachment)) {
                return@tryRunIfActive false
            }
            val bound = arbiter.boundConfig()
            _state.value = if (bound != null && imageCapture != null) {
                CameraState.Bound(bound)
            } else {
                CameraState.Failed(error)
            }
            true
        }
    }

    private suspend fun removeTempQuietly(ref: String) {
        try {
            val result = withContext(NonCancellable) {
                withTimeoutOrNull(timeouts.fileOpMs) { fileStore.delete(ref) }
            }
            when {
                result == null ->
                    logger?.warn(TAG, "Temp cleanup timed out after ${timeouts.fileOpMs}ms")
                result is Result.Failure ->
                    logger?.warn(TAG, "Temp cleanup failed: ${result.error.code}")
            }
        } catch (t: Throwable) {
            logger?.warn(TAG, "Temp cleanup threw: ${t.typeDisplayName()}")
        }
    }

    /**
     * Bounds one file-store call made under [bindMutex]. Only the timeout
     * created by this function is converted to [FileOpTimeoutException];
     * parent/caller cancellation is rethrown by [withOwnedTimeout].
     */
    private suspend fun <T> withFileOpTimeout(op: String, block: suspend () -> T): T = try {
        withOwnedTimeout(timeouts.fileOpMs, block)
    } catch (t: InternalTimeoutException) {
        // Cancellation may have raced the internal deadline after the first
        // ownership check. Never turn that caller cancellation into a result.
        currentCoroutineContext().ensureActive()
        throw FileOpTimeoutException(op, timeouts.fileOpMs, t.cause ?: t)
    }

    /**
     * Runs [block] under a child deadline and wraps only that child's timeout.
     * [withTimeoutOrNull] performs the coroutine-identity check for us: it
     * returns null for its OWN deadline but rethrows a nested/parent (or a
     * directly thrown) [TimeoutCancellationException]. The non-null wrapper
     * distinguishes a legitimate null result from that owned-timeout null.
     * Parent/current-context ensureActive checks close the race where caller
     * cancellation arrives just as the owned deadline fires.
     */
    private suspend fun <T> withOwnedTimeout(timeoutMs: Long, block: suspend () -> T): T {
        val parentJob = currentCoroutineContext()[Job]
        val observedTimeout = AtomicReference<TimeoutCancellationException?>()
        val outcome = try {
            withTimeoutOrNull(timeoutMs) {
                try {
                    OwnedTimeoutValue(block())
                } catch (t: TimeoutCancellationException) {
                    // Preserve the original cause for the existing typed
                    // errors, then let withTimeoutOrNull decide ownership.
                    observedTimeout.set(t)
                    throw t
                }
            }
        } catch (t: TimeoutCancellationException) {
            // Not this wrapper's deadline: caller/parent cancellation (or a
            // platform-thrown timeout) must propagate without internal cleanup.
            throw t
        }
        if (outcome != null) {
            currentCoroutineContext().ensureActive()
            return outcome.value
        }

        parentJob?.ensureActive()
        currentCoroutineContext().ensureActive()
        throw InternalTimeoutException(timeoutMs, observedTimeout.get())
    }

    private class OwnedTimeoutValue<T>(val value: T)

    private class InternalTimeoutException(
        timeoutMs: Long,
        cause: Throwable?,
    ) : IllegalStateException("Timed out after ${timeoutMs}ms", cause)

    private class FileOpTimeoutException(op: String, timeoutMs: Long, cause: Throwable) :
        IllegalStateException("$op timed out after ${timeoutMs}ms", cause)

    /**
     * Re-applies the desired config after a capture: a one-shot capture may
     * have bound a *different* config than the user's desired one (the slots
     * are separate — see [CameraBindArbiter]), and a bind requested during
     * the capture for a NEW view/owner must not be dropped either.
     */
    private fun maybeRebindAfterCapture() {
        if (arbiter.isClosed()) return
        val desired = arbiter.desiredConfig()
        val attachment = currentAttachment ?: return
        val identityMatches = currentBinding?.attachment === attachment && imageCapture != null
        if (desired == arbiter.boundConfig() && identityMatches) return
        scope.launch { bindInternal(desired) }
    }

    // -- internals ------------------------------------------------------------

    private suspend fun bindInternal(config: CameraConfig): AppResult<Unit> {
        // bindToLifecycle must happen on the main thread, but port callers
        // may be on any dispatcher: confine the whole bind (mutex included).
        if (arbiter.isClosed()) return closedFailure()
        val result = withContext(dispatchers.main) { bindLocked(config) }
        // Do not return a bind result after the caller's cancellation won.
        currentCoroutineContext().ensureActive()
        return result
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
        // Snapshot under the arbiter lock so close cannot turn the null
        // (never-attached) shortcut into a false Success after terminal close.
        var snapshot: Attachment? = null
        if (!arbiter.publishIfActive { snapshot = currentAttachment }) return closedFailure()
        val attachment = snapshot
        if (attachment == null) {
            // The snapshot and this decision must not straddle a terminal
            // close: never-attached Success is only valid while still active.
            if (arbiter.isClosed()) return closedFailure()
            return Result.Success(Unit)
        }
        val view = attachment.view
        val owner = attachment.owner

        val bound = arbiter.boundConfig()
        val current = currentBinding
        if (bound != null && current != null && current.attachment === attachment) {
            if (bound == config) {
                val published = arbiter.tryRunIfActive {
                    if (currentAttachment !== attachment || currentBinding !== current) {
                        return@tryRunIfActive false
                    }
                    _state.value = CameraState.Bound(config)
                    true
                }
                if (!published) {
                    return if (arbiter.isClosed()) closedFailure() else Result.Success(Unit)
                }
                return Result.Success(Unit)
            }
            if (!CameraMappings.needsFullRebind(bound, config)) {
                // Flash-only change: no unbind/rebind, no preview restart.
                // Identity, bound-slot, flash mutation and state publication
                // are one close/attach-aware critical section.
                val published = arbiter.tryPublishBoundIf(
                    config,
                    { currentAttachment === attachment && currentBinding === current },
                ) {
                    current.useCase.setFlashMode(config)
                    // A platform setter is external code and may re-enter
                    // client callbacks. Do not write Bound after a re-entrant
                    // close or attachment replacement.
                    if (!arbiter.isClosed() && currentAttachment === attachment && currentBinding === current) {
                        _state.value = CameraState.Bound(config)
                    }
                }
                if (!published || arbiter.isClosed()) {
                    return if (arbiter.isClosed()) closedFailure() else Result.Success(Unit)
                }
                return Result.Success(Unit)
            }
        }

        return try {
            val provider = cameraProvider()
            // Re-validate the snapshot after the suspension: attach() may
            // have swapped the immutable token meanwhile. Abort as a no-op
            // success — the newer attach's queued bind owns the binding now.
            if (arbiter.isClosed()) return closedFailure()
            if (currentAttachment !== attachment) {
                return if (arbiter.isClosed()) closedFailure() else Result.Success(Unit)
            }

            if (!provider.hasCamera(config)) {
                val error = AppError.System(
                    code = "ERR_CAMERA_UNAVAILABLE",
                    message = "No camera available for lens facing ${config.lensFacing}",
                    subsystem = AppError.Subsystem.CAMERA,
                )
                // Do not hold the arbiter lock across a CameraX call. The
                // bindMutex still excludes a newer platform bind; the final
                // identity/close check below decides whether this old failure
                // may clear state after unbindAll returns.
                try {
                    provider.unbindAll()
                } catch (t: Throwable) {
                    logger?.warn(TAG, "unbindAll after unavailable lens failed: ${t.typeDisplayName()}")
                }
                val handled = arbiter.tryRunIfActive {
                    if (currentAttachment !== attachment) return@tryRunIfActive false
                    clearBinding()
                    _state.value = CameraState.Failed(error)
                    true
                }
                if (!handled) {
                    return if (arbiter.isClosed()) closedFailure() else Result.Success(Unit)
                }
                return Result.Failure(error)
            }

            // hasCamera is external code too; do not enter bind if it
            // re-entrantly closed or replaced the attachment.
            if (arbiter.isClosed()) return closedFailure()
            if (currentAttachment !== attachment) {
                return if (arbiter.isClosed()) closedFailure() else Result.Success(Unit)
            }
            // Platform bind is non-suspending, but attach/close can still run
            // on another thread. tryPublishBoundIf repeats the identity check
            // under the arbiter lock before retaining this use case.
            val capture = provider.bind(view, owner, config)
            val published = arbiter.tryPublishBoundIf(
                config,
                { currentAttachment === attachment },
            ) {
                currentBinding = BoundCapture(attachment, capture)
                _state.value = CameraState.Bound(config)
            }
            if (!published) {
                // Close or a newer attach won: unbind what we just bound and
                // never publish it. A newer attach's queued bind owns any
                // subsequent binding; close has already cleared the fields.
                try {
                    provider.unbindAll()
                } catch (t: Throwable) {
                    logger?.warn(TAG, "unbindAll after stale/close-during-bind failed: ${t.typeDisplayName()}")
                }
                if (arbiter.isClosed()) {
                    clearBinding()
                    return closedFailure()
                }
                return Result.Success(Unit)
            }
            Result.Success(Unit)
        } catch (t: Throwable) {
            // An owned provider timeout may have been mapped just before the
            // caller's cancellation arrived. Preserve a direct cancellation
            // exception; for ordinary bind failures, forget any use cases that
            // may already have been unbound before checking cancellation or
            // identity so a cancelled/failed bind can never leave a dead
            // binding behind.
            if (t is CancellationException) throw t
            clearBinding()
            val error = cameraError("ERR_CAMERA_BIND_FAILED", t)
            try {
                currentCoroutineContext().ensureActive()
            } catch (cancelled: CancellationException) {
                // clearBinding may have cleared a previously Bound binding
                // just as the caller was cancelled; do not leave state
                // claiming Bound with no bound use case behind it.
                arbiter.tryRunIfActive {
                    if (currentAttachment !== attachment) return@tryRunIfActive false
                    _state.value = CameraState.Failed(error)
                    true
                }
                throw cancelled
            }
            if (arbiter.isClosed()) return closedFailure()
            if (currentAttachment !== attachment) return Result.Success(Unit)
            logger?.error(TAG, "Camera bind failed", t)
            // Do not let an old identity's failure overwrite a newer attach.
            arbiter.tryRunIfActive {
                if (currentAttachment !== attachment) return@tryRunIfActive false
                _state.value = CameraState.Failed(error)
                true
            }
            Result.Failure(error)
        }
    }

    private suspend fun captureToFile(
        session: CaptureSession,
        target: File,
    ): AppResult<Unit> {
        val capture = session.binding.useCase
        // The executor running this capture's write: captured up front so
        // the owned-timeout path can own cleanup of the abandoned executor.
        val captureExecutor = cameraExecutor
        return try {
            withOwnedTimeout(timeouts.captureMs) {
                // CameraX requires takePicture to be invoked on the main
                // thread; the actual encoding/writing runs on cameraExecutor.
                withContext(dispatchers.main) {
                    val captureJob = currentCoroutineContext()[Job]
                    suspendCancellableCoroutine<AppResult<Unit>> { continuation ->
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

                        var actionError: Throwable? = null
                        val started = try {
                            // Check identity before rotation and again after
                            // the setter. attach/close use the same arbiter
                            // lock, so neither can replace the token between
                            // the final check and the async call.
                            arbiter.tryRunIfActive {
                                if (
                                    !continuation.isActive || captureJob?.isActive == false ||
                                    !isCaptureIdentityCurrent(session)
                                ) {
                                    return@tryRunIfActive false
                                }
                                // Read rotation from the SAME immutable token,
                                // never from the currently attached view.
                                capture.targetRotation = platform.rotation(session.attachment.view)
                                // Rotation/setter implementations can call back
                                // into client code. Revalidate immediately before
                                // takePicture too, so that callback cannot open a
                                // stale-identity window.
                                if (
                                    !continuation.isActive || captureJob?.isActive == false ||
                                    !isCaptureIdentityCurrent(session)
                                ) {
                                    return@tryRunIfActive false
                                }
                                capture.takePicture(
                                    target,
                                    captureExecutor,
                                    object : CameraBinding.Callback {
                                        override fun onSuccess() {
                                            if (continuation.isActive) {
                                                continuation.resume(Result.Success(Unit))
                                            }
                                        }

                                        override fun onError(error: Throwable) {
                                            if (continuation.isActive) {
                                                continuation.resumeWithException(error)
                                            }
                                        }
                                    },
                                )
                                true
                            }
                        } catch (t: Throwable) {
                            actionError = t
                            false
                        }
                        val error = actionError
                        when {
                            error != null -> {
                                if (continuation.isActive) {
                                    continuation.resumeWithException(error)
                                }
                            }
                            !started -> {
                                if (continuation.isActive) {
                                    continuation.resume(staleCaptureFailure())
                                }
                            }
                        }
                    }
                }
            }
        } catch (t: InternalTimeoutException) {
            // Check again after ownership was established: if the caller's
            // deadline raced us, propagate it without clearBinding, executor
            // replacement, cleanup-thread creation, or error publication.
            currentCoroutineContext().ensureActive()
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
            Result.Failure(cameraTimeoutError("ERR_CAMERA_CAPTURE_TIMEOUT", t))
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            if (arbiter.isClosed()) return closedFailure()
            if (!isCaptureIdentityCurrent(session)) return staleCaptureFailure()
            Result.Failure(cameraError("ERR_CAMERA_CAPTURE_FAILED", t))
        }
    }

    private suspend fun cameraProvider(): CameraProvider = try {
        withOwnedTimeout(timeouts.providerMs) { platform.provider() }
    } catch (t: InternalTimeoutException) {
        // A hung HAL/init must fail the bind (typed, retryable) instead of
        // wedging every later bind/detach/capture behind bindMutex forever.
        // Parent cancellation was already rethrown by withOwnedTimeout.
        currentCoroutineContext().ensureActive()
        throw IllegalStateException(
            "Camera provider timed out after ${timeouts.providerMs}ms",
            t.cause ?: t,
        )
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

    /** Preserve the former TimeoutCancellationException display/cause contract. */
    private fun cameraTimeoutError(code: String, t: InternalTimeoutException): AppError = AppError.System(
        code = code,
        message = "TimeoutCancellationException",
        subsystem = AppError.Subsystem.CAMERA,
        cause = t.cause ?: t,
    )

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
    }
}
