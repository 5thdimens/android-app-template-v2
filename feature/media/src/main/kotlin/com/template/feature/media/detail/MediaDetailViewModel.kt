package com.template.feature.media.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.foundation.result.Result
import com.template.domain.media.model.MediaItem
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.UiText
import com.template.domain.media.usecase.DeleteMediaUseCase
import com.template.domain.media.usecase.ObserveMediaByIdUseCase
import com.template.feature.media.R
import com.template.feature.media.common.toUiText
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
    private val notifier: NotificationCenter,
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
            it.copy(isLoading = it.item == null, loadFailed = false)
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
                        is Result.Failure -> {
                            // Same deleted latch as the success branch: a
                            // failure racing the pop must not flash a
                            // retry UI for a deleted item (retry() would
                            // no-op on the latch — a dead end).
                            val wasDeleted = _state.value.deleted
                            if (!wasDeleted) {
                                _state.update {
                                    if (it.deleted) it else it.copy(
                                        isLoading = false,
                                        loadFailed = true,
                                    )
                                }
                                notifier.snackbar(
                                    result.error.toUiText(),
                                    severity = NotificationSeverity.ERROR,
                                )
                            }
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

    /**
     * Delete button: confirms via the app-wide dialog queue, then deletes.
     * The in-flight guard covers the whole confirm+delete sequence, so a
     * double-tap can never stack two dialogs or two deletes. On success a
     * toast is enqueued BEFORE the deleted latch flips the screen away —
     * the queue is app-wide, so it renders on the library screen.
     */
    fun onDeleteClicked() {
        if (deleteInFlight || _state.value.deleted || _state.value.isDeleting) return
        deleteInFlight = true
        viewModelScope.launch {
            try {
                val confirmed = notifier.confirmDialog(
                    title = UiText.Res(R.string.media_delete_confirm_title),
                    message = UiText.Res(R.string.media_delete_confirm_message),
                    confirmLabel = UiText.Res(R.string.media_delete),
                    dismissLabel = UiText.Res(R.string.media_cancel),
                    destructive = true,
                    severity = NotificationSeverity.ERROR,
                )
                if (!confirmed) return@launch
                _state.update { it.copy(isDeleting = true) }
                when (val result = deleteMedia(mediaId)) {
                    is Result.Success -> {
                        notifier.toast(
                            UiText.Res(R.string.media_deleted_toast),
                            severity = NotificationSeverity.SUCCESS,
                        )
                        _state.update { it.copy(isDeleting = false, deleted = true) }
                    }
                    is Result.Failure -> {
                        _state.update { it.copy(isDeleting = false) }
                        notifier.snackbar(
                            result.error.toUiText(),
                            severity = NotificationSeverity.ERROR,
                        )
                    }
                }
            } finally {
                deleteInFlight = false
            }
        }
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
