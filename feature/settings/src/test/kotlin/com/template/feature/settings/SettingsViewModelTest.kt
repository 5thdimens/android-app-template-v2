package com.template.feature.settings

import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.settings.model.ThemeId
import com.template.domain.settings.model.ThemeMode
import com.template.domain.settings.model.UserPreferences
import com.template.domain.settings.port.UserPreferencesPort
import com.template.domain.settings.usecase.ObserveUserPreferencesUseCase
import com.template.domain.settings.usecase.SetOnboardingCompletedUseCase
import com.template.domain.settings.usecase.SetThemeIdUseCase
import com.template.domain.settings.usecase.SetThemeModeUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private class FakePort(
        initial: UserPreferences = UserPreferences(),
        var themeResult: AppResult<Unit> = Result.Success(Unit),
        var themeIdResult: AppResult<Unit> = Result.Success(Unit),
    ) : UserPreferencesPort {
        val flow = MutableStateFlow(initial)
        var recordedTheme: ThemeMode? = null
        var recordedThemeId: ThemeId? = null
        var recordedOnboarding: Boolean? = null

        override val preferences: Flow<UserPreferences> = flow

        override suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit> {
            recordedTheme = mode
            if (themeResult is Result.Success) flow.value = flow.value.copy(themeMode = mode)
            return themeResult
        }

        override suspend fun setThemeId(themeId: ThemeId): AppResult<Unit> {
            recordedThemeId = themeId
            if (themeIdResult is Result.Success) flow.value = flow.value.copy(themeId = themeId)
            return themeIdResult
        }

        override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> {
            recordedOnboarding = completed
            flow.value = flow.value.copy(onboardingCompleted = completed)
            return Result.Success(Unit)
        }
    }

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(port: FakePort) = SettingsViewModel(
        observeUserPreferences = ObserveUserPreferencesUseCase(port),
        setThemeMode = SetThemeModeUseCase(port),
        setOnboardingCompleted = SetOnboardingCompletedUseCase(port),
        setThemeId = SetThemeIdUseCase(port),
    )

    @Test
    fun collectsPersistedPreferencesIntoState() = runTest(dispatcher) {
        val port = FakePort(UserPreferences(ThemeMode.DARK, onboardingCompleted = true))
        val vm = viewModel(port)
        advanceUntilIdle()
        assertEquals(ThemeMode.DARK, vm.state.value.themeMode)
        assertTrue(vm.state.value.onboardingCompleted)
    }

    @Test
    fun themeChange_writesThroughUseCase() = runTest(dispatcher) {
        val port = FakePort()
        val vm = viewModel(port)
        advanceUntilIdle()
        vm.onThemeModeChange(ThemeMode.LIGHT)
        advanceUntilIdle()
        assertEquals(ThemeMode.LIGHT, port.recordedTheme)
        assertEquals(ThemeMode.LIGHT, vm.state.value.themeMode)
        assertEquals(0, vm.state.value.saveErrorSeq)
    }

    @Test
    fun themeSaveFailure_bumpsOneShotErrorSeq_andKeepsPersistedMode() = runTest(dispatcher) {
        val port = FakePort(themeResult = Result.Failure(
            com.template.core.foundation.error.AppError.System(
                code = "ERR_X",
                message = "x",
                subsystem = com.template.core.foundation.error.AppError.Subsystem.PERSISTENCE,
            ),
        ))
        val vm = viewModel(port)
        advanceUntilIdle()
        vm.onThemeModeChange(ThemeMode.DARK)
        advanceUntilIdle()
        assertEquals(1, vm.state.value.saveErrorSeq)
        assertEquals(ThemeMode.SYSTEM, vm.state.value.themeMode)
    }

    @Test
    fun themeIdChange_writesThroughUseCase() = runTest(dispatcher) {
        val port = FakePort()
        val vm = viewModel(port)
        advanceUntilIdle()
        vm.onThemeIdChange(ThemeId.BREEZE)
        advanceUntilIdle()
        assertEquals(ThemeId.BREEZE, port.recordedThemeId)
        assertEquals(ThemeId.BREEZE, vm.state.value.themeId)
        assertEquals(0, vm.state.value.saveErrorSeq)
    }

    @Test
    fun themeIdSaveFailure_bumpsOneShotErrorSeq_andKeepsPersistedId() = runTest(dispatcher) {
        val port = FakePort(themeIdResult = Result.Failure(
            com.template.core.foundation.error.AppError.System(
                code = "ERR_X",
                message = "x",
                subsystem = com.template.core.foundation.error.AppError.Subsystem.PERSISTENCE,
            ),
        ))
        val vm = viewModel(port)
        advanceUntilIdle()
        vm.onThemeIdChange(ThemeId.BREEZE)
        advanceUntilIdle()
        assertEquals(1, vm.state.value.saveErrorSeq)
        assertEquals(ThemeId.BREEZE, vm.state.value.themeId)
    }

    @Test
    fun restartOnboarding_clearsFlag() = runTest(dispatcher) {
        val port = FakePort(UserPreferences(onboardingCompleted = true))
        val vm = viewModel(port)
        advanceUntilIdle()
        vm.onRestartOnboarding()
        advanceUntilIdle()
        assertEquals(false, port.recordedOnboarding)
        assertFalse(vm.state.value.onboardingCompleted)
    }
}
