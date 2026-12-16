package com.template.app.theme

import com.template.domain.settings.model.ThemeId
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every persisted design-system choice must resolve to a registered
 * definition at the composition root. Adding a domain [ThemeId]
 * without registering its token sheet in [AppThemeDefinitions] fails
 * here instead of silently falling back to Breeze at runtime.
 */
class AppThemeDefinitionsTest {
    @Test fun everyDomainThemeIdIsRegistered() {
        for (themeId in ThemeId.entries) {
            assertTrue(
                "No AppThemeDefinitions entry for ThemeId.$themeId",
                themeId.name in AppThemeDefinitions.all,
            )
        }
    }
}
