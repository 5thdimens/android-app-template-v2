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
import com.template.domain.settings.model.ThemeId
import com.template.domain.settings.model.ThemeMode
import com.template.domain.settings.model.UserPreferences
import com.template.domain.settings.port.UserPreferencesPort
import com.template.domain.settings.usecase.ObserveUserPreferencesUseCase
import com.template.domain.settings.usecase.SetThemeIdUseCase
import com.template.domain.settings.usecase.SetThemeModeUseCase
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

private class FakeUserPreferencesPort(
    initial: UserPreferences = UserPreferences(),
) : UserPreferencesPort {
    val flow = MutableStateFlow(initial)
    override val preferences: Flow<UserPreferences> = flow
    override suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit> {
        flow.value = flow.value.copy(themeMode = mode)
        return Result.Success(Unit)
    }
    override suspend fun setThemeId(themeId: ThemeId): AppResult<Unit> {
        flow.value = flow.value.copy(themeId = themeId)
        return Result.Success(Unit)
    }
    override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> =
        Result.Success(Unit)
}

private class FakeSessionPort : SessionPort {
    override fun observeSignedIn(): Flow<Boolean> = MutableStateFlow(false)
    override fun observeEmail(): Flow<String> = MutableStateFlow("")
    override suspend fun signIn(email: String, password: String): AppResult<Unit> =
        Result.Success(Unit)

    override suspend fun signOut(): AppResult<Unit> = Result.Success(Unit)
}

/**
 * The on-login appearance switcher persists through the same
 * use cases Settings uses, and the ViewModel state follows the
 * persisted flow (so the segmented selection tracks the shell theme).
 */
class SignInThemeSwitcherTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tappingLightSegment_persistsMode_andUpdatesState() {
        val center = DefaultNotificationCenter()
        val prefsPort = FakeUserPreferencesPort()
        val viewModel = SignInViewModel(
            SignInUseCase(FakeSessionPort()),
            center,
            ObserveUserPreferencesUseCase(prefsPort),
            SetThemeModeUseCase(prefsPort),
            SetThemeIdUseCase(prefsPort),
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalNotificationCenter provides center) {
                Theme {
                    SignInScreen(viewModel = viewModel, onSignedIn = {})
                }
            }
        }

        composeRule.onNodeWithText("Appearance").assertExists()
        composeRule.onNodeWithText("Light").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(ThemeMode.LIGHT, prefsPort.flow.value.themeMode)
        assertEquals(ThemeMode.LIGHT, viewModel.state.value.themeMode)
        assertEquals(ThemeId.BREEZE, viewModel.state.value.themeId)
    }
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
        val prefsPort = FakeUserPreferencesPort()
        val viewModel = SignInViewModel(
            SignInUseCase(FakeSessionPort()),
            center,
            ObserveUserPreferencesUseCase(prefsPort),
            SetThemeModeUseCase(prefsPort),
            SetThemeIdUseCase(prefsPort),
        )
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
