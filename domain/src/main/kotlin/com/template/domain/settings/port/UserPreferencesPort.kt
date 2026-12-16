package com.template.domain.settings.port

import com.template.core.foundation.result.AppResult
import com.template.domain.settings.model.ThemeId
import com.template.domain.settings.model.ThemeMode
import com.template.domain.settings.model.UserPreferences
import kotlinx.coroutines.flow.Flow

/**
 * Generic user-preferences store. Implementations (`:core:persistence`)
 * degrade read failures to [UserPreferences] defaults instead of throwing
 * into collectors, and report write failures as typed [AppResult]s.
 */
interface UserPreferencesPort {

    /** Hot stream of the current preferences; first emission is the stored (or default) value. */
    val preferences: Flow<UserPreferences>

    suspend fun setThemeMode(mode: ThemeMode): AppResult<Unit>

    suspend fun setThemeId(themeId: ThemeId): AppResult<Unit>

    suspend fun setOnboardingCompleted(completed: Boolean): AppResult<Unit>
}
