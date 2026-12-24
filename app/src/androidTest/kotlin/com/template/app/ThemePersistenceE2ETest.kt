package com.template.app

import android.content.Intent
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.template.domain.settings.model.ThemeMode
import com.template.domain.settings.port.UserPreferencesPort
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/**
 * E2E for the appearance edge: a selection on the real Settings screen is
 * written through the persisted preference, the shell resolves it after an
 * activity recreation, and a fresh launch (synchronous first-frame read)
 * still shows the same selection.
 */
@RunWith(AndroidJUnit4::class)
class ThemePersistenceE2ETest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val prefs: UserPreferencesPort
        get() = GlobalContext.get().get()

    private var originalThemeMode: ThemeMode? = null

    private fun persistedThemeMode(): ThemeMode = runBlocking {
        prefs.preferences.first().themeMode
    }

    @Before
    fun setUp() {
        originalThemeMode = persistedThemeMode()
        runBlocking { prefs.setThemeMode(ThemeMode.SYSTEM) }
    }

    @After
    fun tearDown() {
        originalThemeMode?.let { original -> runBlocking { prefs.setThemeMode(original) } }
    }

    private fun launchSettings(): ActivityScenario<MainActivity> = ActivityScenario.launch(
        Intent(
            ApplicationProvider.getApplicationContext(),
            MainActivity::class.java,
        ).putExtra(MainActivity.EXTRA_START_AT, MainActivity.START_AT_SETTINGS),
    )

    private fun waitForText(text: String, timeoutMillis: Long = 15_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** The segmented option inside the colour-scheme control (not a stray label). */
    private fun themeModeOption(label: String) = composeRule.onNode(
        hasText(label) and hasAnyAncestor(hasTestTag("theme_mode_segmented")),
    )

    @Test
    fun darkMode_persistsAcrossRecreateAndRelaunch() {
        launchSettings().use { scenario ->
            waitForText("Appearance")
            themeModeOption("Dark").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                persistedThemeMode() == ThemeMode.DARK
            }
            themeModeOption("Dark").assertIsSelected()

            scenario.recreate()
            waitForText("Appearance")
            themeModeOption("Dark").assertIsSelected()
        }

        launchSettings().use {
            waitForText("Appearance")
            themeModeOption("Dark").assertIsSelected()
        }
        assertEquals(ThemeMode.DARK, persistedThemeMode())
    }
}
