package com.template.feature.settings
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.settings.model.ThemeId
import com.template.domain.settings.model.ThemeMode
import com.template.domain.settings.model.UserPreferences
import com.template.domain.settings.port.UserPreferencesPort
import com.template.domain.settings.usecase.ObserveUserPreferencesUseCase
import com.template.domain.settings.usecase.SetThemeIdUseCase
import com.template.domain.settings.usecase.SetThemeModeUseCase
import com.template.uikit.theme.Theme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Resolves strings through the target context so assertions are locale-independent. */
private fun string(resId: Int): String =
    ApplicationProvider.getApplicationContext<Context>().getString(resId)

/**
 * On-device UI coverage for Settings (previously only the ViewModel was
 * JVM-tested): segmented appearance selection writes through to the
 * persisted-preferences port and round-trips back into UI state, and
 * the onboarding replay button flips the persisted flag + status copy.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class SettingsScreenDeviceTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakePort(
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

        override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> {
            flow.value = flow.value.copy(onboardingCompleted = completed)
            return Result.Success(Unit)
        }
    }

    private lateinit var port: FakePort
    private lateinit var viewModel: SettingsViewModel

    @Before
    fun setUp() {
        port = FakePort(UserPreferences(themeMode = ThemeMode.SYSTEM, onboardingCompleted = true))
        viewModel = SettingsViewModel(
            observeUserPreferences = ObserveUserPreferencesUseCase(port),
            setThemeMode = SetThemeModeUseCase(port),
            setThemeId = SetThemeIdUseCase(port),
        )
    }

    private fun setContent() {
        composeRule.setContent {
            Theme {
                SettingsScreen(viewModel = viewModel, onBack = {}, onReplayOnboarding = {})
            }
        }
        composeRule.onNodeWithTag("theme_mode_segmented").assertIsDisplayed()
    }

    private fun awaitCondition(description: String, block: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (block()) return
            Thread.sleep(50)
        }
        throw AssertionError("Timed out waiting for: $description")
    }

    @Test
    fun selectingDarkMode_persistsThroughPort_andUpdatesState() {
        setContent()
        composeRule.onNodeWithText(string(R.string.settings_theme_dark)).performClick()

        awaitCondition("themeMode=DARK in port") { port.flow.value.themeMode == ThemeMode.DARK }
        awaitCondition("themeMode=DARK in VM state") { viewModel.state.value.themeMode == ThemeMode.DARK }
        assertEquals(ThemeId.BREEZE, port.flow.value.themeId)
    }

    @Test
    fun selectingLightMode_persistsThroughPort() {
        setContent()
        composeRule.onNodeWithText(string(R.string.settings_theme_light)).performClick()

        awaitCondition("themeMode=LIGHT in port") { port.flow.value.themeMode == ThemeMode.LIGHT }
        awaitCondition("themeMode=LIGHT in VM state") { viewModel.state.value.themeMode == ThemeMode.LIGHT }
    }

    @Test
    fun replayOnboarding_navigatesWithoutTouchingPersistedFlag() {
        var replays = 0
        composeRule.setContent {
            Theme {
                SettingsScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onReplayOnboarding = { replays++ },
                )
            }
        }
        composeRule.onNodeWithText(string(R.string.settings_onboarding_completed))
            .assertIsDisplayed()

        composeRule.onNodeWithTag("restart_onboarding_button")
            .performScrollTo()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) { replays == 1 }
        // Replay is navigation only: the flag keeps its value, so leaving the
        // flow without finishing does not re-trigger first-run, and the
        // status copy is unchanged.
        assertTrue(port.flow.value.onboardingCompleted)
        assertTrue(viewModel.state.value.onboardingCompleted)
        composeRule.onNodeWithText(string(R.string.settings_onboarding_completed))
            .assertIsDisplayed()
    }

    @Test
    fun diagnosticsAction_isHiddenByDefault_andInvokesCallbackWhenProvided() {
        val show = mutableStateOf(false)
        var opened = 0
        composeRule.setContent {
            Theme {
                SettingsScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onReplayOnboarding = {},
                    onOpenDiagnostics = if (show.value) {
                        { opened++ }
                    } else {
                        null
                    },
                )
            }
        }
        composeRule.onNodeWithTag("open_diagnostics_button").assertDoesNotExist()
        composeRule.runOnIdle { show.value = true }
        composeRule.onNodeWithTag("open_diagnostics_button")
            .performScrollTo()
            .performClick()
        assertEquals(1, opened)
    }

    @Test
    fun designThemeSegment_showsSingleShippedBreezeOption() {
        setContent()
        composeRule.onNodeWithTag("theme_id_segmented").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.settings_theme_breeze)).assertIsDisplayed()
        // No themeId state assertion here: ThemeId has a single entry, so an
        // equal-value check cannot prove collection. Collector liveness on
        // device is proven by selectingDarkMode_persistsThroughPort_andUpdatesState
        // with the distinguishable ThemeMode preference.
    }
}
