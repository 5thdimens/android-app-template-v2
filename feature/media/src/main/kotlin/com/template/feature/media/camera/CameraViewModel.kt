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
    val camera: CameraState = CameraState.Unbound,
    val config: CameraConfig = CameraConfig(),
    val errorKey: String? = null,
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

    /** Last requested config, updated synchronously so rapid taps compose correctly. */
    private var lastRequestedConfig: CameraConfig = CameraConfig()

    /** True once the user has requested a config flip/cycle from this ViewModel. */
    private var hasRequestedConfig = false

    /** False until persisted prefs first emit; taps before that would compose from the default, not the saved config. */
    private var prefsLoaded = false

    init {
        viewModelScope.launch {
            when (val result = ensurePermission()) {
                is Result.Success -> _state.update { it.copy(permission = result.value) }
                is Result.Failure -> _state.update {
                    it.copy(errorKey = result.error.userFacingKeyOrGeneric())
                }
            }
        }
        viewModelScope.launch {
            ensurePermission.observe().collect { result ->
                when (result) {
                    is Result.Success -> _state.update { it.copy(permission = result.value) }
                    is Result.Failure -> _state.update {
                        it.copy(errorKey = result.error.userFacingKeyOrGeneric())
                    }
                }
            }
        }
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
                        _state.update { it.copy(config = config) }
                    } else {
                        _state.update { it.copy(config = lastRequestedConfig) }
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
        viewModelScope.launch {
            when (val result = ensurePermission()) {
                is Result.Success -> _state.update { it.copy(permission = result.value) }
                is Result.Failure -> _state.update {
                    it.copy(errorKey = result.error.userFacingKeyOrGeneric())
                }
            }
        }
    }

    /** Records the system dialog outcome reported by the screen's launcher. */
    fun onPermissionDialogResult(granted: Boolean) {
        viewModelScope.launch {
            when (val result = ensurePermission.recordRequestOutcome(granted = granted)) {
                is Result.Success -> _state.update { it.copy(permission = result.value) }
                is Result.Failure -> _state.update {
                    it.copy(errorKey = result.error.userFacingKeyOrGeneric())
                }
            }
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
                        it.copy(errorKey = result.error.userFacingKeyOrGeneric())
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
                    // Persist/apply failed: fall back to the persisted
                    // config (the one still shown in UI state) so the next
                    // tap composes from the truth, and surface the failure
                    // instead of silently discarding it.
                    lastRequestedConfig = _state.value.config
                    hasRequestedConfig = false
                    _state.update {
                        it.copy(errorKey = result.error.userFacingKeyOrGeneric())
                    }
                }
            }
        }
    }
}
