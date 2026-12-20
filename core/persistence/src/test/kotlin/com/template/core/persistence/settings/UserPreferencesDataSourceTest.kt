package com.template.core.persistence.settings

import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.template.domain.settings.model.ThemeId
import com.template.domain.settings.model.ThemeMode
import com.template.domain.settings.model.UserPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class UserPreferencesDataSourceTest {

    private lateinit var dataSource: UserPreferencesDataSource

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        // Start from a known state for this process-wide DataStore singleton.
        dataSource = UserPreferencesDataSource(context)
        runBlocking {
            dataSource.setThemeMode(ThemeMode.SYSTEM)
            dataSource.setThemeId(ThemeId.BREEZE)
            dataSource.setOnboardingCompleted(false)
        }
    }

    @Test
    fun defaults_areSystemThemeAndOnboardingIncomplete() = runBlocking {
        val prefs = withTimeout(5_000) { dataSource.preferences.first() }
        assertEquals(UserPreferences(), prefs)
    }

    @Test
    fun themeMode_roundTrips() = runBlocking {
        assertTrue(dataSource.setThemeMode(ThemeMode.DARK) is com.template.core.foundation.result.Result.Success)
        val prefs = withTimeout(5_000) { dataSource.preferences.first { it.themeMode == ThemeMode.DARK } }
        assertEquals(ThemeMode.DARK, prefs.themeMode)
    }

    @Test
    fun themeId_roundTrips() = runBlocking {
        assertTrue(dataSource.setThemeId(ThemeId.BREEZE) is com.template.core.foundation.result.Result.Success)
        val prefs = withTimeout(5_000) { dataSource.preferences.first { it.themeId == ThemeId.BREEZE } }
        assertEquals(ThemeId.BREEZE, prefs.themeId)
    }

    @Test
    fun onboardingFlag_roundTrips() = runBlocking {
        assertTrue(
            dataSource.setOnboardingCompleted(true) is
                com.template.core.foundation.result.Result.Success,
        )
        val prefs = withTimeout(5_000) { dataSource.preferences.first { it.onboardingCompleted } }
        assertTrue(prefs.onboardingCompleted)
    }
}
