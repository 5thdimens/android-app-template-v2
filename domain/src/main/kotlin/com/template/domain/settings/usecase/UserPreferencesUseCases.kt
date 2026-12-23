package com.template.domain.settings.usecase

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.settings.model.ThemeId
import com.template.domain.settings.model.ThemeMode
import com.template.domain.settings.model.UserPreferences
import com.template.domain.settings.port.UserPreferencesPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach

/**
 * Observes persisted user preferences. A throwing port (contract violation)
 * degrades to defaults rather than crashing collectors — preferences are
 * chrome, never worth a dead screen.
 *
 * The port contract is a hot stream that never terminates, and the real
 * persistence ports honor it: they retry read failures in place (degrading
 * to defaults after a bounded failure streak) and never complete. The
 * re-subscribe loop below is therefore defense against contract-VIOLATING
 * ports only — if a port's flow nonetheless throws or completes, a bare
 * collection would freeze every collector (settings screen, sign-in) until
 * recreation, so this use case re-subscribes with a capped exponential
 * backoff and a later emission recovers on its own. The backoff resets on
 * every successful emission. Collected inside `flow { }` with the `catch`
 * operator (not a try/catch around collect) so exceptions thrown by the
 * *downstream* collector still propagate instead of being misread as port
 * failures.
 */
class ObserveUserPreferencesUseCase(
    private val port: UserPreferencesPort,
) {
    operator fun invoke(): Flow<UserPreferences> = flow {
        var attempt = 0
        while (true) {
            emitAll(
                flow { emitAll(port.preferences) }
                    .onEach { attempt = 0 }
                    .catch { cause ->
                        if (cause is CancellationException || cause is Error) throw cause
                        emit(UserPreferences())
                    },
            )
            delay(backoffMs(attempt))
            attempt++
        }
    }

    /** Exponential backoff between re-subscriptions (500ms doubling, capped). */
    private fun backoffMs(attempt: Int): Long =
        minOf(RETRY_BASE_DELAY_MS shl attempt.coerceAtMost(4), RETRY_MAX_DELAY_MS)

    private companion object {
        const val RETRY_BASE_DELAY_MS = 500L
        const val RETRY_MAX_DELAY_MS = 5_000L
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
