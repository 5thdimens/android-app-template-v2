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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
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
        var onboardingResult: AppResult<Unit> = Result.Success(Unit),
    ) : UserPreferencesPort {
        val flow = MutableStateFlow(initial)
        var recordedTheme: ThemeMode? = null
        var recordedThemeId: ThemeId? = null
        var recordedOnboarding: Boolean? = null

        /** When set, the NEXT [preferences] access returns a flow that throws it (once). */
        var preferencesThrowable: Throwable? = null

        override val preferences: Flow<UserPreferences>
            get() {
                preferencesThrowable?.let { t ->
                    preferencesThrowable = null
                    // Fully qualified: the `flow` property shadows the builder import.
                    return kotlinx.coroutines.flow.flow { throw t }
                }
                return flow
            }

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
            if (onboardingResult is Result.Success) flow.value = flow.value.copy(onboardingCompleted = completed)
            return onboardingResult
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
    fun portGetterThrowsSynchronously_vmRestartLoopRecovers() = runTest(dispatcher) {
        // A contract-violating port whose `preferences` GETTER throws
        // synchronously (escaping the use case's flow catch entirely)
        // must not freeze the VM collector forever: the restart loop
        // re-subscribes with backoff and the recovered flow lands.
        var getterCalls = 0
        val backing = MutableStateFlow(UserPreferences(ThemeMode.DARK))
        val port = object : UserPreferencesPort {
            override val preferences: Flow<UserPreferences>
                get() {
                    getterCalls++
                    if (getterCalls <= 2) throw IllegalStateException("getter died")
                    return backing
                }

            override suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit> =
                Result.Success(Unit)

            override suspend fun setThemeId(themeId: ThemeId): AppResult<Unit> =
                Result.Success(Unit)

            override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> =
                Result.Success(Unit)
        }
        val vm = SettingsViewModel(
            observeUserPreferences = ObserveUserPreferencesUseCase(port),
            setThemeMode = SetThemeModeUseCase(port),
            setOnboardingCompleted = SetOnboardingCompletedUseCase(port),
            setThemeId = SetThemeIdUseCase(port),
        )
        advanceUntilIdle()
        assertEquals(ThemeMode.DARK, vm.state.value.themeMode)
        assertTrue("getter must have been retried, calls=$getterCalls", getterCalls >= 3)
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
        assertFalse(vm.state.value.saveErrorPending)
    }

    @Test
    fun rapidThemeChanges_areSerializedSoLatestTapWins() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val order = mutableListOf<ThemeMode>()
        val prefsFlow = MutableStateFlow(UserPreferences())
        val port = object : UserPreferencesPort {
            override val preferences: Flow<UserPreferences> = prefsFlow

            override suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit> {
                if (mode == ThemeMode.DARK) gate.await()
                order += mode
                prefsFlow.value = prefsFlow.value.copy(themeMode = mode)
                return Result.Success(Unit)
            }

            override suspend fun setThemeId(themeId: ThemeId): AppResult<Unit> = Result.Success(Unit)

            override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> =
                Result.Success(Unit)
        }
        val vm = SettingsViewModel(
            observeUserPreferences = ObserveUserPreferencesUseCase(port),
            setThemeMode = SetThemeModeUseCase(port),
            setOnboardingCompleted = SetOnboardingCompletedUseCase(port),
            setThemeId = SetThemeIdUseCase(port),
        )
        advanceUntilIdle()

        vm.onThemeModeChange(ThemeMode.DARK)
        vm.onThemeModeChange(ThemeMode.LIGHT)
        runCurrent()
        // The first write is still suspended; the second must wait behind it.
        assertEquals(emptyList<ThemeMode>(), order)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(ThemeMode.DARK, ThemeMode.LIGHT), order)
        assertEquals(ThemeMode.LIGHT, prefsFlow.value.themeMode)
        assertEquals(ThemeMode.LIGHT, vm.state.value.themeMode)
    }

    @Test
    fun rapidThemeChanges_newerSuccessClearsOlderUnconsumedFailure() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val prefsFlow = MutableStateFlow(UserPreferences())
        val port = object : UserPreferencesPort {
            override val preferences: Flow<UserPreferences> = prefsFlow

            override suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit> {
                if (mode == ThemeMode.DARK) {
                    gate.await()
                    return Result.Failure(
                        com.template.core.foundation.error.AppError.System(
                            code = "ERR_X",
                            message = "x",
                            subsystem = com.template.core.foundation.error.AppError.Subsystem.PERSISTENCE,
                        ),
                    )
                }
                prefsFlow.value = prefsFlow.value.copy(themeMode = mode)
                return Result.Success(Unit)
            }

            override suspend fun setThemeId(themeId: ThemeId): AppResult<Unit> = Result.Success(Unit)

            override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> =
                Result.Success(Unit)
        }
        val vm = SettingsViewModel(
            observeUserPreferences = ObserveUserPreferencesUseCase(port),
            setThemeMode = SetThemeModeUseCase(port),
            setOnboardingCompleted = SetOnboardingCompletedUseCase(port),
            setThemeId = SetThemeIdUseCase(port),
        )
        advanceUntilIdle()

        vm.onThemeModeChange(ThemeMode.DARK)
        vm.onThemeModeChange(ThemeMode.LIGHT)
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(ThemeMode.LIGHT, prefsFlow.value.themeMode)
        assertEquals(ThemeMode.LIGHT, vm.state.value.themeMode)
        assertFalse(vm.state.value.saveErrorPending)
    }

    @Test
    fun themeSaveFailure_setsOneShotError_andKeepsPersistedMode() = runTest(dispatcher) {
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
        assertTrue(vm.state.value.saveErrorPending)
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
        assertFalse(vm.state.value.saveErrorPending)

        // ThemeId has a single entry, so the BREEZE write round-trips as an
        // equal-value (conflated) StateFlow emission that proves nothing
        // about collection. Collector liveness is proven with a
        // distinguishable preference pushed through the same port flow.
        port.flow.value = port.flow.value.copy(themeMode = ThemeMode.DARK)
        advanceUntilIdle()
        assertEquals(ThemeMode.DARK, vm.state.value.themeMode)
    }

    @Test
    fun themeIdSaveFailure_setsOneShotError() = runTest(dispatcher) {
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
        assertEquals(ThemeId.BREEZE, port.recordedThemeId)
        assertTrue(vm.state.value.saveErrorPending)
        // "The persisted themeId is unchanged in state" is intentionally not
        // asserted: with a single ThemeId entry the failed write is
        // indistinguishable from the default. Failed-write non-application
        // is proven with a distinguishable preference in
        // onboardingSaveFailure_failedWriteIsNotApplied.
    }

    @Test
    fun onboardingSaveFailure_failedWriteIsNotApplied() = runTest(dispatcher) {
        val port = FakePort(
            initial = UserPreferences(onboardingCompleted = true),
            onboardingResult = Result.Failure(
                com.template.core.foundation.error.AppError.System(
                    code = "ERR_X",
                    message = "x",
                    subsystem = com.template.core.foundation.error.AppError.Subsystem.PERSISTENCE,
                ),
            ),
        )
        val vm = viewModel(port)
        advanceUntilIdle()
        assertTrue(vm.state.value.onboardingCompleted)

        vm.onRestartOnboarding() // requests false; the write fails
        advanceUntilIdle()

        assertEquals(false, port.recordedOnboarding) // write attempted
        assertTrue(port.flow.value.onboardingCompleted) // port did not apply it
        // VM state keeps the persisted value — no optimistic application.
        assertTrue(vm.state.value.onboardingCompleted)
        assertTrue(vm.state.value.saveErrorPending)
    }

    @Test
    fun saveErrorPending_consumeAllowsLaterErrors() = runTest(dispatcher) {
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
        assertTrue(vm.state.value.saveErrorPending)

        // The screen consumes the one-shot signal after showing it...
        vm.onSaveErrorShown()
        assertFalse(vm.state.value.saveErrorPending)

        // ...and a later failure raises it again. Consumption lives in the
        // VM, so no restored high-water mark (the old rememberSaveable
        // shownSeq) can suppress errors after a process death.
        vm.onThemeModeChange(ThemeMode.LIGHT)
        advanceUntilIdle()
        assertTrue(vm.state.value.saveErrorPending)
    }

    @Test
    fun prefsObservation_throwThenEmit_degradesToDefaultsThenRecovers() = runTest(dispatcher) {
        val port = FakePort(UserPreferences(ThemeMode.DARK, onboardingCompleted = true)).apply {
            preferencesThrowable = java.io.IOException("disk gone")
        }
        val vm = viewModel(port)

        // First collection throws: the use case degrades to defaults...
        dispatcher.scheduler.runCurrent()
        assertEquals(ThemeMode.SYSTEM, vm.state.value.themeMode)
        assertFalse(vm.state.value.onboardingCompleted)

        // ...then restarts with backoff and the later emission recovers
        // state without recreating the ViewModel.
        advanceUntilIdle()
        assertEquals(ThemeMode.DARK, vm.state.value.themeMode)
        assertTrue(vm.state.value.onboardingCompleted)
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
