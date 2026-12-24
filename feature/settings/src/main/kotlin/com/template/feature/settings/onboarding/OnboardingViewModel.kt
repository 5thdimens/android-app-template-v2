package com.template.feature.settings.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.foundation.result.Result
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.UiText
import com.template.domain.settings.usecase.SetOnboardingCompletedUseCase
import com.template.feature.settings.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Immutable first-run state (UDF). */
data class OnboardingUiState(
    val page: Int = 0,
    /** Persisted completion; the screen navigates on it, then [OnboardingViewModel.onFinishedNavigated] clears it. */
    val finished: Boolean = false,
    /** True while the completion flag is being written; controls are frozen. */
    val saving: Boolean = false,
) {
    val isFirstPage: Boolean get() = page == 0
    val isLastPage: Boolean get() = page == OnboardingViewModel.PAGE_COUNT - 1
}

/**
 * Minimal first-run flow. Completing (Get started or Skip) persists the
 * onboarding flag; the host only navigates after the write succeeds, so a
 * failed write keeps the user here with an error instead of re-showing the
 * flow on every launch silently.
 */
class OnboardingViewModel(
    private val setOnboardingCompleted: SetOnboardingCompletedUseCase,
    private val notifier: NotificationCenter,
) : ViewModel() {

    private val _state = MutableStateFlow(OnboardingUiState())
    val state: StateFlow<OnboardingUiState> = _state.asStateFlow()

    /** Synchronous guard so a double-tap on the final action persists once. */
    private var completeInFlight = false

    fun onNext() {
        val current = _state.value
        if (current.saving) return
        if (current.isLastPage) {
            complete()
        } else {
            _state.update { it.copy(page = it.page + 1) }
        }
    }

    fun onBack() {
        _state.update { current ->
            if (current.saving || current.isFirstPage) current else current.copy(page = current.page - 1)
        }
    }

    fun onSkip() {
        complete()
    }

    /** Clears the one-shot navigation signal after the host has navigated. */
    fun onFinishedNavigated() {
        _state.update { it.copy(finished = false) }
    }

    private fun complete() {
        if (completeInFlight) return
        completeInFlight = true
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                when (setOnboardingCompleted(true)) {
                    is Result.Success -> _state.update { it.copy(saving = false, finished = true) }
                    is Result.Failure -> {
                        _state.update { it.copy(saving = false) }
                        notifier.snackbar(
                            UiText.Res(R.string.onboarding_save_error),
                            severity = NotificationSeverity.ERROR,
                        )
                    }
                }
            } finally {
                completeInFlight = false
                _state.update { if (it.saving) it.copy(saving = false) else it }
            }
        }
    }

    companion object {
        const val PAGE_COUNT = 3
    }
}
