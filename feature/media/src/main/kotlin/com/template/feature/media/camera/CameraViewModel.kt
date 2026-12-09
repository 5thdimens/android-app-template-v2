package com.template.feature.media.camera

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.camera.PreviewController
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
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

    /** Serializes config changes so rapid flips cannot interleave persist/apply. */
    private val configMutex = Mutex()

    /** Serializes permission refreshes + state application (see class doc). */
    private val permissionMutex = Mutex()

    private var permissionObserveJob: Job? = null

    /** Set once any authoritative check/record completed successfully. */
    private var permissionCheckCompleted = false

    /** Last requested config, updated synchronously so rapid taps compose correctly. */
    private var lastRequestedConfig: CameraConfig = CameraConfig()

    /** True once the user has requested a config flip/cycle from this ViewModel. */
    private var hasRequestedConfig = false

    /** False until persisted prefs first emit; taps before that would compose from the default, not the saved config. */
    private var prefsLoaded = false

    init {
        viewModelScope.launch { refreshPermission() }
        startObservingPermission()
        viewModelScope.launch {
            cameraPreferences.config
                .distinctUntilChanged()
                .collect { config ->
                    prefsLoaded = true
                    // This ViewModel is the only writer of camera prefs, so
                    // emissions echo our own writes. Until the user requests a
                    // config, seed from the persisted value. After that, an
                    // emission can lag newer synchronous taps (queued persists
                    // complete in tap order): never regress lastRequestedConfig
                    // *or* the UI config to such a stale echo, otherwise the
                    // preview effect would rebind to an outdated config.
                    // Applying still belongs solely to UpdateCameraConfigUseCase.
                    if (!hasRequestedConfig) {
                        lastRequestedConfig = config
                        _state.update { it.copy(config = config, prefsLoaded = true) }
                    } else {
                        _state.update { it.copy(config = lastRequestedConfig, prefsLoaded = true) }
                    }
                }
        }
        viewModelScope.launch {
            cameraPort.state.collect { cameraState ->
                _state.update { it.copy(camera = cameraState) }
            }
        }
    }

    /** Re-checks permission (called on resume — user may have visited Settings). */
    fun onResume() {
        viewModelScope.launch { refreshPermission() }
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
        viewModelScope.launch { refreshPermission() }
    }

    private fun startObservingPermission() {
        permissionObserveJob?.cancel()
        permissionObserveJob = viewModelScope.launch {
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
        if (!prefsLoaded) return
        hasRequestedConfig = true
        val next = lastRequestedConfig.flippedLens()
        lastRequestedConfig = next
        applyConfig(next)
    }

    fun onCycleFlashClicked() {
        if (!prefsLoaded) return
        hasRequestedConfig = true
        val next = lastRequestedConfig.cycledFlash()
        lastRequestedConfig = next
        applyConfig(next)
    }

    /** Re-applies the current config (retry after a bind failure). */
    fun onRetryBindClicked() {
        if (captureInFlight || _state.value.isCapturing) return
        applyConfig(lastRequestedConfig)
    }

    fun onCaptureClicked() {
        if (captureInFlight || _state.value.isCapturing) return
        captureInFlight = true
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
            }
        }
    }

    fun onCapturedNavigated() {
        _state.update { it.copy(capturedMediaId = null) }
    }

    fun onErrorShown() {
        _state.update { it.copy(errorKey = null) }
    }

    private fun applyConfig(config: CameraConfig) {
        viewModelScope.launch {
            configMutex.withLock {
                val result = updateCameraConfig(config)
                if (result is Result.Failure) {
                    // Persist/apply failed (the use case rolls persistence
                    // back): fall back to the persisted config (the one
                    // still shown in UI state) so the next tap composes
                    // from the truth, and surface the failure instead of
                    // silently discarding it.
                    lastRequestedConfig = _state.value.config
                    hasRequestedConfig = false
                    _state.update {
                        it.copy(
                            errorKey = result.error.userFacingKeyOrGeneric(),
                            errorSeq = it.errorSeq + 1,
                        )
                    }
                }
            }
        }
    }
}
