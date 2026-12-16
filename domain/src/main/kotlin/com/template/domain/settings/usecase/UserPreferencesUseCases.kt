package com.template.domain.settings.usecase

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.settings.model.ThemeId
import com.template.domain.settings.model.ThemeMode
import com.template.domain.settings.model.UserPreferences
import com.template.domain.settings.port.UserPreferencesPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * Observes persisted user preferences. A throwing port (contract violation)
 * degrades to defaults rather than crashing collectors — preferences are
 * chrome, never worth a dead screen.
 */
class ObserveUserPreferencesUseCase(
    private val port: UserPreferencesPort,
) {
    operator fun invoke(): Flow<UserPreferences> = flow {
        emitAll(
            port.preferences.catch { cause ->
                if (cause is CancellationException || cause is Error) throw cause
                emit(UserPreferences())
            },
        )
    }
}

/** Persists the theme choice; port failures pass through typed. */
class SetThemeModeUseCase(
    private val port: UserPreferencesPort,
) {
    suspend operator fun invoke(mode: ThemeMode): AppResult<Unit> = try {
        port.setThemeMode(mode)
    } catch (t: CancellationException) {
        throw t
    } catch (t: Exception) {
        Result.Failure(
            AppError.System(
                code = "ERR_PREFS_THEME_UPDATE_FAILED",
                message = "Saving theme preference failed",
                subsystem = AppError.Subsystem.PERSISTENCE,
                cause = t,
            ),
        )
    }
}

/** Persists the design-theme (brand) choice; port failures pass through typed. */
class SetThemeIdUseCase(
    private val port: UserPreferencesPort,
) {
    suspend operator fun invoke(themeId: ThemeId): AppResult<Unit> = try {
        port.setThemeId(themeId)
    } catch (t: CancellationException) {
        throw t
    } catch (t: Exception) {
        Result.Failure(
            AppError.System(
                code = "ERR_PREFS_THEME_ID_UPDATE_FAILED",
                message = "Saving design theme preference failed",
                subsystem = AppError.Subsystem.PERSISTENCE,
                cause = t,
            ),
        )
    }
}

/** Records whether onboarding has been completed (or resets it for replay). */
class SetOnboardingCompletedUseCase(
    private val port: UserPreferencesPort,
) {
    suspend operator fun invoke(completed: Boolean): AppResult<Unit> = try {
        port.setOnboardingCompleted(completed)
    } catch (t: CancellationException) {
        throw t
    } catch (t: Exception) {
        Result.Failure(
            AppError.System(
                code = "ERR_PREFS_ONBOARDING_UPDATE_FAILED",
                message = "Saving onboarding preference failed",
                subsystem = AppError.Subsystem.PERSISTENCE,
                cause = t,
            ),
        )
    }
}
