package com.template.app.theme

import com.template.uikit.theme.AppThemeDefinition
import com.template.uikit.theme.AppThemes

/**
 * Composition-root registry of design systems the shell can render.
 *
 * Bundled systems (currently Breeze) come from `:ui-kit`'s [AppThemes].
 * A future brand is registered here — one `appThemeDefinition(...)`
 * token sheet in this map plus a domain `ThemeId` entry whose name is
 * the registry key — with zero changes to `:ui-kit` components or
 * feature code. [resolve] falls back to the bundled Breeze definition
 * for an unregistered id so a stale persisted choice never crashes
 * the shell; `AppThemeDefinitionsTest` fails if a domain `ThemeId`
 * has no registered definition here.
 */
object AppThemeDefinitions {
    val all: Map<String, AppThemeDefinition> = AppThemes.definitions

    fun resolve(id: String): AppThemeDefinition =
        all[id] ?: AppThemes.resolve(id)
}
