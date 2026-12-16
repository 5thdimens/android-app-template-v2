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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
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
