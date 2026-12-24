package com.template.app.corelab

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.app.R
import com.template.core.foundation.clipboard.ClipboardPort
import com.template.core.foundation.result.Result
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.SnackbarAction
import com.template.core.notifications.UiText
import com.template.domain.location.model.LocationFix
import com.template.domain.location.model.LocationRequest
import com.template.domain.location.usecase.GetCurrentLocationUseCase
import com.template.domain.location.usecase.ObserveLocationUpdatesUseCase
import com.template.domain.network.model.NetworkState
import com.template.domain.network.usecase.ObserveNetworkUseCase
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.usecase.CheckPermissionUseCase
import com.template.domain.permission.usecase.RecordPermissionOutcomeUseCase
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Immutable state of the debug-only Core Lab (UDF). */
data class CoreLabUiState(
    val network: NetworkState? = null,
    val locationPermission: PermissionState = PermissionState.NotDetermined,
    val providerEnabled: Boolean? = null,
    val isLocating: Boolean = false,
    val lastFix: LocationFix? = null,
    /** Stable error code of the last failed location call; the screen maps it to copy. */
    val locationErrorCode: String? = null,
    val liveUpdates: Boolean = false,
    val liveFix: LocationFix? = null,
    val clipboardHasText: Boolean = false,
    val clipboardText: String? = null,
    val lastDialogConfirmed: Boolean? = null,
    val lastSnackbarActionTapped: Boolean? = null,
)

/**
 * Debug-only probe surface for the platform-facing core ports (location,
 * network, clipboard, notifications). Every action goes through the same
 * domain use cases and ports production code uses, so the E2E suite can
 * drive the real adapters without depending on a demo feature.
 */
class CoreLabViewModel(
    private val observeNetwork: ObserveNetworkUseCase,
    private val getCurrentLocation: GetCurrentLocationUseCase,
    private val observeLocationUpdates: ObserveLocationUpdatesUseCase,
    private val checkPermission: CheckPermissionUseCase,
    private val recordPermissionOutcome: RecordPermissionOutcomeUseCase,
    private val clipboard: ClipboardPort,
    private val notifier: NotificationCenter,
) : ViewModel() {

    private val _state = MutableStateFlow(CoreLabUiState())
    val state: StateFlow<CoreLabUiState> = _state.asStateFlow()

    /** Synchronous guard for the one-shot location request (main-confined). */
    private var locating = false

    private var liveJob: Job? = null

    /** Serializes refresh reads so an older slow refresh cannot publish over a newer one. */
    private val refreshMutex = Mutex()

    init {
        viewModelScope.launch {
            observeNetwork().collect { network ->
                _state.update { it.copy(network = network) }
            }
        }
        refresh()
    }

    /** Re-reads permission, provider and clipboard. The screen calls this on resume. */
    fun refresh() {
        viewModelScope.launch { refreshNow() }
    }

    /**
     * Serialized refresh body: without the mutex, R1 could read permission,
     * suspend in `isEnabled()`, and publish AFTER a newer R2 already published
     * the post-grant state (stale Denied clobbering fresh Granted).
     */
    private suspend fun refreshNow() {
        refreshMutex.withLock {
            val permission = when (val result = checkPermission(AppPermission.LOCATION_FINE)) {
                is Result.Success -> result.value
                is Result.Failure -> null
            }
            val enabled = getCurrentLocation.isEnabled()
            val hasText = clipboard.hasText()
            _state.update {
                it.copy(
                    locationPermission = permission ?: it.locationPermission,
                    providerEnabled = enabled,
                    clipboardHasText = hasText,
                )
            }
        }
    }

    /** Records the outcome of the system location dialog, then re-reads state. */
    fun onLocationPermissionResult(granted: Boolean) {
        viewModelScope.launch {
            recordPermissionOutcome(AppPermission.LOCATION_FINE, granted)
            refreshNow()
        }
    }

    fun onGetFixClicked() {
        if (locating) return
        locating = true
        _state.update { it.copy(isLocating = true, locationErrorCode = null) }
        viewModelScope.launch {
            try {
                when (val result = getCurrentLocation(LocationRequest.HIGH_ACCURACY)) {
                    is Result.Success -> _state.update { it.copy(lastFix = result.value) }
                    is Result.Failure -> _state.update { it.copy(locationErrorCode = result.error.code) }
                }
            } finally {
                locating = false
                _state.update { it.copy(isLocating = false) }
                refresh()
            }
        }
    }

    fun onToggleLiveUpdatesClicked() {
        liveJob?.let { running ->
            liveJob = null
            running.cancel()
            _state.update { it.copy(liveUpdates = false) }
            return
        }
        _state.update { it.copy(liveUpdates = true, liveFix = null, locationErrorCode = null) }
        // LAZY so the reference is assigned before the body runs; the finally
        // then compares identity, so a stream that ends on its own (terminal
        // failure) resets the toggle without clobbering a newer job.
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                observeLocationUpdates().collect { result ->
                    when (result) {
                        is Result.Success -> _state.update { it.copy(liveFix = result.value) }
                        is Result.Failure -> _state.update { it.copy(locationErrorCode = result.error.code) }
                    }
                }
            } finally {
                if (liveJob === coroutineContext[Job]) {
                    liveJob = null
                    _state.update { it.copy(liveUpdates = false) }
                }
            }
        }
        liveJob = job
        job.start()
    }

    fun onCopySampleClicked() {
        val copied = clipboard.copyText(SAMPLE_CLIPBOARD_TEXT, label = CLIP_LABEL)
        if (!copied) {
            notifier.snackbar(
                UiText.Res(R.string.corelab_clipboard_copy_failed),
                severity = NotificationSeverity.ERROR,
            )
        }
        refresh()
    }

    fun onReadClipboardClicked() {
        _state.update { it.copy(clipboardText = clipboard.getText()) }
        refresh()
    }

    fun onClearClipboardClicked() {
        clipboard.clear()
        _state.update { it.copy(clipboardText = null) }
        refresh()
    }

    fun onShowToastClicked() {
        notifier.toast(UiText.Res(R.string.corelab_toast_message), severity = NotificationSeverity.SUCCESS)
    }

    fun onShowSnackbarClicked(severity: NotificationSeverity) {
        notifier.snackbar(UiText.Res(R.string.corelab_snackbar_message), severity = severity)
    }

    fun onShowActionSnackbarClicked() {
        viewModelScope.launch {
            val tapped = notifier.showSnackbar(
                message = UiText.Res(R.string.corelab_action_snackbar_message),
                action = SnackbarAction(UiText.Res(R.string.corelab_action_label)) {},
                severity = NotificationSeverity.INFO,
            )
            _state.update { it.copy(lastSnackbarActionTapped = tapped) }
        }
    }

    fun onShowDialogClicked() {
        viewModelScope.launch {
            val confirmed = notifier.confirmDialog(
                title = UiText.Res(R.string.corelab_dialog_title),
                message = UiText.Res(R.string.corelab_dialog_message),
                confirmLabel = UiText.Res(R.string.corelab_dialog_confirm),
                dismissLabel = UiText.Res(R.string.corelab_dialog_dismiss),
                severity = NotificationSeverity.WARNING,
            )
            _state.update { it.copy(lastDialogConfirmed = confirmed) }
        }
    }

    fun onOpenNetworkSettingsClicked() {
        observeNetwork.openNetworkSettings()
    }

    private companion object {
        const val CLIP_LABEL = "Core Lab"
        const val SAMPLE_CLIPBOARD_TEXT = "Core Lab sample: héllo 世界 🙂"
    }
}
