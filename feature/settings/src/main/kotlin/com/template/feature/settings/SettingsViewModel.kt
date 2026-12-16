package com.template.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.foundation.result.Result
import com.template.domain.settings.model.ThemeId
import com.template.domain.settings.model.ThemeMode
import com.template.domain.settings.model.UserPreferences
import com.template.domain.settings.usecase.ObserveUserPreferencesUseCase
import com.template.domain.settings.usecase.SetOnboardingCompletedUseCase
import com.template.domain.settings.usecase.SetThemeIdUseCase
import com.template.domain.settings.usecase.SetThemeModeUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Immutable settings UI state (UDF). */
data class SettingsUiState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val themeId: ThemeId = ThemeId.BREEZE,
    val onboardingCompleted: Boolean = false,
    /** One-shot save-failure signal, consumed by the screen as a snackbar. */
    val saveErrorSeq: Int = 0,
)

/**
 * Settings state holder: observes persisted preferences and writes theme /
 * onboarding choices through use cases. Writes are optimistic-free — the
 * persisted flow is the source of truth, so UI and storage never disagree.
 */
class SettingsViewModel(
    observeUserPreferences: ObserveUserPreferencesUseCase,
    private val setThemeMode: SetThemeModeUseCase,
    private val setOnboardingCompleted: SetOnboardingCompletedUseCase,
    private val setThemeId: SetThemeIdUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            observeUserPreferences()
                // Port/use-case already degrade failures to defaults; this
                // catch is only a final guard. Cancellation/Error MUST be
                // rethrown — swallowing CancellationException here would
                // break structured cancellation of this collector.
                .catch { cause ->
                    if (cause is CancellationException || cause is Error) throw cause
                }
                .collect { prefs: UserPreferences ->
                    _state.update {
                        it.copy(
                            themeMode = prefs.themeMode,
                            themeId = prefs.themeId,
                            onboardingCompleted = prefs.onboardingCompleted,
                        )
                    }
                }
        }
    }

    fun onThemeModeChange(mode: ThemeMode) {
        viewModelScope.launch {
            if (setThemeMode(mode) is Result.Failure) {
                _state.update { it.copy(saveErrorSeq = it.saveErrorSeq + 1) }
            }
        }
    }

    fun onThemeIdChange(themeId: ThemeId) {
        viewModelScope.launch {
            if (setThemeId(themeId) is Result.Failure) {
                _state.update { it.copy(saveErrorSeq = it.saveErrorSeq + 1) }
            }
        }
    }

    /** Resets the onboarding flag so the first-run flow can be replayed. */
    fun onRestartOnboarding() {
        viewModelScope.launch {
            if (setOnboardingCompleted(false) is Result.Failure) {
                _state.update { it.copy(saveErrorSeq = it.saveErrorSeq + 1) }
            }
        }
    }
}
