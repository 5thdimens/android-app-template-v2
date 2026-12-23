package com.template.domain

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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeUserPreferencesPort(
    private val prefs: Flow<UserPreferences> = flowOf(UserPreferences()),
    private val themeResult: AppResult<Unit> = Result.Success(Unit),
) : UserPreferencesPort {
    var recordedTheme: ThemeMode? = null
    var recordedThemeId: ThemeId? = null
    var recordedOnboarding: Boolean? = null

    override val preferences: Flow<UserPreferences> = prefs

    override suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit> {
        recordedTheme = mode
        return themeResult
    }

    override suspend fun setThemeId(themeId: ThemeId): AppResult<Unit> {
        recordedThemeId = themeId
        return themeResult
    }

    override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> {
        recordedOnboarding = completed
        return Result.Success(Unit)
    }
}

class UserPreferencesTest {

    @Test
    fun observe_passesThroughPortValue() = runTest {
        val port = FakeUserPreferencesPort(
            prefs = flowOf(UserPreferences(themeMode = ThemeMode.DARK, onboardingCompleted = true)),
        )
        val value = ObserveUserPreferencesUseCase(port)().first()
        assertEquals(ThemeMode.DARK, value.themeMode)
        assertTrue(value.onboardingCompleted)
    }

    @Test
    fun observe_throwingPort_degradesToDefaults() = runTest {
        val port = FakeUserPreferencesPort(prefs = flow { throw IllegalStateException("disk gone") })
        assertEquals(UserPreferences(), ObserveUserPreferencesUseCase(port)().first())
    }

    @Test
    fun observe_throwThenEmit_degradesToDefaultsThenRecoversOnRestart() = runTest {
        val recovered = UserPreferences(themeMode = ThemeMode.DARK, onboardingCompleted = true)
        var collections = 0
        val port = object : UserPreferencesPort {
            override val preferences: Flow<UserPreferences>
                get() {
                    collections++
                    return if (collections == 1) {
                        flow { throw IllegalStateException("disk gone") }
                    } else {
                        flow {
                            emit(recovered)
                            awaitCancellation() // hot stream stays open
                        }
                    }
                }

            override suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit> = Result.Success(Unit)
            override suspend fun setThemeId(themeId: ThemeId): AppResult<Unit> = Result.Success(Unit)
            override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> =
                Result.Success(Unit)
        }

        val seen = withTimeout(5_000) {
            ObserveUserPreferencesUseCase(port)().take(2).toList()
        }

        // First collection threw -> degraded to defaults; the restart-with-
        // backoff re-subscribed and a later emission recovered. Without the
        // restart the flow would complete after the defaults and `seen`
        // would hold only the default value.
        assertEquals(listOf(UserPreferences(), recovered), seen)
        assertTrue(collections >= 2)
    }

    @Test
    fun observe_synchronousGetterFailure_degradesThenReacquiresAndRecovers() = runTest {
        val recovered = UserPreferences(themeMode = ThemeMode.DARK, onboardingCompleted = true)
        var acquisitions = 0
        val port = object : UserPreferencesPort {
            override val preferences: Flow<UserPreferences>
                get() {
                    acquisitions++
                    if (acquisitions == 1) throw IllegalStateException("getter died")
                    return flow {
                        emit(recovered)
                        awaitCancellation()
                    }
                }

            override suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit> = Result.Success(Unit)
            override suspend fun setThemeId(themeId: ThemeId): AppResult<Unit> = Result.Success(Unit)
            override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> =
                Result.Success(Unit)
        }

        val seen = withTimeout(5_000) {
            ObserveUserPreferencesUseCase(port)().take(2).toList()
        }

        assertEquals(listOf(UserPreferences(), recovered), seen)
        assertTrue(acquisitions >= 2)
    }

    @Test
    fun observe_completingPort_resubscribesAndRecovers() = runTest {
        // Defense coverage for a contract-VIOLATING port: the real
        // persistence ports retry in place and never complete, but if a
        // port's flow nonetheless completes (e.g. after degrading to
        // defaults), a later re-subscription must recover.
        val recovered = UserPreferences(themeMode = ThemeMode.LIGHT)
        var collections = 0
        val port = object : UserPreferencesPort {
            override val preferences: Flow<UserPreferences>
                get() {
                    collections++
                    return if (collections == 1) {
                        flow { emit(UserPreferences()) } // degrades, then completes
                    } else {
                        flow {
                            emit(recovered)
                            awaitCancellation()
                        }
                    }
                }

            override suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit> = Result.Success(Unit)
            override suspend fun setThemeId(themeId: ThemeId): AppResult<Unit> = Result.Success(Unit)
            override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> =
                Result.Success(Unit)
        }

        val seen = withTimeout(5_000) {
            ObserveUserPreferencesUseCase(port)().take(2).toList()
        }

        assertEquals(listOf(UserPreferences(), recovered), seen)
        assertTrue(collections >= 2)
    }

    @Test
    fun observe_healthyPort_singleSubscription_noResubscribeChurn() = runTest {
        // The re-subscribe loop is defense against contract-violating ports
        // only: a healthy hot port must be collected exactly once — no
        // re-subscription churn and no spurious defaults between real
        // emissions.
        var collections = 0
        val port = object : UserPreferencesPort {
            override val preferences: Flow<UserPreferences>
                get() {
                    collections++
                    return flow {
                        emit(UserPreferences())
                        emit(UserPreferences(themeMode = ThemeMode.DARK))
                        awaitCancellation() // hot stream stays open
                    }
                }

            override suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit> = Result.Success(Unit)
            override suspend fun setThemeId(themeId: ThemeId): AppResult<Unit> = Result.Success(Unit)
            override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> =
                Result.Success(Unit)
        }

        val seen = withTimeout(5_000) {
            ObserveUserPreferencesUseCase(port)().take(2).toList()
        }

        assertEquals(
            listOf(UserPreferences(), UserPreferences(themeMode = ThemeMode.DARK)),
            seen,
        )
        assertEquals(1, collections)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun observe_persistentFailure_backsOffBetweenResubscribes() = runTest {
        // A persistently failing (contract-violating) port must not
        // busy-spin: consecutive default emissions are separated by the
        // loop's base backoff (500ms), not emitted in the same instant.
        val port = object : UserPreferencesPort {
            override val preferences: Flow<UserPreferences>
                get() = flow { throw IllegalStateException("disk gone") }

            override suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit> = Result.Success(Unit)
            override suspend fun setThemeId(themeId: ThemeId): AppResult<Unit> = Result.Success(Unit)
            override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> =
                Result.Success(Unit)
        }

        val startTime = testScheduler.currentTime
        val seen = withTimeout(60_000) {
            ObserveUserPreferencesUseCase(port)().take(2).toList()
        }

        assertEquals(listOf(UserPreferences(), UserPreferences()), seen)
        assertTrue(
            "expected the base backoff between re-subscriptions",
            testScheduler.currentTime - startTime >= 500L,
        )
    }

    @Test
    fun setThemeMode_recordsAndReturnsPortResult() = runTest {
        val port = FakeUserPreferencesPort()
        val result = SetThemeModeUseCase(port)(ThemeMode.LIGHT)
        assertTrue(result is Result.Success)
        assertEquals(ThemeMode.LIGHT, port.recordedTheme)
    }

    @Test
    fun setThemeMode_throwingPort_becomesTypedFailure() = runTest {
        val port = object : UserPreferencesPort {
            override val preferences: Flow<UserPreferences> = flowOf(UserPreferences())
            override suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit> =
                throw IllegalStateException("locked")
            override suspend fun setThemeId(themeId: ThemeId): AppResult<Unit> =
                Result.Success(Unit)
            override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> =
                Result.Success(Unit)
        }
        val result = SetThemeModeUseCase(port)(ThemeMode.DARK)
        assertTrue(result is Result.Failure)
        assertEquals(
            "ERR_PREFS_THEME_UPDATE_FAILED",
            (result as Result.Failure).error.code,
        )
    }

    @Test
    fun setThemeId_recordsAndReturnsPortResult() = runTest {
        val port = FakeUserPreferencesPort()
        val result = SetThemeIdUseCase(port)(ThemeId.BREEZE)
        assertTrue(result is Result.Success)
        assertEquals(ThemeId.BREEZE, port.recordedThemeId)
    }

    @Test
    fun setThemeId_throwingPort_becomesTypedFailure() = runTest {
        val port = object : UserPreferencesPort {
            override val preferences: Flow<UserPreferences> = flowOf(UserPreferences())
            override suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit> =
                Result.Success(Unit)
            override suspend fun setThemeId(themeId: ThemeId): AppResult<Unit> =
                throw IllegalStateException("locked")
            override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> =
                Result.Success(Unit)
        }
        val result = SetThemeIdUseCase(port)(ThemeId.BREEZE)
        assertTrue(result is Result.Failure)
        assertEquals(
            "ERR_PREFS_THEME_ID_UPDATE_FAILED",
            (result as Result.Failure).error.code,
        )
    }

    @Test
    fun setOnboarding_recordsValue() = runTest {
        val port = FakeUserPreferencesPort()
        SetOnboardingCompletedUseCase(port)(completed = true)
        assertEquals(true, port.recordedOnboarding)
        SetOnboardingCompletedUseCase(port)(completed = false)
        assertEquals(false, port.recordedOnboarding)
    }
}
