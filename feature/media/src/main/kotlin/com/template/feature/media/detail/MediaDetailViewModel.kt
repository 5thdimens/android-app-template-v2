package com.template.feature.media.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.foundation.result.Result
import com.template.domain.media.model.MediaItem
import com.template.domain.media.usecase.DeleteMediaUseCase
import com.template.domain.media.usecase.ObserveMediaByIdUseCase
import com.template.feature.media.common.userFacingKeyOrGeneric
import kotlinx.coroutines.CancellationException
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
    private val observeById: ObserveMediaByIdUseCase,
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
        // Keep showing retained content while retrying (isLoading would
        // blank it); only a first load shows the loading state.
        _state.update {
            it.copy(isLoading = it.item == null, loadFailed = false, errorKey = null)
        }
        startObserving()
    }

    private fun startObserving() {
        val previous = observeJob
        // Cancel synchronously BEFORE launch, join inside (see CameraVM).
        previous?.cancel()
        observeJob = viewModelScope.launch {
            previous?.join()
            try {
                observeById(mediaId).collect { result ->
                    when (result) {
                        is Result.Success -> _state.update {
                            // Once deleted, an in-flight emission (item now
                            // absent) must not flip the screen to the
                            // "no longer available" state before it pops back.
                            if (it.deleted) it else it.copy(
                                isLoading = false,
                                loadFailed = false,
                                item = result.value,
                            )
                        }
                        is Result.Failure -> _state.update {
                            // Same deleted latch as the success branch: a
                            // failure racing the pop must not flash a
                            // retry UI for a deleted item (retry() would
                            // no-op on the latch — a dead end).
                            if (it.deleted) it else it.copy(
                                isLoading = false,
                                loadFailed = true,
                                errorKey = result.error.userFacingKeyOrGeneric(),
                                errorSeq = it.errorSeq + 1,
                            )
                        }
                    }
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Exception) {
                _state.update {
                    if (it.deleted) it else it.copy(isLoading = false, loadFailed = true)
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
