package com.template.feature.fieldsync.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.foundation.clipboard.ClipboardPort
import com.template.core.foundation.result.Result
import com.template.domain.network.usecase.ObserveNetworkUseCase
import com.template.domain.survey.model.Survey
import com.template.domain.survey.model.SyncStatus
import com.template.domain.survey.usecase.ClearAllSurveysUseCase
import com.template.domain.survey.usecase.DeleteSurveyPhotoUseCase
import com.template.domain.survey.usecase.DeleteSurveyUseCase
import com.template.domain.survey.usecase.ObserveSessionEmailUseCase
import com.template.domain.survey.usecase.ObserveSurveyByIdUseCase
import com.template.domain.survey.usecase.ObserveSurveysUseCase
import com.template.domain.survey.usecase.SignOutUseCase
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.UiText
import com.template.domain.survey.usecase.SyncAllPendingUseCase
import com.template.feature.fieldsync.R
import com.template.feature.fieldsync.common.confirmClearSurveys
import com.template.feature.fieldsync.common.formatCoordinates
import com.template.feature.fieldsync.common.formatDecimal
import com.template.feature.fieldsync.common.formatDetailTimestamp
import com.template.feature.fieldsync.common.surveyErrorKeyToUiText
import com.template.feature.fieldsync.common.toSurveyUiText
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
    /** Latches once clear-all finished (incl. photo cleanup) so the host can pop safely. */
    val cleared: Boolean = false,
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
    private val notifier: NotificationCenter,
    private val clipboard: ClipboardPort,
    private val observeNetwork: ObserveNetworkUseCase,
) : ViewModel() {

    /** Photo refs of all currently observed surveys (clear-all cleanup). */
    private var allPhotoRefs: List<String> = emptyList()
    private var surveyCount = 0
    private var clearInFlight = false

    private val _state = MutableStateFlow(SubmissionDetailUiState())
    val state: StateFlow<SubmissionDetailUiState> = _state.asStateFlow()

    private var observeJob: Job? = null
    private var deleteInFlight = false
    private var syncInFlight = false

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

    fun retry() {
        _state.update { it.copy(isLoading = true, loadFailed = false, notFound = false) }
        startObserving()
    }

    /**
     * Delete button: confirms via the app-wide dialog queue, then deletes.
     * The in-flight guard covers confirm+delete, so double-taps can never
     * stack dialogs. Success enqueues a toast before the deleted latch
     * pops the screen — it renders on the list underneath.
     */
    fun onDeleteClicked() {
        if (deleteInFlight || _state.value.isDeleting || _state.value.deleted) return
        deleteInFlight = true
        viewModelScope.launch {
            try {
                val confirmed = notifier.confirmDialog(
                    title = UiText.Res(R.string.fs_delete_confirm_title),
                    message = UiText.Res(
                        R.string.fs_delete_confirm_message,
                        _state.value.survey?.locationName.orEmpty(),
                    ),
                    confirmLabel = UiText.Res(R.string.fs_delete),
                    dismissLabel = UiText.Res(R.string.fs_cancel),
                    destructive = true,
                    severity = NotificationSeverity.ERROR,
                )
                if (!confirmed) return@launch
                _state.update { it.copy(isDeleting = true) }
                when (val result = deleteSurvey(surveyId)) {
                    is Result.Success -> {
                        // The survey row is gone; its private photo goes too.
                        _state.value.survey?.photoRef?.let { deleteSurveyPhoto(it) }
                        notifier.toast(
                            UiText.Res(R.string.fs_deleted_toast),
                            severity = NotificationSeverity.SUCCESS,
                        )
                        _state.update {
                            it.copy(isDeleting = false, deleted = true)
                        }
                    }
                    is Result.Failure -> {
                        _state.update { it.copy(isDeleting = false) }
                        notifier.snackbar(
                            result.error.toSurveyUiText(),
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
     * Copies a compact plain-text summary of this survey (location,
     * coordinates, timestamp, key metrics and notes) to the clipboard.
     * Never shares files or launches an external intent; clipboard errors
     * surface as an error snackbar.
     */
    fun onCopyDetailsClicked() {
        if (_state.value.isDeleting) return
        val survey = _state.value.survey ?: return
        val copied = clipboard.copyText(
            buildSurveySummary(survey),
            label = "FieldSync survey",
        )
        viewModelScope.launch {
            notifier.snackbar(
                UiText.Res(
                    if (copied) R.string.fs_copy_success else R.string.fs_copy_failed,
                ),
                severity = if (copied) NotificationSeverity.SUCCESS else NotificationSeverity.ERROR,
            )
        }
    }

    private fun buildSurveySummary(survey: Survey): String = buildString {
        appendLine(survey.locationName)
        appendLine(survey.sector)
        val lat = survey.latitude
        val lng = survey.longitude
        if (lat != null && lng != null) {
            appendLine(formatCoordinates(lat, lng))
        }
        appendLine(formatDetailTimestamp(survey.collectedAt))
        survey.canopyCoverPct?.let { appendLine("Canopy cover: ${formatDecimal(it)}%") }
        survey.soilMoisturePct?.let { appendLine("Soil moisture: ${formatDecimal(it)}%") }
        survey.speciesId?.let { appendLine("Species: $it") }
        survey.collector?.let { appendLine("Collector: $it") }
        if (survey.notes.isNotBlank()) {
            appendLine()
            append(survey.notes.trim())
        }
    }.trimEnd()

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

    /** Drops every survey incl. this one; [SubmissionDetailUiState.cleared] pops the host. */
    fun onClearAllSurveys() {
        if (clearInFlight) return
        clearInFlight = true
        viewModelScope.launch {
            try {
                if (!notifier.confirmClearSurveys(surveyCount)) return@launch
                val photoRefs = allPhotoRefs
                when (clearAllSurveys()) {
                    is Result.Success -> {
                        photoRefs.forEach { deleteSurveyPhoto(it) }
                        _state.update { it.copy(cleared = true) }
                    }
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
