package com.template.app

import android.content.Intent
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Root toolbar Back on routes that can be sole start destinations (Core Lab
 * via `EXTRA_START_AT=core_lab`) must finish the activity like system Back,
 * never pop the root Nav3 entry (which crashes NavDisplay with
 * `IllegalArgumentException: NavDisplay backstack cannot be empty`).
 */
@RunWith(AndroidJUnit4::class)
class RootToolbarBackE2ETest {

    @get:Rule
    val composeRule: AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity> =
        AndroidComposeTestRule(
            ActivityScenarioRule<MainActivity>(
                Intent(
                    ApplicationProvider.getApplicationContext(),
                    MainActivity::class.java,
                ).putExtra(MainActivity.EXTRA_START_AT, MainActivity.START_AT_CORE_LAB),
            ),
        ) { rule ->
            var activity: MainActivity? = null
            rule.scenario.onActivity { activity = it }
            activity!!
        }

    @Test
    fun coreLabRootToolbarBack_finishesActivityWithoutCrash() {
        composeRule.waitUntil(timeoutMillis = 20_000) {
            composeRule.onAllNodesWithText("Core Lab").fetchSemanticsNodes().isNotEmpty()
        }
        val activity = composeRule.activity

        composeRule.onNodeWithContentDescription("Back").performClick()

        val deadline = System.currentTimeMillis() + 10_000L
        while (!activity.isFinishing && !activity.isDestroyed && System.currentTimeMillis() < deadline) {
            Thread.sleep(50L)
        }
        assertTrue(
            "root toolbar Back should finish activity, not leave it running or crash it",
            activity.isFinishing || activity.isDestroyed,
        )
    }
}
