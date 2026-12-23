package com.template.feature.media.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.foundation.result.Result
import com.template.domain.media.model.MediaItem
import com.template.domain.media.usecase.ImportPickedImageUseCase
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.domain.media.usecase.ObserveMediaLibraryUseCase
import com.template.feature.media.common.LatestJobOwner
import com.template.feature.media.common.toUiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.InputStream

data class MediaHomeUiState(
    val isLoading: Boolean = true,
    val items: List<MediaItem> = emptyList(),
    val isImporting: Boolean = false,
    val loadFailed: Boolean = false,
) {
    val isEmpty: Boolean get() = !isLoading && items.isEmpty() && !loadFailed
}

/**
 * Media library home (UDF): observes the private library, imports Photo
 * Picker results (stream copied into private storage by the repository).
 */
class MediaHomeViewModel(
    private val observeLibrary: ObserveMediaLibraryUseCase,
    private val importPickedImage: ImportPickedImageUseCase,
    private val notifier: NotificationCenter,
) : ViewModel() {

    private val _state = MutableStateFlow(MediaHomeUiState())
    val state: StateFlow<MediaHomeUiState> = _state.asStateFlow()

    private val observeJobs = LatestJobOwner()
    private var observeJob: Job? = null
    private var observationGeneration = 0L

    /** Synchronous in-flight guard (mirrors the other VMs): avoids relying on launch synchronicity. */
    private var importInFlight = false

    /**
     * Set by a successful import, cleared when observation (re)starts or
     * emits Success. The Failure branch consumes it when import resumes before
     * a terminal Failure is processed; the current job's completion handler
     * consumes it when Failure was already processed but the flow had not yet
     * completed. Either ordering therefore converges on exactly one restart.
     */
    private var importAwaitingRestart = false

    init {
        startObserving()
    }

    fun retry() {
        _state.update { it.copy(isLoading = true, loadFailed = false) }
        startObserving()
    }

    /**
     * Imports the just-picked image. [openStream] is invoked promptly by the
     * repository while the picker URI grant is still valid.
     */
    fun importPicked(openStream: suspend () -> InputStream?, mimeType: String?) {
        if (importInFlight || _state.value.isImporting) return
        importInFlight = true
        viewModelScope.launch {
            try {
                _state.update { it.copy(isImporting = true) }
                when (val result = importPickedImage(openStream, mimeType)) {
                    is Result.Success -> {
                        _state.update { it.copy(isImporting = false) }
                        // If observation terminated (or is about to, via a
                        // terminal Failure still in flight in the collector)
                        // after a load failure, a successful import must
                        // restart it — otherwise the new item never appears
                        // until manual retry. The Failure/catch branches and
                        // the current job's completion handler consume the flag
                        // for the possible resumption orderings (see field doc).
                        importAwaitingRestart = true
                        if (observeJob?.isActive != true) startObserving()
                    }
                    is Result.Failure -> {
                        _state.update { it.copy(isImporting = false) }
                        notifier.snackbar(
                            result.error.toUiText(),
                            severity = NotificationSeverity.ERROR,
                        )
                    }
                }
            } finally {
                importInFlight = false
                _state.update { it.copy(isImporting = false) }
            }
        }
    }

    private fun startObserving() {
        importAwaitingRestart = false
        val generation = ++observationGeneration
        val job = observeJobs.launch(viewModelScope) {
            try {
                observeLibrary().collect { result ->
                    when (result) {
                        is Result.Success -> {
                            importAwaitingRestart = false
                            _state.update {
                                it.copy(isLoading = false, items = result.value, loadFailed = false)
                            }
                        }
                        is Result.Failure -> {
                            _state.update {
                                it.copy(isLoading = false, loadFailed = true)
                            }
                            // Terminal failure (the flow completes after
                            // this emission): if an import succeeded while
                            // this Failure was in flight, restart now.
                            if (importAwaitingRestart) startObserving()
                        }
                    }
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Exception) {
                // A throwing flow (not a Failure emission) must surface as a
                // retryable load failure, not kill the collector silently
                // with the UI stuck in loading.
                _state.update { it.copy(isLoading = false, loadFailed = true) }
                if (importAwaitingRestart) startObserving()
            }
        }
        observeJob = job
        job.invokeOnCompletion {
            // Completion handlers may run on an arbitrary dispatcher. The
            // generation and restart flag are main-confined VM state, so marshal
            // the check back onto viewModelScope before reading either.
            viewModelScope.launch {
                // If Failure was already processed, its branch could not see a
                // later import. Consume that import only when this same generation
                // actually completes; stale collectors must not restart newer work.
                if (generation == observationGeneration &&
                    importAwaitingRestart &&
                    viewModelScope.isActive
                ) {
                    startObserving()
                }
            }
        }
    }
}
