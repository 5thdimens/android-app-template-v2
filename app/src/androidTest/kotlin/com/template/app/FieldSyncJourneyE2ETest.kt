package com.template.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.template.core.notifications.NotificationCenter
import com.template.domain.survey.port.SessionPort
import com.template.domain.survey.port.SurveyRepositoryPort
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/**
 * End-to-end FieldSync journey against the real app on a physical device:
 *
 *   sign in ─▶ templates empty state ─▶ download templates ─▶ list ─▶
 *   search filter ─▶ submission detail ─▶ guidelines tab ─▶
 *   new-survey validation
 *
 * Session and templates are in-memory in this slice, so every fresh
 * process starts signed-out with no templates — no device preconditions
 * beyond an awake/unlocked screen. (A Google "save password" system
 * prompt may overlay after sign-in on some devices; semantics-level
 * clicks in this test are unaffected by it.)
 */
@RunWith(AndroidJUnit4::class)
class FieldSyncJourneyE2ETest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun resetFieldSyncState() {
        runBlocking {
            val koin = GlobalContext.get()
            koin.get<SurveyRepositoryPort>().clearAllSurveys()
            koin.get<SessionPort>().signOut()
            koin.get<NotificationCenter>().clear()
        }
    }

    /**
     * Dismisses the IME the way a user reading search results would.
     * With the keyboard open, the LazyColumn viewport above it can be
     * too short to compose the first result card at all (diagnosed
     * pass-30: count text "1 submissions" but zero card nodes in the
     * semantics tree), which flakes the search waits below.
     */
    private fun dismissIme() {
        val imm = composeRule.activity
            .getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        composeRule.runOnUiThread {
            imm?.hideSoftInputFromWindow(
                composeRule.activity.window.decorView.windowToken, 0,
            )
        }
        composeRule.waitForIdle()
    }

    @Test
    fun signIn_download_openDetail_search_guidelines_andValidation_journey() {
        // 1. Sign in (local fake session; text input via semantics).
        composeRule.onNodeWithText("FieldSync Authentication").assertIsDisplayed()
        val textFields = composeRule.onAllNodes(hasSetTextAction())
        // Stitch mock prefills demo credentials; replace (not append).
        textFields[0].performTextReplacement("elena@example.com")
        textFields[1].performTextReplacement("secret1")
        // Real touch click on device (pass-30 review): a semantics
        // action would mask IME occlusion of the primary CTA, which
        // this journey exists to catch. Wait (bounded, like every
        // other step) for the button to actually be displayed first:
        // after the credential replacements the IME window is still
        // settling its insets on a loaded emulator, and a bare
        // assertIsDisplayed races that layout.
        // API 37: semantics replacements focus the fields and raise the
        // IME, which covers the lower card (the button sits below the
        // fold until the keyboard is dismissed — prod side now also
        // imePads the scroll viewport, pass 65). Dismiss it like a user
        // would before asserting the CTA is displayed.
        dismissIme()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithText("Sign in").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithText("Sign in").performClick()

        // 2. Templates empty state, then download seeds the design records
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("No Survey Templates Downloaded")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Download Templates").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Canopy Density Transect 4A")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Active Sector Submissions").assertIsDisplayed()

        // 3. Open the first survey: mock-identical attributes are shown
        composeRule.onNodeWithText("Canopy Density Transect 4A").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("45.5152 N").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("45.5152 N").assertIsDisplayed()
        composeRule.onNodeWithText("2026-12-09 14:22 UTC").assertIsDisplayed()
        composeRule.onNodeWithText("Pseudotsuga menziesii").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Back").performClick()

        // 4. Live search narrows the list, clearing restores it
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Canopy Density Transect 4A")
                .fetchSemanticsNodes().isNotEmpty()
        }
        val searchField = composeRule.onAllNodes(hasSetTextAction())[0]
        searchField.performTextInput("Soil")
        dismissIme()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Soil Moisture Core #12").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithText("Canopy Density Transect 4A")
                    .fetchSemanticsNodes().isEmpty()
        }
        searchField.performTextReplacement("")
        dismissIme()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Canopy Density Transect 4A")
                .fetchSemanticsNodes().isNotEmpty()
        }

        // 5. Guidelines tab
        composeRule.onNodeWithText("Guidelines").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Coordinate Precision Standards")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Coordinate Precision Standards").assertIsDisplayed()
        composeRule.onNodeWithText("Surveys").performClick()

        // 6. New Survey: Queue Sync on an empty form surfaces inline errors
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("New Survey").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("New Survey").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Grid Sector 4, Phase 2 Entry")
                .fetchSemanticsNodes().isNotEmpty()
        }
        // The action bar scrolls with the form (stitch layout): scroll the
        // button into view (state-based text fields are each scrollable
        // too, so a bare hasScrollAction() swipe is now ambiguous).
        composeRule.onNodeWithText("Queue Sync").performScrollTo()
        composeRule.onNodeWithText("Queue Sync").assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Survey Location Name is required")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Please enter a Survey Location Name.").assertIsDisplayed()

        // 7. Complete the form: every input kind exercised on the real app.
        fun field(tag: String) = composeRule.onNode(
            hasSetTextAction() and hasAnyAncestor(hasTestTag(tag)),
        )
        // Wait out the validation snackbar (it overlays the action bar and
        // swallows touch taps) — only the inline helper copy remains.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Survey Location Name is required")
                .fetchSemanticsNodes().size == 1
        }
        field("survey_location_input").performScrollTo().performTextReplacement("E2E Transect 9")
        field("canopy_cover_input").performScrollTo().performTextReplacement("88.5")

        // Dropdown list: open and pick Riparian.
        composeRule.onNodeWithTag("vegetation_dropdown").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Riparian Woodland")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Riparian Woodland").performClick()

        // Hide the soft keyboard raised by text entry: in the real
        // activity it covers the lower form and swallows touch taps.
        composeRule.activity.runOnUiThread {
            val imm = composeRule.activity
                .getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(composeRule.activity.window.decorView.windowToken, 0)
        }
        composeRule.waitForIdle()

        // Radio tile + checkbox tile.
        composeRule.onNodeWithText("Partial Shading").performScrollTo().performClick()
        composeRule.onNodeWithText("Erosion risk visible").performScrollTo().performClick()

        // Date + time pickers: open and confirm each.
        composeRule.onNodeWithText("2026-12-09").performScrollTo()
        composeRule.onNodeWithText("2026-12-09").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("OK").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("OK").performClick()
        // Let the date dialog fully dismiss before tapping the time field.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("OK").fetchSemanticsNodes().isEmpty()
        }
        // The time field now contains TWO click targets (the picker
        // opener showing "14:32" and the clear (×) glyph); disambiguate
        // by the opener's value text.
        composeRule.onNode(
            hasClickAction() and hasAnyAncestor(hasTestTag("survey_time_field")) and
                hasText("14:32"),
        ).performScrollTo()
        composeRule.onNode(
            hasClickAction() and hasAnyAncestor(hasTestTag("survey_time_field")) and
                hasText("14:32"),
        ).performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Select Collection Time")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("OK").performClick()

        // Notes textarea (in-field counter shows 10/280).
        field("technician_notes_input").performScrollTo().performTextInput("e2e notes")
        composeRule.waitForIdle()

        // Queue Sync via the button's OnClick semantics (snackbar-proof).
        composeRule.onNodeWithText("Queue Sync").performScrollTo()
        composeRule.onNodeWithText("Queue Sync").performSemanticsAction(SemanticsActions.OnClick)

        // 8. Saved: back on the list with the new survey on top; open it.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("E2E Transect 9")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("E2E Transect 9").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("e2e notes")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Canopy Density Transect 4A")
                .fetchSemanticsNodes().isNotEmpty()
        }
    }
}
