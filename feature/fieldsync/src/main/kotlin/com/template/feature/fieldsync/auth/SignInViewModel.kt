package com.template.feature.fieldsync.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.foundation.result.Result
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.domain.survey.usecase.SignInUseCase
import com.template.feature.fieldsync.common.toSurveyUiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
) : ViewModel() {

    private val _state = MutableStateFlow(SignInUiState())
    val state: StateFlow<SignInUiState> = _state.asStateFlow()

    private var submitInFlight = false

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
