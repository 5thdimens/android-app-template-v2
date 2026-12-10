package com.template.feature.media.camera

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.camera.PreviewController
import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.Result
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.CameraState
import com.template.domain.camera.port.CameraPort
import com.template.domain.camera.port.CameraPreferencesPort
import com.template.domain.camera.usecase.CapturePhotoUseCase
import com.template.domain.camera.usecase.UpdateCameraConfigUseCase
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.usecase.EnsureCameraPermissionUseCase
import com.template.feature.media.common.userFacingKeyOrGeneric
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class CameraUiState(
    val permission: PermissionState = PermissionState.NotDetermined,
    /**
     * False until the first authoritative permission check completes (or a
     * non-NotDetermined state arrives via observe). While false the UI shows
     * a loading state — never the purpose screen — so granted users don't
     * flash "Camera access / Continue" on every camera entry.
     */
    val permissionResolved: Boolean = false,
    /** True when the last check/observe failed: UI offers a retry. */
    val permissionFailed: Boolean = false,
    val camera: CameraState = CameraState.Unbound,
    val config: CameraConfig = CameraConfig(),
    /** False until persisted prefs first emit; flip/flash buttons stay disabled until then. */
    val prefsLoaded: Boolean = false,
    val errorKey: String? = null,
    /** Monotonic sequence bumped on EVERY failure so identical consecutive errors still show. */
    val errorSeq: Long = 0,
    /** Set after a successful capture; the UI navigates to the detail screen. */
    val capturedMediaId: String? = null,
    /**
     * True from the synchronous tap until the capture settles. Unlike
     * [isCapturing] (derived from the asynchronously collected port state,
     * which lags while binding), this flips IMMEDIATELY — Back handling and
     * control enablement key off it so an early Back cannot cancel a
     * not-yet-Capturing shot.
     */
    val isCaptureInFlight: Boolean = false,
) {
    val isGranted: Boolean get() = permission is PermissionState.Granted
    val isCapturing: Boolean get() = camera is CameraState.Capturing
}

/**
 * In-app camera (UDF state machine):
 *
 * ```
 * NotDetermined ──(rationale shown)──▶ system dialog ──granted──▶ preview
 *        ▲                                  │
 *        └── Denied(canAskAgain) ◀──denied──┘
 * Denied(!canAskAgain) ──▶ Settings deep-link (UI effect)
 * ```
 *
 * The system dialog itself is launched by the screen (Activity Result
 * contract); this ViewModel owns status, config, and capture.
 *
 * Permission refreshes (initial check, resume checks, dialog results,
 * observe emissions) are serialized on [permissionMutex] and applied to
 * state inside the lock, so a stale resume check can never overwrite a
 * fresher dialog outcome (and vice versa). A terminal observe/check failure
 * is recoverable in place via [retryPermission] (re-collect + re-check)
 * instead of requiring the user to leave and re-enter the camera.
 */
class CameraViewModel(
    private val ensurePermission: EnsureCameraPermissionUseCase,
    private val capturePhoto: CapturePhotoUseCase,
    private val updateCameraConfig: UpdateCameraConfigUseCase,
    private val cameraPreferences: CameraPreferencesPort,
    private val cameraPort: CameraPort,
    /**
     * Resolves the CameraX preview controller (interface) for the preview
     * widget. Lazy so the ViewModel stays unit-testable without an Android
     * Context; the screen only touches this when the preview is composed.
     * The feature never references the concrete controller class.
     */
    private val cameraControllerProvider: () -> PreviewController,
) : ViewModel() {

    val cameraController: PreviewController by lazy { cameraControllerProvider() }

    private val _state = MutableStateFlow(CameraUiState())
    val state: StateFlow<CameraUiState> = _state.asStateFlow()

    /** Synchronous in-flight guard: [CameraUiState.isCapturing] lags behind the port state flow. */
    private var captureInFlight = false

    /**
     * Conflated config-apply pipeline: rapid taps enqueue into a single
     * worker that always applies the *latest* requested config (each tap
     * already composes onto [lastRequestedConfig], so skipping intermediate
     * values loses nothing) instead of launching one queued persist+apply
     * per tap behind a mutex.
     */
    private val configRequests = Channel<CameraConfig>(Channel.CONFLATED)

    /**
     * Coalescing flags for permission refreshes (see [schedulePermissionRefresh]).
     * Guarded by [permissionRefreshLock] (short, non-suspending critical
     * sections) so the coalescing decision is correct on any calling thread,
     * not just by unstated main-confinement.
     */
    private val permissionRefreshLock = Any()
    private var permissionRefreshInFlight = false
    private var permissionRefreshPending = false

    /** Serializes permission refreshes + state application (see class doc). */
    private val permissionMutex = Mutex()

    private var permissionObserveJob: Job? = null

    /** Set once any authoritative check/record completed successfully. */
    private var permissionCheckCompleted = false

    /** Last requested config, updated synchronously so rapid taps compose correctly. */
    private var lastRequestedConfig: CameraConfig = CameraConfig()

    /**
     * Truth from the worker's perspective: the last config that was both
     * persisted AND applied (worker success), or the seeded persisted value.
     * UI config always reflects this — never an unapplied request.
     */
    private var lastAppliedConfig: CameraConfig = CameraConfig()

    /** True once the user has requested a config flip/cycle from this ViewModel
     *  that has not (yet) been rolled back to [lastAppliedConfig]. */
    private var hasRequestedConfig = false

    /** Last collector failure code already surfaced (dedupe across restarts). */
    private var lastPrefsErrorCode: String? = null
    private var lastCameraStateErrorCode: String? = null

    /** False until persisted prefs first emit; taps before that would compose from the default, not the saved config. */
    private var prefsLoaded = false

    init {
        schedulePermissionRefresh()
        startObservingPermission()
        viewModelScope.launch { collectPrefsLoop() }
        viewModelScope.launch { collectCameraStateLoop() }
        viewModelScope.launch {
            for (config in configRequests) {
                try {
                    applyConfigBlocking(config)
                } catch (t: CancellationException) {
                    throw t
                } catch (t: Exception) {
                    // Per-item guard: use cases contain ordinary failures as
                    // Result, but any unexpected escape must not kill the
                    // only worker and orphan the channel (taps would become
                    // silent no-ops until VM recreation). Errors propagate.
                    if (config == lastRequestedConfig) {
                        lastRequestedConfig = lastAppliedConfig
                        hasRequestedConfig = false
                    }
                    val error = AppError.System(
                        code = "ERR_CAMERA_CONFIG_APPLY_FAILED",
                        message = "Camera configuration could not be applied",
                        subsystem = AppError.Subsystem.CAMERA,
                        cause = t,
                    )
                    _state.update {
                        it.copy(
                            config = lastAppliedConfig,
                            errorKey = error.userFacingKeyOrGeneric(),
                            errorSeq = it.errorSeq + 1,
                        )
                    }
                }
            }
        }
    }

    /**
     * Collects persisted config with restart-on-failure/completion: the
     * DataStore-backed flow degrades to defaults and *completes* on terminal
     * read errors, which would otherwise permanently freeze prefs updates
     * (and the UI config derived from them) until the screen is recreated.
     * Resubscribing after a backoff replays the current persisted value.
     */
    private suspend fun collectPrefsLoop() {
        // Cancellation exits via the catch-rethrow (collect/delay throw
        // CancellationException), so a plain loop is safe here. Backoff is
        // exponential (capped) and resets on every successful emission; an
        // identical failure is surfaced once, not on every restart cycle.
        var attempt = 0
        while (true) {
            try {
                cameraPreferences.config
                    .distinctUntilChanged()
                    .collect { config ->
                        attempt = 0
                        lastPrefsErrorCode = null
                        prefsLoaded = true
                        // This ViewModel is the only writer of camera prefs, so
                        // emissions echo our own writes. Until the user requests a
                        // config, seed applied/requested/UI from the persisted
                        // value. After a request, an echo can lag newer taps:
                        // NEVER regress UI (or lastRequestedConfig) to it — the
                        // UI shows the last APPLIED config, and applying belongs
                        // solely to UpdateCameraConfigUseCase via the worker.
                        // (Setting UI to the unapplied request here let the
                        // preview effect bind a config that was never persisted.)
                        if (!hasRequestedConfig) {
                            lastAppliedConfig = config
                            lastRequestedConfig = config
                            _state.update { it.copy(config = config, prefsLoaded = true) }
                        } else {
                            _state.update { it.copy(prefsLoaded = true) }
                        }
                    }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Exception) {
                val error = AppError.System(
                    code = "ERR_PREFS_CAMERA_READ_FAILED",
                    message = "Could not read camera configuration",
                    subsystem = AppError.Subsystem.PERSISTENCE,
                    cause = t,
                )
                if (lastPrefsErrorCode != error.code) {
                    lastPrefsErrorCode = error.code
                    _state.update {
                        it.copy(
                            errorKey = error.userFacingKeyOrGeneric(),
                            errorSeq = it.errorSeq + 1,
                        )
                    }
                }
            }
            delay(backoffMs(attempt))
            attempt++
        }
    }

    /**
     * Collects camera state with restart-on-failure: a throwing state flow
     * surfaces as [CameraState.Failed] (retryable via the bind-retry path)
     * instead of escaping the collector and freezing the last known state.
     * Same capped-exponential backoff + surface-once policy as the prefs loop.
     */
    private suspend fun collectCameraStateLoop() {
        var attempt = 0
        while (true) {
            try {
                cameraPort.state.collect { cameraState ->
                    attempt = 0
                    lastCameraStateErrorCode = null
                    _state.update { it.copy(camera = cameraState) }
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Exception) {
                val error = AppError.System(
                    code = "ERR_CAMERA_STATE_OBSERVE_FAILED",
                    message = "Camera state observation failed",
                    subsystem = AppError.Subsystem.CAMERA,
                    cause = t,
                )
                _state.update {
                    it.copy(
                        camera = CameraState.Failed(error),
                        errorKey = if (lastCameraStateErrorCode == error.code) {
                            it.errorKey
                        } else {
                            error.userFacingKeyOrGeneric()
                        },
                        errorSeq = if (lastCameraStateErrorCode == error.code) {
                            it.errorSeq
                        } else {
                            it.errorSeq + 1
                        },
                    )
                }
                lastCameraStateErrorCode = error.code
            }
            delay(backoffMs(attempt))
            attempt++
        }
    }

    /** Exponential backoff (500ms doubling, capped); resets on emission. */
    private fun backoffMs(attempt: Int): Long =
        minOf(COLLECTOR_RETRY_DELAY_MS shl attempt.coerceAtMost(4), COLLECTOR_RETRY_MAX_DELAY_MS)

    /** Re-checks permission (called on resume — user may have visited Settings). */
    fun onResume() {
        schedulePermissionRefresh()
    }

    /**
     * Coalesced refresh: at most one check runs at a time; requests arriving
     * mid-check fold into exactly one follow-up pass (which re-queries live
     * OS state), instead of queueing one serialized check per resume event.
     */
    private fun schedulePermissionRefresh() {
        if (!viewModelScope.isActive) return
        val launch = synchronized(permissionRefreshLock) {
            if (permissionRefreshInFlight) {
                permissionRefreshPending = true
                false
            } else {
                permissionRefreshInFlight = true
                true
            }
        }
        if (!launch) return
        viewModelScope.launch {
            var drained = false
            try {
                while (true) {
                    synchronized(permissionRefreshLock) { permissionRefreshPending = false }
                    try {
                        refreshPermission()
                    } catch (t: CancellationException) {
                        throw t
                    } catch (t: Exception) {
                        // refreshPermission contains ordinary failures as
                        // Result already; an escape here is unexpected —
                        // surface it as a retryable permission failure and
                        // keep draining pending requests.
                        permissionMutex.withLock {
                            failPermission(
                                AppError.System(
                                    code = "ERR_PERMISSION_CHECK_FAILED",
                                    message = "Permission check failed",
                                    subsystem = AppError.Subsystem.PERMISSIONS,
                                    cause = t,
                                ).userFacingKeyOrGeneric(),
                            )
                        }
                    }
                    // Atomic drain decision: a schedule racing this block
                    // either sets pending first (loop continues) or sees
                    // inFlight=false afterwards (launches its own worker).
                    val again = synchronized(permissionRefreshLock) {
                        if (permissionRefreshPending) {
                            true
                        } else {
                            permissionRefreshInFlight = false
                            drained = true
                            false
                        }
                    }
                    if (!again) break
                }
            } finally {
                if (!drained) {
                    synchronized(permissionRefreshLock) { permissionRefreshInFlight = false }
                }
            }
        }
    }

    /** Records the system dialog outcome reported by the screen's launcher. */
    fun onPermissionDialogResult(granted: Boolean) {
        viewModelScope.launch {
            permissionMutex.withLock {
                when (val result = ensurePermission.recordRequestOutcome(granted = granted)) {
                    is Result.Success -> {
                        permissionCheckCompleted = true
                        _state.update {
                            it.copy(
                                permission = result.value,
                                permissionResolved = true,
                                permissionFailed = false,
                            )
                        }
                    }
                    is Result.Failure -> failPermission(result.error.userFacingKeyOrGeneric())
                }
            }
        }
    }

    /**
     * Re-subscribes to permission observation and re-checks, after a
     * terminal check/observe failure. Safe to call any time.
     */
    fun retryPermission() {
        _state.update { it.copy(permissionFailed = false) }
        startObservingPermission()
        schedulePermissionRefresh()
    }

    private fun startObservingPermission() {
        val previous = permissionObserveJob
        // Cancel synchronously BEFORE launch, join inside: requesting the
        // cancel only from within the new job lets a third rapid retry
        // cancel the second job before it cancels the first, orphaning it.
        previous?.cancel()
        permissionObserveJob = viewModelScope.launch {
            previous?.join()
            try {
                ensurePermission.observe().collect { result ->
                    permissionMutex.withLock {
                        when (result) {
                            is Result.Success -> _state.update { current ->
                                // The port flow is seeded with NotDetermined: only
                                // treat it as resolved once an authoritative check
                                // completed or a definitive state arrived — a
                                // failed check must leave the UI in retryable
                                // loading, not flash the purpose screen.
                                val resolved = current.permissionResolved ||
                                    permissionCheckCompleted ||
                                    result.value !is PermissionState.NotDetermined
                                current.copy(
                                    permission = result.value,
                                    permissionResolved = resolved,
                                    permissionFailed = if (resolved) false else current.permissionFailed,
                                )
                            }
                            is Result.Failure -> failPermission(result.error.userFacingKeyOrGeneric())
                        }
                    }
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Exception) {
                // A throwing observe flow must surface as a retryable
                // permission failure, not kill the collector silently
                // (leaving the UI in indefinite loading).
                permissionMutex.withLock {
                    failPermission(
                        AppError.System(
                            code = "ERR_PERMISSION_OBSERVE_FAILED",
                            message = "Permission observation failed",
                            subsystem = AppError.Subsystem.PERMISSIONS,
                            cause = t,
                        ).userFacingKeyOrGeneric(),
                    )
                }
            }
        }
    }

    private suspend fun refreshPermission() {
        permissionMutex.withLock {
            when (val result = ensurePermission()) {
                is Result.Success -> {
                    permissionCheckCompleted = true
                    _state.update {
                        it.copy(
                            permission = result.value,
                            permissionResolved = true,
                            permissionFailed = false,
                        )
                    }
                }
                is Result.Failure -> failPermission(result.error.userFacingKeyOrGeneric())
            }
        }
    }

    /** Caller holds [permissionMutex]. Bumps [CameraUiState.errorSeq] every time. */
    private fun failPermission(errorKey: String) {
        _state.update {
            it.copy(
                permissionFailed = true,
                errorKey = errorKey,
                errorSeq = it.errorSeq + 1,
            )
        }
    }

    fun onFlipLensClicked() {
        if (!prefsLoaded || captureInFlight) return
        hasRequestedConfig = true
        val next = lastRequestedConfig.flippedLens()
        lastRequestedConfig = next
        applyConfig(next)
    }

    fun onCycleFlashClicked() {
        if (!prefsLoaded || captureInFlight) return
        hasRequestedConfig = true
        val next = lastRequestedConfig.cycledFlash()
        lastRequestedConfig = next
        applyConfig(next)
    }

    /** Re-applies the current config (retry after a bind failure). */
    fun onRetryBindClicked() {
        // Same guard as flip/flash: before the first prefs emission
        // lastRequestedConfig is still the DEFAULT, and applying it would
        // persist BACK/OFF over the user's saved config.
        if (!prefsLoaded) return
        if (captureInFlight || _state.value.isCapturing) return
        applyConfig(lastRequestedConfig)
    }

    fun onCaptureClicked() {
        if (captureInFlight || _state.value.isCapturing) return
        captureInFlight = true
        // Synchronous UI reflection (before any suspension): the screen keys
        // BackHandler/toolbar/Capture enablement off this, closing the window
        // where Back during bind cancelled the shot before Capturing emitted.
        _state.update { it.copy(isCaptureInFlight = true) }
        viewModelScope.launch {
            try {
                // Capture with the synchronously requested config, not a
                // re-read of persisted prefs: a flip tapped just before
                // Capture may not have emitted from DataStore yet, and
                // capturing with the stale persisted config would silently
                // shoot with the previous lens/flash. Before the first prefs
                // emission there is no trustworthy requested config, so fall
                // back to the use case's prefs read (which waits for it).
                val configToCapture = if (prefsLoaded) lastRequestedConfig else null
                when (val result = capturePhoto(configToCapture)) {
                    is Result.Success -> _state.update {
                        it.copy(capturedMediaId = result.value.id, errorKey = null)
                    }
                    is Result.Failure -> _state.update {
                        it.copy(
                            errorKey = result.error.userFacingKeyOrGeneric(),
                            errorSeq = it.errorSeq + 1,
                        )
                    }
                }
            } finally {
                captureInFlight = false
                _state.update { it.copy(isCaptureInFlight = false) }
            }
        }
    }

    fun onCapturedNavigated() {
        _state.update { it.copy(capturedMediaId = null) }
    }

    fun onErrorShown() {
        _state.update { it.copy(errorKey = null) }
    }

    /** Enqueues [config] on the conflated worker (see [configRequests]). */
    private fun applyConfig(config: CameraConfig) {
        configRequests.trySend(config)
    }

    /** Serial worker body: applies one (latest) config at a time, in tap order. */
    private suspend fun applyConfigBlocking(config: CameraConfig) {
        when (val result = updateCameraConfig(config)) {
            is Result.Success -> {
                // This config is now persisted AND applied: it is the truth
                // for UI/rollback. Reflect it immediately rather than waiting
                // solely for the prefs echo (which can lag, or stop entirely
                // if its collector is restarting).
                lastAppliedConfig = config
                prefsLoaded = true
                _state.update { it.copy(config = config, prefsLoaded = true) }
            }
            is Result.Failure -> {
                // Persist/apply failed (the use case rolls persistence
                // back). Roll the requested config back to the last APPLIED
                // config ONLY if the failed config is still the latest
                // request: a newer tap may already be conflated in the
                // channel, and overwriting lastRequestedConfig here would
                // clobber it (the next tap would then compose from stale
                // state and persist a config the user never asked for).
                if (config == lastRequestedConfig) {
                    lastRequestedConfig = lastAppliedConfig
                    hasRequestedConfig = false
                }
                _state.update {
                    it.copy(
                        config = lastAppliedConfig,
                        errorKey = result.error.userFacingKeyOrGeneric(),
                        errorSeq = it.errorSeq + 1,
                    )
                }
            }
        }
    }

    private companion object {
        /** Base backoff between collector restarts (prefs / camera-state loops). */
        const val COLLECTOR_RETRY_DELAY_MS = 500L

        /** Cap for the exponential collector-restart backoff. */
        const val COLLECTOR_RETRY_MAX_DELAY_MS = 5_000L
    }
}
