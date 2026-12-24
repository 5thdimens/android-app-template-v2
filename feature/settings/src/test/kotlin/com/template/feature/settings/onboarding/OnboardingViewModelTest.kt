package com.template.feature.settings.onboarding

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.notifications.DefaultNotificationCenter
import com.template.core.notifications.UiText
import com.template.domain.settings.model.ThemeId
import com.template.domain.settings.model.ThemeMode
import com.template.domain.settings.model.UserPreferences
import com.template.domain.settings.port.UserPreferencesPort
import com.template.domain.settings.usecase.SetOnboardingCompletedUseCase
import com.template.feature.settings.R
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
class OnboardingViewModelTest {

    private class FakePort(
        var result: AppResult<Unit> = Result.Success(Unit),
    ) : UserPreferencesPort {
        val writes = mutableListOf<Boolean>()
        private val flow = MutableStateFlow(UserPreferences())

        override val preferences: Flow<UserPreferences> get() = flow

        override suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit> = Result.Success(Unit)

        override suspend fun setThemeId(themeId: ThemeId): AppResult<Unit> = Result.Success(Unit)

        override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> {
            writes += completed
            return result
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

    private fun viewModel(
        port: FakePort,
        center: DefaultNotificationCenter = DefaultNotificationCenter(),
    ) = OnboardingViewModel(
        setOnboardingCompleted = SetOnboardingCompletedUseCase(port),
        notifier = center,
    )

    @Test
    fun next_walksPages_andOnlyLastPagePersists() = runTest {
        val port = FakePort()
        val vm = viewModel(port)

        vm.onNext()
        vm.onNext()
        advanceUntilIdle()
        assertEquals(2, vm.state.value.page)
        assertTrue(vm.state.value.isLastPage)
        assertTrue("nothing is persisted before completion", port.writes.isEmpty())

        vm.onNext()
        advanceUntilIdle()
        assertEquals(listOf(true), port.writes)
        assertTrue(vm.state.value.finished)
        assertFalse(vm.state.value.saving)
    }

    @Test
    fun back_isNoOpOnFirstPage_andStepsBackElsewhere() = runTest {
        val vm = viewModel(FakePort())

        vm.onBack()
        assertEquals(0, vm.state.value.page)

        vm.onNext()
        vm.onBack()
        assertEquals(0, vm.state.value.page)
    }

    @Test
    fun skip_persistsAndFinishes_fromFirstPage() = runTest {
        val port = FakePort()
        val vm = viewModel(port)

        vm.onSkip()
        advanceUntilIdle()

        assertEquals(listOf(true), port.writes)
        assertTrue(vm.state.value.finished)
        assertEquals(0, vm.state.value.page)
    }

    @Test
    fun failedWrite_keepsUserOnFlow_andReportsError() = runTest {
        val center = DefaultNotificationCenter()
        val port = FakePort(
            result = Result.Failure(
                AppError.System(
                    code = "ERR_X",
                    message = "x",
                    subsystem = AppError.Subsystem.PERSISTENCE,
                ),
            ),
        )
        val vm = viewModel(port, center)

        vm.onSkip()
        advanceUntilIdle()

        assertFalse("a failed write must not navigate away", vm.state.value.finished)
        assertFalse(vm.state.value.saving)
        assertEquals(
            UiText.Res(R.string.onboarding_save_error),
            center.snackbars.value.single().message,
        )
    }

    @Test
    fun doubleTapOnComplete_persistsOnce() = runTest {
        val port = FakePort()
        val vm = viewModel(port)

        vm.onSkip()
        vm.onSkip()
        advanceUntilIdle()

        assertEquals(listOf(true), port.writes)
    }

    @Test
    fun onFinishedNavigated_clearsOneShotSignal() = runTest {
        val vm = viewModel(FakePort())

        vm.onSkip()
        advanceUntilIdle()
        assertTrue(vm.state.value.finished)

        vm.onFinishedNavigated()
        assertFalse(vm.state.value.finished)
    }
}
