package com.template.app.diagnostics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.app.R
import com.template.core.foundation.clipboard.ClipboardPort
import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.Result
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.UiText
import com.template.core.telemetry.InMemoryLogSink
import com.template.core.telemetry.LogEntry
import com.template.domain.media.model.MediaItem
import com.template.domain.media.port.FileStorePort
import com.template.domain.media.usecase.ObserveMediaLibraryUseCase
import com.template.domain.network.model.NetworkState
import com.template.domain.network.usecase.ObserveNetworkUseCase
import com.template.domain.remote.model.RemoteFileInfo
import com.template.domain.remote.port.RemoteFilePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

/** Result summary of the remote download check (temp copy already removed). */
data class DiagnosticsDownloadSummary(
    val sizeBytes: Long,
    val sha256: String?,
)

data class DiagnosticsUiState(
    val network: NetworkState? = null,
    val logs: List<LogEntry> = emptyList(),
    val latestPhoto: MediaItem? = null,
    val isUploading: Boolean = false,
    val uploadProgress: Float? = null,
    val uploaded: RemoteFileInfo? = null,
    val isDownloading: Boolean = false,
    val downloadProgress: Float? = null,
    val downloadSummary: DiagnosticsDownloadSummary? = null,
)

/**
 * Debug-build diagnostics surface. Deliberately thin: it exposes the
 * already-scrubbed in-memory telemetry buffer and an explicit remote
 * upload/download round-trip through the production domain ports so both
 * can be exercised end to end without any automatic background transfer.
 */
class DiagnosticsViewModel(
    private val observeNetwork: ObserveNetworkUseCase,
    private val observeMediaLibrary: ObserveMediaLibraryUseCase,
    private val remoteFiles: RemoteFilePort,
    private val fileStore: FileStorePort,
    private val memorySink: InMemoryLogSink,
    private val clipboard: ClipboardPort,
    private val notifier: NotificationCenter,
) : ViewModel() {

    private val _state = MutableStateFlow(
        DiagnosticsUiState(logs = snapshotLogs()),
    )
    val state: StateFlow<DiagnosticsUiState> = _state.asStateFlow()

    private var transferInFlight = false

    init {
        viewModelScope.launch {
            observeNetwork().collect { network ->
                _state.update { it.copy(network = network) }
            }
        }
        viewModelScope.launch {
            observeMediaLibrary().collect { result ->
                if (result is Result.Success) {
                    _state.update { it.copy(latestPhoto = result.value.firstOrNull()) }
                }
            }
        }
    }

    private fun snapshotLogs(): List<LogEntry> =
        memorySink.snapshot().asReversed().take(MAX_LOG_LINES)

    fun refreshLogs() {
        _state.update { it.copy(logs = snapshotLogs()) }
    }

    fun onOpenNetworkSettings() {
        observeNetwork.openNetworkSettings()
    }

    fun onClearLogs() {
        memorySink.clear()
        _state.update { it.copy(logs = emptyList()) }
        notifier.snackbar(
            UiText.Res(R.string.diagnostics_logs_cleared),
            severity = NotificationSeverity.INFO,
        )
    }

    fun onCopyLogs() {
        val logs = _state.value.logs
        val text = if (logs.isEmpty()) {
            ""
        } else {
            logs.asReversed().joinToString(separator = "\n") { entry -> formatLogLine(entry) }
        }
        if (text.isBlank()) return
        val copied = clipboard.copyText(text, label = "Diagnostics")
        viewModelScope.launch {
            notifier.snackbar(
                UiText.Res(
                    if (copied) R.string.diagnostics_logs_copied else R.string.diagnostics_logs_copy_failed,
                ),
                severity = if (copied) NotificationSeverity.SUCCESS else NotificationSeverity.ERROR,
            )
        }
    }

    private fun formatLogLine(entry: LogEntry): String = buildString {
        append(Instant.ofEpochMilli(entry.epochMillis).toString())
        append(' ')
        append(entry.level.name)
        append('/')
        append(entry.tag)
        append(": ")
        append(entry.message)
        entry.throwableType?.let { append(" (").append(it).append(')') }
    }

    /** Explicit user-triggered upload of the latest private library photo. */
    fun onUploadLatestPhoto() {
        val photo = _state.value.latestPhoto ?: return
        if (transferInFlight) return
        transferInFlight = true
        viewModelScope.launch {
            try {
                if (!ensureTransferAllowed()) return@launch
                _state.update {
                    it.copy(
                        isUploading = true,
                        uploadProgress = 0f,
                        uploaded = null,
                        downloadSummary = null,
                    )
                }
                val result = remoteFiles.upload(
                    ref = photo.ref,
                    mimeType = photo.mimeType,
                    sizeBytes = photo.sizeBytes,
                    fields = mapOf("source" to "diagnostics"),
                    onProgress = { sent, total ->
                        if (total > 0L) {
                            val progress = (sent.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            _state.update { it.copy(uploadProgress = progress) }
                        }
                    },
                )
                when (result) {
                    is Result.Success -> {
                        _state.update {
                            it.copy(
                                isUploading = false,
                                uploadProgress = 1f,
                                uploaded = result.value,
                            )
                        }
                        notifier.snackbar(
                            UiText.Res(R.string.diagnostics_remote_upload_success),
                            severity = NotificationSeverity.SUCCESS,
                        )
                    }
                    is Result.Failure -> {
                        _state.update { it.copy(isUploading = false, uploadProgress = null) }
                        notifier.snackbar(
                            transferErrorText(result.error),
                            severity = NotificationSeverity.ERROR,
                        )
                    }
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Exception) {
                _state.update { it.copy(isUploading = false, uploadProgress = null) }
                notifier.snackbar(
                    UiText.Res(R.string.diagnostics_remote_error_transfer),
                    severity = NotificationSeverity.ERROR,
                )
            } finally {
                transferInFlight = false
            }
        }
    }

    /** Downloads the uploaded copy into private temp storage and removes it after verification. */
    fun onDownloadUploadedCopy() {
        val url = _state.value.uploaded?.downloadUrl ?: return
        if (transferInFlight) return
        transferInFlight = true
        viewModelScope.launch {
            var tempRef: String? = null
            try {
                if (!ensureTransferAllowed()) return@launch
                _state.update {
                    it.copy(
                        isDownloading = true,
                        downloadProgress = 0f,
                        downloadSummary = null,
                    )
                }
                val result = remoteFiles.download(
                    url = url,
                    maxBytes = FileStorePort.DEFAULT_MAX_BYTES,
                    onProgress = { received, total ->
                        if (total != null && total > 0L) {
                            val progress = (received.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            _state.update { it.copy(downloadProgress = progress) }
                        }
                    },
                )
                when (result) {
                    is Result.Success -> {
                        val blob = result.value
                        tempRef = blob.ref
                        fileStore.delete(blob.ref)
                        tempRef = null
                        _state.update {
                            it.copy(
                                isDownloading = false,
                                downloadProgress = 1f,
                                downloadSummary = DiagnosticsDownloadSummary(
                                    sizeBytes = blob.sizeBytes,
                                    sha256 = blob.sha256,
                                ),
                            )
                        }
                        notifier.snackbar(
                            UiText.Res(R.string.diagnostics_remote_download_success),
                            severity = NotificationSeverity.SUCCESS,
                        )
                    }
                    is Result.Failure -> {
                        _state.update { it.copy(isDownloading = false, downloadProgress = null) }
                        notifier.snackbar(
                            transferErrorText(result.error),
                            severity = NotificationSeverity.ERROR,
                        )
                    }
                }
            } catch (t: CancellationException) {
                tempRef?.let { ref ->
                    withContext(NonCancellable) {
                        runCatching { fileStore.delete(ref) }
                    }
                }
                throw t
            } catch (t: Exception) {
                _state.update { it.copy(isDownloading = false, downloadProgress = null) }
                notifier.snackbar(
                    UiText.Res(R.string.diagnostics_remote_error_transfer),
                    severity = NotificationSeverity.ERROR,
                )
            } finally {
                transferInFlight = false
            }
        }
    }

    /**
     * Refreshes network state at action time so a stale observed snapshot
     * can never allow an offline transfer (or skip the metered prompt).
     */
    private suspend fun ensureTransferAllowed(): Boolean {
        val network = (observeNetwork.current() as? Result.Success)?.value
        if (network == null) {
            notifier.snackbar(
                UiText.Res(R.string.diagnostics_remote_error_transfer),
                severity = NotificationSeverity.ERROR,
            )
            return false
        }
        if (!network.isOnline) {
            notifier.snackbar(
                UiText.Res(R.string.diagnostics_remote_error_offline),
                severity = NotificationSeverity.WARNING,
            )
            return false
        }
        if (network.isMetered) {
            return notifier.confirmDialog(
                title = UiText.Res(R.string.diagnostics_metered_title),
                message = UiText.Res(R.string.diagnostics_metered_message),
                confirmLabel = UiText.Res(R.string.diagnostics_continue),
                dismissLabel = UiText.Res(R.string.diagnostics_cancel),
            )
        }
        return true
    }

    private fun transferErrorText(error: AppError): UiText = when {
        error is AppError.Network && error.code == "ERR_NETWORK_OFFLINE" ->
            UiText.Res(R.string.diagnostics_remote_error_offline)
        else -> UiText.Res(R.string.diagnostics_remote_error_transfer)
    }

    private companion object {
        const val MAX_LOG_LINES = 30
    }
}
