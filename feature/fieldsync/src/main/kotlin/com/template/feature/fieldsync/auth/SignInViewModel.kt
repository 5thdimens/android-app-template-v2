package com.template.feature.fieldsync.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.foundation.result.Result
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.UiText
import com.template.domain.settings.model.ThemeId
import com.template.domain.settings.model.ThemeMode
import com.template.domain.settings.usecase.ObserveUserPreferencesUseCase
import com.template.domain.settings.usecase.SetThemeIdUseCase
import com.template.domain.settings.usecase.SetThemeModeUseCase
import com.template.domain.survey.usecase.SignInUseCase
import com.template.feature.fieldsync.R
import com.template.feature.fieldsync.common.toSurveyUiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SignInUiState(
    // Demo defaults from the stitch Sign In mock (prefilled collector).
    val email: String = "elena.vance@fieldsync.org",
    val password: String = "sector4phase2",
    val collectorName: String = "Elena Vance",
    val passwordVisible: Boolean = false,
    val isCreateAccountMode: Boolean = false,
    val emailError: Boolean = false,
    val passwordError: Boolean = false,
    val collectorNameError: Boolean = false,
    val isSubmitting: Boolean = false,
    val signedIn: Boolean = false,
    // Persisted appearance, driven by the on-login theme switcher and
    // mirrored in Settings (single DataStore-backed source of truth).
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val themeId: ThemeId = ThemeId.BREEZE,
) {
    /** Single inline error line, stitch priority: email > password > name. */
    val firstError: SignInFieldError?
        get() = when {
            emailError -> SignInFieldError.EMAIL
            passwordError -> SignInFieldError.PASSWORD
            collectorNameError -> SignInFieldError.COLLECTOR_NAME
            else -> null
        }
}

enum class SignInFieldError { EMAIL, PASSWORD, COLLECTOR_NAME }

/** Local sign-in (UDF): validates inline, then delegates to [SignInUseCase]. */
class SignInViewModel(
    private val signIn: SignInUseCase,
    private val notifier: NotificationCenter,
    observeUserPreferences: ObserveUserPreferencesUseCase,
    private val setThemeMode: SetThemeModeUseCase,
    private val setThemeId: SetThemeIdUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(SignInUiState())
    val state: StateFlow<SignInUiState> = _state.asStateFlow()

    private var submitInFlight = false

    init {
        // Keep the login-page switcher in sync with the persisted
        // choice (including changes made later in Settings). Same
        // guard as SettingsViewModel: degrade silently, never swallow
        // CancellationException/Error.
        viewModelScope.launch {
            observeUserPreferences()
                .catch { cause ->
                    if (cause is CancellationException || cause is Error) throw cause
                }
                .collect { prefs ->
                    _state.update {
                        it.copy(themeMode = prefs.themeMode, themeId = prefs.themeId)
                    }
                }
        }
    }

    fun onThemeModeChange(mode: ThemeMode) {
        viewModelScope.launch {
            if (setThemeMode(mode) is Result.Failure) {
                notifier.snackbar(
                    UiText.Res(R.string.fs_theme_save_error),
                    severity = NotificationSeverity.ERROR,
                )
            }
        }
    }

    fun onThemeIdChange(themeId: ThemeId) {
        viewModelScope.launch {
            if (setThemeId(themeId) is Result.Failure) {
                notifier.snackbar(
                    UiText.Res(R.string.fs_theme_save_error),
                    severity = NotificationSeverity.ERROR,
                )
            }
        }
    }

    fun onEmailChange(value: String) {
        _state.update { it.copy(email = value, emailError = false) }
    }

    fun onPasswordChange(value: String) {
        _state.update { it.copy(password = value, passwordError = false) }
    }

    fun onCollectorNameChange(value: String) {
        _state.update { it.copy(collectorName = value, collectorNameError = false) }
    }

    fun onTogglePasswordVisibility() {
        _state.update { it.copy(passwordVisible = !it.passwordVisible) }
    }

    fun onToggleAuthMode() {
        _state.update {
            it.copy(
                isCreateAccountMode = !it.isCreateAccountMode,
                emailError = false,
                passwordError = false,
                collectorNameError = false,
            )
        }
    }

    fun onSubmit() {
        if (submitInFlight || _state.value.isSubmitting) return
        val current = _state.value
        val email = current.email.trim()
        val emailValid = EMAIL_REGEX.matches(email)
        val passwordValid = current.password.length >= MIN_PASSWORD_LENGTH
        val collectorValid = !current.isCreateAccountMode || current.collectorName.isNotBlank()
        if (!emailValid || !passwordValid || !collectorValid) {
            _state.update {
                it.copy(
                    emailError = !emailValid,
                    passwordError = !passwordValid,
                    collectorNameError = !collectorValid,
                )
            }
            return
        }
        submitInFlight = true
        viewModelScope.launch {
            try {
                _state.update { it.copy(isSubmitting = true) }
                when (val result = signIn(email, current.password)) {
                    is Result.Success -> _state.update {
                        it.copy(isSubmitting = false, signedIn = true)
                    }
                    is Result.Failure -> {
                        _state.update { it.copy(isSubmitting = false) }
                        notifier.snackbar(
                            result.error.toSurveyUiText(),
                            severity = NotificationSeverity.ERROR,
                        )
                    }
                }
            } finally {
                submitInFlight = false
            }
        }
    }

    companion object {
        const val MIN_PASSWORD_LENGTH: Int = 4
        val EMAIL_REGEX = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    }
}
