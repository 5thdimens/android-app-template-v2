package com.template.feature.fieldsync

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.notifications.DefaultNotificationCenter
import com.template.core.notifications.LocalNotificationCenter
import com.template.domain.survey.port.SessionPort
import com.template.domain.survey.usecase.SignInUseCase
import com.template.feature.fieldsync.auth.SignInScreen
import com.template.feature.fieldsync.auth.SignInViewModel
import com.template.uikit.theme.Theme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private class FakeSessionPort : SessionPort {
    override fun observeSignedIn(): Flow<Boolean> = MutableStateFlow(false)
    override fun observeEmail(): Flow<String> = MutableStateFlow("")
    override suspend fun signIn(email: String, password: String): AppResult<Unit> =
        Result.Success(Unit)

    override suspend fun signOut(): AppResult<Unit> = Result.Success(Unit)
}

/**
 * Regression: rapid double-tap on "Forgot your password?" must not stack
 * two dialogs in the app-wide queue (the old boolean-state dialog was
 * idempotent), and the guard must reset after the dialog resolves.
 */
class SignInForgotDialogTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun doubleTapForgot_showsSingleDialog_andGuardResetsAfterDismiss() {
        val center = DefaultNotificationCenter()
        val viewModel = SignInViewModel(SignInUseCase(FakeSessionPort()), center)
        composeRule.setContent {
            CompositionLocalProvider(LocalNotificationCenter provides center) {
                Theme {
                    SignInScreen(viewModel = viewModel, onSignedIn = {})
                }
            }
        }

        composeRule.onNodeWithText("Forgot your password?").performScrollTo()
        composeRule.onNodeWithText("Forgot your password?").performClick()
        composeRule.onNodeWithText("Forgot your password?").performClick()
        composeRule.waitForIdle()

        assertEquals(
            "double tap must queue exactly one dialog",
            1,
            center.dialogs.value.size,
        )

        // Resolve it; a later tap must be able to show it again.
        center.dismissCurrentDialog()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Forgot your password?").performClick()
        composeRule.waitForIdle()
        assertEquals(1, center.dialogs.value.size)
    }
}
