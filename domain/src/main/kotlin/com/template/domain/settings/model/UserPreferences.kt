package com.template.domain.settings.model

/**
 * Which design system (brand theme) the UI renders with. This is the
 * persisted, runtime-selectable identity; the actual tokens live in
 * `:ui-kit` (`AppThemeDefinition`) and the composition root (`:app`)
 * resolves this entry's [name] against its theme registry —
 * `:domain` stays UI-agnostic. Unknown persisted names fall back to
 * [BREEZE] at the persistence layer.
 */
enum class ThemeId {
    /** Breeze design system from Stitch project 9404398787114819956. */
    BREEZE,
}

/** How the UI chrome chooses its colour scheme. Pure domain vocabulary. */
enum class ThemeMode {
    /** Follow the system light/dark setting. */
    SYSTEM,
    /** Always light, regardless of the system setting. */
    LIGHT,
    /** Always dark, regardless of the system setting. */
    DARK,
}

/**
 * Persisted user preferences (the generic settings slice, as opposed to the
 * single-purpose camera prefs). Defaults are the first-run experience:
 * follow the system theme, onboarding not yet completed.
 */
data class UserPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val onboardingCompleted: Boolean = false,
    val themeId: ThemeId = ThemeId.BREEZE,
)
