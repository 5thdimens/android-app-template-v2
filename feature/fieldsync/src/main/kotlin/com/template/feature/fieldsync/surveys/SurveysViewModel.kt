package com.template.feature.fieldsync.surveys

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.foundation.result.Result
import com.template.domain.survey.model.Survey
import com.template.domain.survey.model.SurveyCategory
import com.template.domain.survey.model.SyncStatus
import com.template.domain.survey.usecase.ClearAllSurveysUseCase
import com.template.domain.survey.usecase.DeleteSurveyPhotoUseCase
import com.template.domain.survey.usecase.DownloadTemplatesUseCase
import com.template.domain.survey.usecase.ObserveSessionEmailUseCase
import com.template.domain.survey.usecase.ObserveSurveysUseCase
import com.template.domain.survey.usecase.ObserveTemplatesDownloadedUseCase
import com.template.domain.survey.usecase.SignOutUseCase
import com.template.domain.survey.usecase.SyncAllPendingUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** List filters exactly as the design chips: All / Pending Sync / Flora / Hydrology. */
enum class SurveyFilter { ALL, PENDING, FLORA, HYDROLOGY }

data class SurveysUiState(
    val isLoading: Boolean = true,
    val templatesDownloaded: Boolean = false,
    val surveys: List<Survey> = emptyList(),
    val query: String = "",
    val filter: SurveyFilter = SurveyFilter.ALL,
    val newestFirst: Boolean = true,
    val loadFailed: Boolean = false,
    val errorKey: String? = null,
    val errorSeq: Long = 0,
    val actionMessage: String? = null,
    val sessionEmail: String = "",
) {
    /** Queued submissions (pending + drafts) — the alerts-sheet count. */
    val pendingCount: Int
        get() = surveys.count {
            it.syncStatus == SyncStatus.PENDING || it.syncStatus == SyncStatus.DRAFT
        }

    /** Surveys after query + filter + sort (display models stay domain rows). */
    val visibleSurveys: List<Survey>
        get() {
            val q = query.trim()
            val filtered = surveys.filter { survey ->
                val queryMatches = q.isEmpty() ||
                    survey.locationName.contains(q, ignoreCase = true) ||
                    survey.sector.contains(q, ignoreCase = true) ||
                    survey.category.name.contains(q, ignoreCase = true) ||
                    survey.speciesId?.contains(q, ignoreCase = true) == true ||
                    survey.collector?.contains(q, ignoreCase = true) == true
                val filterMatches = when (filter) {
                    SurveyFilter.ALL -> true
                    SurveyFilter.PENDING -> survey.syncStatus == SyncStatus.PENDING ||
                        survey.syncStatus == SyncStatus.DRAFT
                    SurveyFilter.FLORA -> survey.category == SurveyCategory.FLORA
                    SurveyFilter.HYDROLOGY -> survey.category == SurveyCategory.HYDROLOGY
                }
                queryMatches && filterMatches
            }
            return if (newestFirst) {
                filtered.sortedByDescending { it.collectedAt }
            } else {
                filtered.sortedBy { it.collectedAt }
            }
        }
}

/**
 * Surveys list (UDF): observes surveys + template gate, owns query/filter/
 * sort locally (pure display state — no domain round-trips).
 */
class SurveysViewModel(
    private val observeSurveys: ObserveSurveysUseCase,
    private val observeTemplatesDownloaded: ObserveTemplatesDownloadedUseCase,
    private val downloadTemplates: DownloadTemplatesUseCase,
    private val observeSessionEmail: ObserveSessionEmailUseCase,
    private val syncAllPending: SyncAllPendingUseCase,
    private val clearAllSurveys: ClearAllSurveysUseCase,
    private val signOut: SignOutUseCase,
    private val deleteSurveyPhoto: DeleteSurveyPhotoUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(SurveysUiState())
    val state: StateFlow<SurveysUiState> = _state.asStateFlow()

    private var observeJob: Job? = null
    private var downloadInFlight = false

    init {
        startObserving()
        viewModelScope.launch {
            observeSessionEmail().collect { email ->
                _state.update { it.copy(sessionEmail = email) }
            }
        }
    }

    fun retry() {
        _state.update { it.copy(isLoading = true, loadFailed = false, errorKey = null) }
        startObserving()
    }

    fun onQueryChange(value: String) {
        _state.update { it.copy(query = value) }
    }

    fun onFilterChange(filter: SurveyFilter) {
        _state.update { it.copy(filter = filter) }
    }

    fun onToggleSort() {
        _state.update { it.copy(newestFirst = !it.newestFirst) }
    }

    fun onDownloadTemplates() {
        if (downloadInFlight) return
        downloadInFlight = true
        viewModelScope.launch {
            try {
                when (val result = downloadTemplates()) {
                    is Result.Success -> Unit // observation picks the seeds up
                    is Result.Failure -> _state.update {
                        it.copy(
                            errorKey = (result.error as? com.template.core.foundation.error.AppError.Business)
                                ?.userFacingKey ?: "survey_error_generic",
                            errorSeq = it.errorSeq + 1,
                        )
                    }
                }
            } finally {
                downloadInFlight = false
            }
        }
    }

    /** Alerts sheet: mark the queued submissions synced (observation updates the pills). */
    fun onSyncAllPending() {
        viewModelScope.launch {
            if (syncAllPending() is Result.Failure) {
                _state.update {
                    it.copy(errorKey = "survey_error_generic", errorSeq = it.errorSeq + 1)
                }
            }
        }
    }

    /** Alerts sheet: drop all surveys + the templates gate; the empty state takes over. */
    fun onClearAllSurveys() {
        viewModelScope.launch {
            when (clearAllSurveys()) {
                is Result.Success -> _state.value.surveys
                    .mapNotNull { it.photoRef }
                    .forEach { deleteSurveyPhoto(it) }
                is Result.Failure -> _state.update {
                    it.copy(errorKey = "survey_error_generic", errorSeq = it.errorSeq + 1)
                }
            }
        }
    }

    /** Alerts sheet sign-out; the host navigates back to Sign In. */
    fun onSignOut() {
        viewModelScope.launch { signOut() }
    }

    /** One-shot snackbar copy key set by transient actions (export/share stubs live in the screen; this is for VM-raised messages). */
    fun onActionMessage(message: String?) {
        _state.update { it.copy(actionMessage = message) }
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
                combine(observeSurveys(), observeTemplatesDownloaded()) { result, downloaded ->
                    result to downloaded
                }.collect { (result, downloaded) ->
                    when (result) {
                        is Result.Success -> _state.update {
                            it.copy(
                                isLoading = false,
                                loadFailed = false,
                                surveys = result.value,
                                templatesDownloaded = downloaded,
                            )
                        }
                        is Result.Failure -> _state.update {
                            it.copy(isLoading = false, loadFailed = true)
                        }
                    }
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Exception) {
                _state.update { it.copy(isLoading = false, loadFailed = true) }
            }
        }
    }
}
