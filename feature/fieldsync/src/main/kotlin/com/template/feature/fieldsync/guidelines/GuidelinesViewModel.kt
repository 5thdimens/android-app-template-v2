package com.template.feature.fieldsync.guidelines

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.foundation.result.Result
import com.template.domain.survey.model.SyncStatus
import com.template.domain.survey.usecase.ClearAllSurveysUseCase
import com.template.domain.survey.usecase.DeleteSurveyPhotoUseCase
import com.template.domain.survey.usecase.ObserveSessionEmailUseCase
import com.template.domain.survey.usecase.ObserveSurveysUseCase
import com.template.domain.survey.usecase.SignOutUseCase
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.UiText
import com.template.domain.network.usecase.ObserveNetworkUseCase
import com.template.domain.survey.usecase.SyncAllPendingUseCase
import com.template.feature.fieldsync.R
import com.template.feature.fieldsync.common.confirmClearSurveys
import com.template.feature.fieldsync.common.surveyErrorKeyToUiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class GuidelinesUiState(
    val sessionEmail: String = "",
    /** Queued submissions (pending + drafts) for the alerts sheet. */
    val pendingCount: Int = 0,
    /** SOP/compliance filter text (large-bar search toggle). */
    val query: String = "",
    val showSearch: Boolean = false,
)

/**
 * Guidelines tab (UDF): the SOP content is static, so this ViewModel only
 * feeds the top-bar alerts sheet (session email, pending count, and its
 * sync / clear / sign-out actions) — mirroring the Surveys tab wiring.
 */
class GuidelinesViewModel(
    private val observeSurveys: ObserveSurveysUseCase,
    private val observeSessionEmail: ObserveSessionEmailUseCase,
    private val syncAllPending: SyncAllPendingUseCase,
    private val clearAllSurveys: ClearAllSurveysUseCase,
    private val signOut: SignOutUseCase,
    private val deleteSurveyPhoto: DeleteSurveyPhotoUseCase,
    private val notifier: NotificationCenter,
    private val observeNetwork: ObserveNetworkUseCase,
) : ViewModel() {

    /** Photo refs of all currently observed surveys (clear-all cleanup). */
    private var allPhotoRefs: List<String> = emptyList()
    private var surveyCount = 0
    private var clearInFlight = false
    private var syncInFlight = false

    private val _state = MutableStateFlow(GuidelinesUiState())
    val state: StateFlow<GuidelinesUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            observeSessionEmail().collect { email ->
                _state.update { it.copy(sessionEmail = email) }
            }
        }
        viewModelScope.launch {
            observeSurveys().collect { result ->
                if (result is Result.Success) {
                    allPhotoRefs = result.value.mapNotNull { it.photoRef }
                    surveyCount = result.value.size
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

    fun onClearAllSurveys() {
        if (clearInFlight) return
        clearInFlight = true
        viewModelScope.launch {
            try {
                if (!notifier.confirmClearSurveys(surveyCount)) return@launch
                val photoRefs = allPhotoRefs
                when (clearAllSurveys()) {
                    is Result.Success -> photoRefs.forEach { deleteSurveyPhoto(it) }
                    is Result.Failure -> showGenericError()
                }
            } finally {
                clearInFlight = false
            }
        }
    }

    fun onSignOut() {
        viewModelScope.launch { signOut() }
    }

    fun onQueryChange(value: String) {
        _state.update { it.copy(query = value) }
    }

    /** Search icon toggles the filter pill; hiding it clears the query. */
    fun onToggleSearch() {
        _state.update {
            val next = !it.showSearch
            it.copy(showSearch = next, query = if (next) it.query else "")
        }
    }

    private fun showGenericError() {
        notifier.snackbar(
            surveyErrorKeyToUiText("survey_error_generic"),
            severity = NotificationSeverity.ERROR,
        )
    }
}
