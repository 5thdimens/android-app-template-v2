package com.template.feature.fieldsync.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.foundation.result.Result
import com.template.domain.survey.model.Survey
import com.template.domain.survey.model.SyncStatus
import com.template.domain.survey.usecase.ClearAllSurveysUseCase
import com.template.domain.survey.usecase.DeleteSurveyPhotoUseCase
import com.template.domain.survey.usecase.DeleteSurveyUseCase
import com.template.domain.survey.usecase.ObserveSessionEmailUseCase
import com.template.domain.survey.usecase.ObserveSurveyByIdUseCase
import com.template.domain.survey.usecase.ObserveSurveysUseCase
import com.template.domain.survey.usecase.SignOutUseCase
import com.template.domain.survey.usecase.SyncAllPendingUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SubmissionDetailUiState(
    val isLoading: Boolean = true,
    val survey: Survey? = null,
    val notFound: Boolean = false,
    val loadFailed: Boolean = false,
    val isDeleting: Boolean = false,
    val deleted: Boolean = false,
    val errorKey: String? = null,
    val errorSeq: Long = 0,
    /** Alerts-sheet data: signed-in email + queued submission count. */
    val sessionEmail: String = "",
    val pendingCount: Int = 0,
)

/** Submission detail (UDF): observes one survey, owns delete. */
class SubmissionDetailViewModel(
    private val surveyId: String,
    private val observeSurveyById: ObserveSurveyByIdUseCase,
    private val deleteSurvey: DeleteSurveyUseCase,
    private val observeSurveys: ObserveSurveysUseCase,
    private val observeSessionEmail: ObserveSessionEmailUseCase,
    private val syncAllPending: SyncAllPendingUseCase,
    private val clearAllSurveys: ClearAllSurveysUseCase,
    private val signOut: SignOutUseCase,
    private val deleteSurveyPhoto: DeleteSurveyPhotoUseCase,
) : ViewModel() {

    /** Photo refs of all currently observed surveys (clear-all cleanup). */
    private var allPhotoRefs: List<String> = emptyList()

    private val _state = MutableStateFlow(SubmissionDetailUiState())
    val state: StateFlow<SubmissionDetailUiState> = _state.asStateFlow()

    private var observeJob: Job? = null
    private var deleteInFlight = false

    init {
        startObserving()
        viewModelScope.launch {
            observeSessionEmail().collect { email ->
                _state.update { it.copy(sessionEmail = email) }
            }
        }
        viewModelScope.launch {
            observeSurveys().collect { result ->
                if (result is Result.Success) {
                    allPhotoRefs = result.value.mapNotNull { it.photoRef }
                    _state.update { state ->
                        state.copy(
                            pendingCount = result.value.count { survey ->
                                survey.syncStatus == SyncStatus.PENDING ||
                                    survey.syncStatus == SyncStatus.DRAFT
                            },
                        )
                    }
                }
            }
        }
    }

    fun retry() {
        _state.update { it.copy(isLoading = true, loadFailed = false, notFound = false) }
        startObserving()
    }

    fun onDeleteConfirmed() {
        if (deleteInFlight || _state.value.isDeleting) return
        deleteInFlight = true
        viewModelScope.launch {
            try {
                _state.update { it.copy(isDeleting = true, errorKey = null) }
                when (val result = deleteSurvey(surveyId)) {
                    is Result.Success -> {
                        // The survey row is gone; its private photo goes too.
                        _state.value.survey?.photoRef?.let { deleteSurveyPhoto(it) }
                        _state.update {
                            it.copy(isDeleting = false, deleted = true)
                        }
                    }
                    is Result.Failure -> _state.update {
                        it.copy(
                            isDeleting = false,
                            errorKey = (result.error as? com.template.core.foundation.error.AppError.Business)
                                ?.userFacingKey ?: "survey_error_generic",
                            errorSeq = it.errorSeq + 1,
                        )
                    }
                }
            } finally {
                deleteInFlight = false
            }
        }
    }

    fun onSyncAllPending() {
        viewModelScope.launch {
            if (syncAllPending() is Result.Failure) {
                _state.update {
                    it.copy(errorKey = "survey_error_generic", errorSeq = it.errorSeq + 1)
                }
            }
        }
    }

    /** Drops every survey incl. this one; the host pops back to the list. */
    fun onClearAllSurveys() {
        viewModelScope.launch {
            when (clearAllSurveys()) {
                is Result.Success -> allPhotoRefs.forEach { deleteSurveyPhoto(it) }
                is Result.Failure -> _state.update {
                    it.copy(errorKey = "survey_error_generic", errorSeq = it.errorSeq + 1)
                }
            }
        }
    }

    fun onSignOut() {
        viewModelScope.launch { signOut() }
    }

    fun onErrorShown() {
        _state.update { it.copy(errorKey = null) }
    }

    private fun startObserving() {
        val previous = observeJob
        previous?.cancel()
        observeJob = viewModelScope.launch {
            previous?.join()
            try {
                observeSurveyById(surveyId).collect { result ->
                    when (result) {
                        is Result.Success -> _state.update {
                            it.copy(
                                isLoading = false,
                                loadFailed = false,
                                survey = result.value,
                                notFound = result.value == null,
                            )
                        }
                        is Result.Failure -> _state.update {
                            // Keep an already-loaded survey visible on a
                            // transient failure (media detail pattern).
                            it.copy(isLoading = false, loadFailed = it.survey == null)
                        }
                    }
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Exception) {
                _state.update { it.copy(isLoading = false, loadFailed = it.survey == null) }
            }
        }
    }
}
