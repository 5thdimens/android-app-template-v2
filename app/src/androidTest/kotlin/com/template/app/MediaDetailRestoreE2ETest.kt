package com.template.app

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.template.core.foundation.result.Result
import com.template.core.notifications.NotificationCenter
import com.template.domain.media.port.MediaRepositoryPort
import com.template.domain.media.usecase.ImportPickedImageUseCase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * E2E for the navigation edge: a pushed media-detail entry survives activity
 * recreation (Navigation3 back-stack serialization + entry-scoped ViewModel
 * store) instead of collapsing home, then Back returns to the grid and the
 * confirmed delete empties the library again.
 */
@RunWith(AndroidJUnit4::class)
class MediaDetailRestoreE2ETest {

    @get:Rule
    val composeRule: AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity> =
        AndroidComposeTestRule(
            ActivityScenarioRule<MainActivity>(
                Intent(
                    ApplicationProvider.getApplicationContext(),
                    MainActivity::class.java,
                ).putExtra(MainActivity.EXTRA_START_AT, MainActivity.START_AT_MEDIA),
            ),
        ) { rule ->
            var activity: MainActivity? = null
            rule.scenario.onActivity { activity = it }
            activity!!
        }

    @Before
    fun setUp() {
        runBlocking {
            clearMedia()
            GlobalContext.get().get<NotificationCenter>().clear()
            val imported = GlobalContext.get().get<ImportPickedImageUseCase>()(
                openStream = { ByteArrayInputStream(pngBytes()) },
                mimeType = "image/png",
            )
            check(imported is Result.Success) { "seed import failed: $imported" }
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            clearMedia()
            GlobalContext.get().get<NotificationCenter>().clear()
        }
    }

    private suspend fun clearMedia() {
        val repository = GlobalContext.get().get<MediaRepositoryPort>()
        val items = (repository.observeLibrary().first() as? Result.Success)?.value.orEmpty()
        items.forEach { repository.delete(it.id) }
    }

    private fun pngBytes(): ByteArray {
        val bitmap = Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            out.toByteArray()
        }
    }

    private fun waitForText(text: String, timeoutMillis: Long = 20_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForThumbnail(timeoutMillis: Long = 20_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithContentDescription("Photo thumbnail", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun detail_survivesRecreate_thenBackAndConfirmedDelete() {
        waitForThumbnail()
        composeRule.onNodeWithContentDescription("Photo thumbnail", substring = true)
            .performClick()
        waitForText("Photo")
        composeRule.onNodeWithText("Delete").performScrollTo()

        composeRule.activityRule.scenario.recreate()

        // The pushed detail entry must be restored, not popped home.
        waitForText("Photo")
        composeRule.onNodeWithText("Delete").performScrollTo()

        composeRule.onNodeWithContentDescription("Back").performClick()
        waitForText("Your photos")

        composeRule.onNodeWithContentDescription("Photo thumbnail", substring = true)
            .performClick()
        waitForText("Photo")
        composeRule.onNodeWithText("Delete").performScrollTo().performClick()
        waitForText("Delete this photo?")
        // Dialog confirm is composed by NotificationHost above NavDisplay,
        // after the screen's own Delete button in semantics order.
        composeRule.onAllNodesWithText("Delete").onLast().performClick()

        waitForText("No photos yet")
    }
}
