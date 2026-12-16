package com.template.core.persistence.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.template.core.foundation.error.AppError
import com.template.core.foundation.log.Logger
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.runCatchingAppErrorAsync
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import java.util.concurrent.atomic.AtomicLong

// Self-healing like the camera prefs store: a corrupted file is replaced
// with empty preferences and the store keeps emitting/accepting writes.
private val Context.userPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "user_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * [UserPreferencesPort] backed by Preferences DataStore (private internal
 * storage). Read failures degrade to [UserPreferences] defaults instead of
 * throwing into collectors; unknown persisted enum names fall back to
 * [ThemeMode.SYSTEM].
 */
class UserPreferencesDataSource(
    context: Context,
    private val logger: Logger? = null,
) : UserPreferencesPort {

    private val dataStore: DataStore<Preferences> =
        context.applicationContext.userPreferencesDataStore

    // Same resilience shape as CameraPreferencesDataSource: transient read
    // failures retry with backoff (budget per collection, reset on each
    // successful emission) before degrading to defaults. A bare catch would
    // emit defaults once and COMPLETE, freezing collectors (the settings
    // screen, the shell theme) until recreated. Corruption itself is
    // handled upstream by ReplaceFileCorruptionHandler.
    override val preferences: Flow<UserPreferences> = flow {
        val retryAttempts = AtomicLong(0)
        emitAll(
            dataStore.data
                .onEach { retryAttempts.set(0) }
                .retryWhen { cause, _ ->
                    if (cause is CancellationException || cause is Error) throw cause
                    val attempt = retryAttempts.get()
                    if (attempt >= MAX_READ_RETRIES) {
                        false
                    } else {
                        retryAttempts.incrementAndGet()
                        logger?.warn(
                            "UserPreferences",
                            "Retrying user prefs read (attempt ${attempt + 1}) " +
                                "after ${cause.javaClass.simpleName}",
                        )
                        delay(READ_RETRY_BASE_DELAY_MS * (1L shl attempt.toInt()) + attempt * 13)
                        true
                    }
                }
                .catch { cause ->
                    if (cause is CancellationException || cause is Error) throw cause
                    logger?.error(
                        "UserPreferences",
                        "Reading user prefs failed; degrading to defaults",
                        cause,
                    )
                    emit(emptyPreferences())
                },
        )
    }.map { prefs ->
        UserPreferences(
            themeMode = prefs[THEME_MODE_KEY].toThemeMode(),
            onboardingCompleted = prefs[ONBOARDING_KEY] ?: false,
            themeId = prefs[THEME_ID_KEY].toThemeId(),
        )
    }

    override suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit> =
        runCatchingAppErrorAsync(
            errorFactory = { t ->
                AppError.System(
                    code = "ERR_PREFS_THEME_UPDATE_FAILED",
                    message = "Saving theme preference failed",
                    subsystem = AppError.Subsystem.PERSISTENCE,
                    cause = t,
                )
            },
        ) {
            dataStore.edit { prefs -> prefs[THEME_MODE_KEY] = mode.name }
        }

    override suspend fun setThemeId(themeId: ThemeId): AppResult<Unit> =
        runCatchingAppErrorAsync(
            errorFactory = { t ->
                AppError.System(
                    code = "ERR_PREFS_THEME_ID_UPDATE_FAILED",
                    message = "Saving design theme preference failed",
                    subsystem = AppError.Subsystem.PERSISTENCE,
                    cause = t,
                )
            },
        ) {
            dataStore.edit { prefs -> prefs[THEME_ID_KEY] = themeId.name }
        }

    override suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit> =
        runCatchingAppErrorAsync(
            errorFactory = { t ->
                AppError.System(
                    code = "ERR_PREFS_ONBOARDING_UPDATE_FAILED",
                    message = "Saving onboarding preference failed",
                    subsystem = AppError.Subsystem.PERSISTENCE,
                    cause = t,
                )
            },
        ) {
            dataStore.edit { prefs -> prefs[ONBOARDING_KEY] = completed }
        }

    private fun String?.toThemeMode(): ThemeMode =
        ThemeMode.entries.firstOrNull { it.name == this } ?: ThemeMode.SYSTEM

    private fun String?.toThemeId(): ThemeId =
        ThemeId.entries.firstOrNull { it.name == this } ?: ThemeId.BREEZE

    private companion object {
        val THEME_MODE_KEY = stringPreferencesKey("theme_mode")
        val THEME_ID_KEY = stringPreferencesKey("theme_id")
        val ONBOARDING_KEY = booleanPreferencesKey("onboarding_completed")
        const val MAX_READ_RETRIES = 3L
        const val READ_RETRY_BASE_DELAY_MS = 100L
    }
}
