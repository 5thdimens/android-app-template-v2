package com.template.feature.fieldsync.surveys

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.foundation.result.Result
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.UiText
import com.template.domain.network.usecase.ObserveNetworkUseCase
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
import com.template.feature.fieldsync.R
import com.template.feature.fieldsync.common.confirmClearSurveys
import com.template.feature.fieldsync.common.surveyErrorKeyToUiText
import com.template.feature.fieldsync.common.toSurveyUiText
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
    private val notifier: NotificationCenter,
    private val observeNetwork: ObserveNetworkUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(SurveysUiState())
    val state: StateFlow<SurveysUiState> = _state.asStateFlow()

    private var observeJob: Job? = null
    private var downloadInFlight = false
    private var syncInFlight = false
    private var clearInFlight = false
    private var signOutInFlight = false

    init {
        startObserving()
        viewModelScope.launch {
            observeSessionEmail().collect { email ->
                _state.update { it.copy(sessionEmail = email) }
            }
        }
    }

    fun retry() {
        _state.update { it.copy(isLoading = true, loadFailed = false) }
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
                    is Result.Failure -> notifier.snackbar(
                        result.error.toSurveyUiText(),
                        severity = NotificationSeverity.ERROR,
                    )
                }
            } finally {
                downloadInFlight = false
            }
        }
    }

    /** Alerts sheet: mark the queued submissions synced (observation updates the pills). */
    fun onSyncAllPending() {
        if (syncInFlight) return
        syncInFlight = true
        viewModelScope.launch {
            try {
                val network = (observeNetwork.current() as? Result.Success)?.value
                if (network == null) {
                    showGenericError()
                    return@launch
                }
                if (!network.isOnline) {
                    notifier.snackbar(
                        UiText.Res(R.string.fs_error_offline_sync),
                        severity = NotificationSeverity.WARNING,
                    )
                    return@launch
                }
                if (network.isMetered) {
                    val proceed = notifier.confirmDialog(
                        title = UiText.Res(R.string.fs_metered_sync_title),
                        message = UiText.Res(R.string.fs_metered_sync_message),
                        confirmLabel = UiText.Res(R.string.fs_continue),
                        dismissLabel = UiText.Res(R.string.fs_cancel),
                    )
                    if (!proceed) return@launch
                }
                if (syncAllPending() is Result.Failure) {
                    showGenericError()
                }
            } finally {
                syncInFlight = false
            }
        }
    }

    /** Alerts sheet: drop all surveys + the templates gate; the empty state takes over. */
    fun onClearAllSurveys() {
        if (clearInFlight) return
        clearInFlight = true
        viewModelScope.launch {
            try {
                if (!notifier.confirmClearSurveys(_state.value.surveys.size)) return@launch
                val photoRefs = _state.value.surveys.mapNotNull { it.photoRef }
                when (clearAllSurveys()) {
                    is Result.Success -> photoRefs.forEach { deleteSurveyPhoto(it) }
                    is Result.Failure -> showGenericError()
                }
            } finally {
                clearInFlight = false
            }
        }
    }

    /** Alerts sheet sign-out; the host navigates back to Sign In. */
    fun onSignOut() {
        if (signOutInFlight) return
        signOutInFlight = true
        viewModelScope.launch {
            try {
                signOut()
            } finally {
                signOutInFlight = false
            }
        }
    }

    private fun showGenericError() {
        notifier.snackbar(
            surveyErrorKeyToUiText("survey_error_generic"),
            severity = NotificationSeverity.ERROR,
        )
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
