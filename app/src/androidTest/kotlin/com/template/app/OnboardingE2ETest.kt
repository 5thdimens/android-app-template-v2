package com.template.app

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.template.domain.settings.port.UserPreferencesPort
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/**
 * First-run onboarding on the real app: pages, Get started and Skip persist
 * the completion flag, a relaunch skips straight to FieldSync sign-in, and
 * Settings replays the flow and returns to Settings when it finishes.
 *
 * Each test sets the persisted flag before launching, so the start route
 * is deterministic regardless of earlier runs.
 */
@RunWith(AndroidJUnit4::class)
class OnboardingE2ETest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val prefs: UserPreferencesPort
        get() = GlobalContext.get().get()

    private fun setOnboardingCompleted(completed: Boolean) {
        runBlocking { prefs.setOnboardingCompleted(completed) }
    }

    @After
    fun tearDown() {
        // Leave the device in the returning-user state the rest of the app
        // suites expect: a test that ends mid-flow (e.g. the paging test)
        // must not leave onboarding armed for a later default launch.
        setOnboardingCompleted(true)
    }

    private fun persistedCompleted(): Boolean = runBlocking {
        prefs.preferences.first().onboardingCompleted
    }

    private fun launch(extraTarget: String? = null): ActivityScenario<MainActivity> {
        val intent = Intent(
            ApplicationProvider.getApplicationContext(),
            MainActivity::class.java,
        )
        extraTarget?.let { intent.putExtra(MainActivity.EXTRA_START_AT, it) }
        return ActivityScenario.launch(intent)
    }

    private fun waitForText(text: String, timeoutMillis: Long = 15_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForTextGone(text: String, timeoutMillis: Long = 15_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun firstRun_walksPages_getStarted_persists_andRelaunchSkipsOnboarding() {
        setOnboardingCompleted(false)
        launch().use {
            waitForText("Step 1 of 3")
            composeRule.onNodeWithText("Next").performClick()
            waitForText("Step 2 of 3")
            composeRule.onNodeWithText("Back").performClick()
            waitForText("Step 1 of 3")
            composeRule.onNodeWithText("Next").performClick()
            composeRule.onNodeWithText("Next").performClick()
            waitForText("Step 3 of 3")
            composeRule.onNodeWithText("Get started").performClick()
            waitForText("FieldSync Authentication")
        }
        check(persistedCompleted()) { "Get started must persist the onboarding flag" }

        launch().use {
            waitForText("FieldSync Authentication")
            waitForTextGone("Step 1 of 3")
        }
    }

    @Test
    fun skip_fromFirstPage_persistsAndLandsOnSignIn() {
        setOnboardingCompleted(false)
        launch().use {
            waitForText("Step 1 of 3")
            composeRule.onNodeWithTag("onboarding_skip_button").performClick()
            waitForText("FieldSync Authentication")
        }
        check(persistedCompleted()) { "Skip must persist the onboarding flag" }
    }

    @Test
    fun firstPage_backDisabled_lastPage_showsGetStarted_andBackWalksPages() {
        setOnboardingCompleted(false)
        launch().use {
            waitForText("Step 1 of 3")
            composeRule.onNodeWithTag("onboarding_back_button").assertIsNotEnabled()
            composeRule.onNodeWithTag("onboarding_next_button").performClick()
            waitForText("Step 2 of 3")
            composeRule.onNodeWithTag("onboarding_back_button").assertIsEnabled()
            composeRule.onNodeWithTag("onboarding_next_button").performClick()
            waitForText("Step 3 of 3")
            composeRule.onNodeWithText("Get started").assertIsDisplayed()
            composeRule.onNodeWithTag("onboarding_skip_button").assertIsDisplayed()
            composeRule.onNodeWithTag("onboarding_back_button").performClick()
            waitForText("Step 2 of 3")
        }
    }

    @Test
    fun settingsReplay_showsFlow_andFinishReturnsToSettings() {
        setOnboardingCompleted(true)
        launch(MainActivity.START_AT_SETTINGS).use {
            waitForText("Settings")
            composeRule.onNodeWithTag("restart_onboarding_button")
                .performScrollTo()
                .performClick()
            waitForText("Step 1 of 3")
            composeRule.onNodeWithTag("onboarding_skip_button").performClick()
            waitForText("Settings")
            waitForTextGone("Step 1 of 3")
        }
        check(persistedCompleted()) { "Replay must leave the completed flag untouched" }
    }
}
