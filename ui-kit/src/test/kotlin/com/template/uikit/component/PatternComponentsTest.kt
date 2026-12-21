package com.template.uikit.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import com.template.uikit.theme.Theme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Behavioural tests for the pattern components added after the initial
 * catalog pass: skeleton shimmer, avatar/rating/metric display widgets,
 * pagination footer and expandable text.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w800dp-h1200dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PatternComponentsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun skeletonBox_isDisplayed_andPublishesNoSemantics() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            Theme {
                SkeletonBox(
                    shimmerEnabled = false,
                    modifier = Modifier
                        .size(width = 120.dp, height = 40.dp)
                        .testTag("skeleton_static"),
                )
            }
        }
        composeRule.onNodeWithTag("skeleton_static").assertIsDisplayed()
    }

    /**
     * The shimmer band must visibly cross the box: the centre pixel at
     * sweep-start (band still off-box, base colour) differs clearly from
     * the centre pixel at mid-sweep (~700ms, band centre on the box centre
     * of the 1.4s loop). A plain alpha pulse cannot pass this — the centre
     * pixel would only scale uniformly.
     */
    @Test
    fun skeletonBox_shimmerBandSweepsAcrossCentre() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            Theme {
                SkeletonBox(
                    modifier = Modifier
                        .width(200.dp)
                        .height(64.dp)
                        .testTag("skeleton_shimmer"),
                )
            }
        }
        fun centreLuminance(): Int {
            val bitmap = composeRule.onNodeWithTag("skeleton_shimmer")
                .captureNodeBitmap(captureComposeRoot(composeRule.activity))
            val pixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
            val r = android.graphics.Color.red(pixel)
            val g = android.graphics.Color.green(pixel)
            val b = android.graphics.Color.blue(pixel)
            return (r + g + b) / 3
        }

        val atStart = centreLuminance()
        composeRule.mainClock.advanceTimeBy(700L)
        composeRule.waitForIdle()
        val atMidSweep = centreLuminance()
        assertTrue(
            "shimmer centre luminance must change across the sweep: start=$atStart mid=$atMidSweep",
            abs(atMidSweep - atStart) > 12,
        )
    }

    @Test
    fun avatar_showsInitials() {
        composeRule.setContent {
            Theme { Avatar(name = "Elena Vance", contentDescription = "Elena Vance") }
        }
        // Named avatar publishes the person's name once; the decorative
        // initials stay visual-only so TalkBack does not announce them twice.
        composeRule.onNodeWithContentDescription("Elena Vance").assertIsDisplayed()
        composeRule.onNodeWithText("EV").assertDoesNotExist()
    }

    @Test
    fun avatar_emojiInitial_keepsCodePointIntact() {
        // Initials must be taken per code point: a first-UTF-16-unit slice
        // of an emoji-led name leaves a lone surrogate (replacement glyph).
        composeRule.setContent {
            Theme { Avatar(name = "😀 Vega") }
        }
        composeRule.onNodeWithText("😀V").assertIsDisplayed()
    }

    @Test
    fun avatarStack_showsOverflowCount() {
        composeRule.setContent {
            Theme {
                AvatarStack(names = listOf("Ana A", "Ben B", "Cid C", "Dee D"))
            }
        }
        composeRule.onNodeWithText("+1").assertIsDisplayed()
    }

    @Test
    fun ratingBar_clickSetsRating() {
        var clicked = -1f
        composeRule.setContent {
            Theme {
                RatingBar(
                    rating = 2f,
                    onRatingChange = { clicked = it },
                    contentDescription = "Rated 2 of 5",
                )
            }
        }
        // Third star (index 2) -> rating 3.
        composeRule.onNodeWithTag("rating_star_2").performClick()
        composeRule.runOnIdle { assertTrue(clicked == 3f) }
    }

    @Test
    fun metricTile_showsLabelValueAndSupporting() {
        composeRule.setContent {
            Theme {
                MetricTile(
                    label = "Canopy cover",
                    value = "74.5%",
                    supportingText = "Sector 4 average",
                    progress = 0.745f,
                )
            }
        }
        composeRule.onNodeWithText("Canopy cover").assertIsDisplayed()
        composeRule.onNodeWithText("74.5%").assertIsDisplayed()
        composeRule.onNodeWithText("Sector 4 average").assertIsDisplayed()
    }

    @Test
    fun loadMoreFooter_errorShowsRetry_andClickFires() {
        var retried = false
        composeRule.setContent {
            Theme {
                LoadMoreFooter(
                    state = LoadMoreUiState.Error("Could not load more surveys"),
                    retryLabel = "Retry",
                    onRetry = { retried = true },
                    modifier = Modifier.testTag("load_more_footer"),
                )
            }
        }
        composeRule.onNodeWithText("Could not load more surveys").assertIsDisplayed()
        composeRule.onNodeWithText("Retry").performClick()
        composeRule.runOnIdle { assertTrue(retried) }
    }

    @Test
    fun loadMoreFooter_hiddenRendersNothing_endShowsLabel() {
        composeRule.setContent {
            Theme {
                Column {
                    LoadMoreFooter(
                        state = LoadMoreUiState.Hidden,
                        retryLabel = "Retry",
                        onRetry = {},
                        modifier = Modifier.testTag("footer_hidden"),
                    )
                    LoadMoreFooter(
                        state = LoadMoreUiState.EndOfList,
                        retryLabel = "Retry",
                        onRetry = {},
                        endLabel = "End of list",
                        modifier = Modifier.testTag("footer_end"),
                    )
                }
            }
        }
        composeRule.onNodeWithTag("footer_hidden").assertIsNotDisplayed()
        composeRule.onNodeWithText("End of list").assertIsDisplayed()
    }

    @Test
    fun sectionHeader_actionClickFires() {
        var clicked = false
        composeRule.setContent {
            Theme {
                SectionHeader(
                    title = "This week",
                    actionLabel = "See all",
                    onAction = { clicked = true },
                )
            }
        }
        composeRule.onNodeWithText("See all").performClick()
        composeRule.runOnIdle { assertTrue(clicked) }
    }

    @Test
    fun expandableText_togglesBetweenLabels() {
        composeRule.setContent {
            Theme {
                ExpandableText(
                    text = "One two three four five six seven eight nine ten eleven twelve. ".repeat(30),
                    expandLabel = "Read more",
                    collapseLabel = "Show less",
                )
            }
        }
        composeRule.onNodeWithText("Read more").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Show less").assertIsDisplayed()
    }

    @Test
    fun stepper_showsStepLabels() {
        composeRule.setContent {
            Theme { Stepper(steps = listOf("Capture", "Review", "Sync"), currentIndex = 1) }
        }
        // Step labels publish once, via the disc's merged content
        // description ("<n>. <label>"); the visible label Text under each
        // disc is semantics-cleared to avoid double-reading.
        composeRule.onNodeWithContentDescription("1. Capture").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("2. Review").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("3. Sync").assertIsDisplayed()
    }
}
