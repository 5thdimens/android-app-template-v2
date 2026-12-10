package com.template.feature.media.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.foundation.result.Result
import com.template.domain.media.model.MediaItem
import com.template.domain.media.usecase.ImportPickedImageUseCase
import com.template.domain.media.usecase.ObserveMediaLibraryUseCase
import com.template.feature.media.common.userFacingKeyOrGeneric
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.InputStream

data class MediaHomeUiState(
    val isLoading: Boolean = true,
    val items: List<MediaItem> = emptyList(),
    val isImporting: Boolean = false,
    /** userFacingKey of the last failure, consumed by the UI once shown. */
    val errorKey: String? = null,
    /** Monotonic sequence bumped on EVERY failure: identical consecutive errors still re-trigger the UI effect. */
    val errorSeq: Long = 0,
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
) : ViewModel() {

    private val _state = MutableStateFlow(MediaHomeUiState())
    val state: StateFlow<MediaHomeUiState> = _state.asStateFlow()

    private var observeJob: Job? = null

    /** Synchronous in-flight guard (mirrors the other VMs): avoids relying on launch synchronicity. */
    private var importInFlight = false

    init {
        startObserving()
    }

    fun retry() {
        _state.update { it.copy(isLoading = true, loadFailed = false, errorKey = null) }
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
                _state.update { it.copy(isImporting = true, errorKey = null) }
                when (val result = importPickedImage(openStream, mimeType)) {
                    is Result.Success -> {
                        _state.update { it.copy(isImporting = false) }
                        // If observation terminated after a load failure, a
                        // successful import must restart it — otherwise the
                        // new item never appears until manual retry.
                        if (observeJob?.isActive != true) startObserving()
                    }
                    is Result.Failure -> _state.update {
                        it.copy(
                            isImporting = false,
                            errorKey = result.error.userFacingKeyOrGeneric(),
                            errorSeq = it.errorSeq + 1,
                        )
                    }
                }
            } finally {
                importInFlight = false
            }
        }
    }

    fun onErrorShown() {
        _state.update { it.copy(errorKey = null) }
    }

    private fun startObserving() {
        val previous = observeJob
        // Cancel synchronously BEFORE launch, join inside (see CameraVM):
        // requesting the cancel from within the new job lets rapid retries
        // orphan a collector.
        previous?.cancel()
        observeJob = viewModelScope.launch {
            previous?.join()
            try {
                observeLibrary().collect { result ->
                    when (result) {
                        is Result.Success -> _state.update {
                            it.copy(isLoading = false, items = result.value, loadFailed = false)
                        }
                        is Result.Failure -> _state.update {
                            it.copy(isLoading = false, loadFailed = true)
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
            }
        }
    }
}
