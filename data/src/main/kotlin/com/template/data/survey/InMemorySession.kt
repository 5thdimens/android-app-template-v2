package com.template.data.survey

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.survey.port.SessionPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Local fake session (MVP): any well-formed email + non-blank password
 * signs in for this process only. No credentials are stored or sent
 * anywhere — a real auth implementation replaces this behind
 * [SessionPort] when a backend exists.
 */
class InMemorySession : SessionPort {

    private val signedIn = MutableStateFlow(false)
    private val emailFlow = MutableStateFlow("")

    override fun observeSignedIn(): Flow<Boolean> = signedIn

    override fun observeEmail(): Flow<String> = emailFlow

    override suspend fun signIn(email: String, password: String): AppResult<Unit> {
        val trimmed = email.trim()
        if (!EMAIL_REGEX.matches(trimmed) || password.isBlank()) {
            return Result.Failure(
                AppError.Business(
                    code = "ERR_SESSION_INVALID_CREDENTIALS",
                    message = "Invalid email or password",
                    userFacingKey = "survey_error_invalid_credentials",
                ),
            )
        }
        signedIn.value = true
        emailFlow.value = trimmed
        return Result.Success(Unit)
    }

    override suspend fun signOut(): AppResult<Unit> {
        signedIn.value = false
        emailFlow.value = ""
        return Result.Success(Unit)
    }

    private companion object {
        // Deliberately permissive local check (something@something.tld);
        // real validation/verification belongs to the future auth backend.
        val EMAIL_REGEX = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    }
}
