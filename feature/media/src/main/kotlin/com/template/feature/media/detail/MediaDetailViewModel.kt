package com.template.feature.media.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.foundation.result.Result
import com.template.domain.media.model.MediaItem
import com.template.domain.media.usecase.DeleteMediaUseCase
import com.template.domain.media.usecase.ObserveMediaLibraryUseCase
import com.template.feature.media.common.userFacingKeyOrGeneric
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MediaDetailUiState(
    val isLoading: Boolean = true,
    val item: MediaItem? = null,
    val isDeleting: Boolean = false,
    val errorKey: String? = null,
    /** Monotonic sequence bumped on EVERY failure (see MediaHomeUiState). */
    val errorSeq: Long = 0,
    /** True when the library observation failed (distinct from "item gone"): UI offers Retry. */
    val loadFailed: Boolean = false,
    /** Set after a successful delete; the UI pops back to the library. */
    val deleted: Boolean = false,
)

/** Detail view for one private library item, including delete. */
class MediaDetailViewModel(
    private val mediaId: String,
    private val observeLibrary: ObserveMediaLibraryUseCase,
    private val deleteMedia: DeleteMediaUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(MediaDetailUiState())
    val state: StateFlow<MediaDetailUiState> = _state.asStateFlow()

    /** Synchronous in-flight guard (mirrors CameraViewModel): [MediaDetailUiState.isDeleting] lags the launch. */
    private var deleteInFlight = false

    private var observeJob: Job? = null

    init {
        startObserving()
    }

    /** Re-subscribes to the library after an observation failure. */
    fun retry() {
        if (_state.value.deleted) return
        _state.update { it.copy(isLoading = true, loadFailed = false, errorKey = null) }
        startObserving()
    }

    private fun startObserving() {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            observeLibrary().collect { result ->
                when (result) {
                    is Result.Success -> _state.update {
                        // Once deleted, an in-flight library emission (item
                        // now absent) must not flip the screen to the
                        // "no longer available" state before it pops back.
                        if (it.deleted) it else it.copy(
                            isLoading = false,
                            loadFailed = false,
                            item = result.value.firstOrNull { item -> item.id == mediaId },
                        )
                    }
                    is Result.Failure -> _state.update {
                        it.copy(
                            isLoading = false,
                            loadFailed = true,
                            errorKey = result.error.userFacingKeyOrGeneric(),
                            errorSeq = it.errorSeq + 1,
                        )
                    }
                }
            }
        }
    }

    fun onDeleteConfirmed() {
        if (deleteInFlight || _state.value.deleted) return
        deleteInFlight = true
        viewModelScope.launch {
            try {
                _state.update { it.copy(isDeleting = true, errorKey = null) }
                when (val result = deleteMedia(mediaId)) {
                    is Result.Success -> _state.update { it.copy(isDeleting = false, deleted = true) }
                    is Result.Failure -> _state.update {
                        it.copy(
                            isDeleting = false,
                            errorKey = result.error.userFacingKeyOrGeneric(),
                            errorSeq = it.errorSeq + 1,
                        )
                    }
                }
            } finally {
                deleteInFlight = false
            }
        }
    }

    fun onErrorShown() {
        _state.update { it.copy(errorKey = null) }
    }

    /**
     * Clears the deleted latch once the UI has acted on it (popped back),
     * mirroring CameraViewModel.onCapturedNavigated. With entry-scoped
     * ViewModels this is belt-and-braces, but the latch must never outlive
     * its navigation effect.
     */
    fun onDeletedNavigated() {
        _state.update { it.copy(deleted = false) }
    }
}
