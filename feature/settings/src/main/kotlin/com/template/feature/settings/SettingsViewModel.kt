package com.template.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.settings.model.ThemeId
import com.template.domain.settings.model.ThemeMode
import com.template.domain.settings.model.UserPreferences
import com.template.domain.settings.usecase.ObserveUserPreferencesUseCase
import com.template.domain.settings.usecase.SetOnboardingCompletedUseCase
import com.template.domain.settings.usecase.SetThemeIdUseCase
import com.template.domain.settings.usecase.SetThemeModeUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Immutable settings UI state (UDF). */
data class SettingsUiState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val themeId: ThemeId = ThemeId.BREEZE,
    val onboardingCompleted: Boolean = false,
    /**
     * One-shot save-failure signal: the screen shows it as a snackbar and
     * consumes it via [SettingsViewModel.onSaveErrorShown]. The VM owns both
     * the signal and its consumption, so no screen-side high-water mark can
     * survive process death and suppress later errors.
     */
    val saveErrorPending: Boolean = false,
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

    /**
     * Serializes preference writes in launch order: rapid taps each launch
     * a coroutine, and without this an older slow write could finish after
     * a newer one and overwrite the user's latest choice on disk. Results
     * are published in that same order so a newer success also supersedes
     * an older, not-yet-consumed failure signal.
     */
    private val writeMutex = Mutex()

    private suspend fun runWrite(write: suspend () -> AppResult<Unit>) {
        writeMutex.withLock {
            val result = write()
            _state.update { it.copy(saveErrorPending = result is Result.Failure) }
        }
    }

    init {
        viewModelScope.launch {
            // Restart loop (mirrors Camera/Detail VMs): the use case
            // already degrades failures to defaults and never completes,
            // but a contract-violating flow (e.g. a synchronously throwing
            // port getter escaping the use case) must not freeze this
            // screen forever — re-subscribe with capped backoff instead.
            // Cancellation/Error always propagate.
            var attempt = 0
            while (true) {
                try {
                    observeUserPreferences()
                        .onEach { attempt = 0 }
                        .collect { prefs: UserPreferences ->
                            _state.update {
                                it.copy(
                                    themeMode = prefs.themeMode,
                                    themeId = prefs.themeId,
                                    onboardingCompleted = prefs.onboardingCompleted,
                                )
                            }
                        }
                    // Upstream completed without error (contract says it
                    // never does): fall through to the backoff + restart
                    // rather than freezing until recreation.
                } catch (cause: CancellationException) {
                    throw cause
                } catch (cause: Error) {
                    throw cause
                } catch (cause: Exception) {
                    // Fall through to backoff + restart below.
                }
                delay(restartBackoffMs(attempt))
                attempt++
            }
        }
    }

    private fun restartBackoffMs(attempt: Int): Long =
        minOf(RESTART_BASE_DELAY_MS shl attempt.coerceAtMost(4), RESTART_MAX_DELAY_MS)

    fun onThemeModeChange(mode: ThemeMode) {
        viewModelScope.launch {
            runWrite { setThemeMode(mode) }
        }
    }

    fun onThemeIdChange(themeId: ThemeId) {
        viewModelScope.launch {
            runWrite { setThemeId(themeId) }
        }
    }

    /** Resets the onboarding flag so the first-run flow can be replayed. */
    fun onRestartOnboarding() {
        viewModelScope.launch {
            runWrite { setOnboardingCompleted(false) }
        }
    }

    /**
     * Consumes the one-shot save-error signal after the screen has shown it
     * (mirrors CameraViewModel.onCapturedNavigated). Because consumption
     * lives in the ViewModel — not in saveable screen state — a process
     * death restarts with a clean slate and can never suppress later errors.
     */
    fun onSaveErrorShown() {
        _state.update { it.copy(saveErrorPending = false) }
    }

    private companion object {
        const val RESTART_BASE_DELAY_MS = 500L
        const val RESTART_MAX_DELAY_MS = 5_000L
    }
}
