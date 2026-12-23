package com.template.uikit.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.RangeSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Theme
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class SelectionControlledStateTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setContent(content: @Composable () -> Unit) {
        composeRule.setContent {
            Theme {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                ) { content() }
            }
        }
    }

    private fun rangeThumbNodes(): List<SemanticsNode> =
        composeRule.onAllNodes(SemanticsMatcher("progress range") {
            it.config.contains(SemanticsProperties.ProgressBarRangeInfo)
        }).fetchSemanticsNodes()
            .sortedBy { it.config[SemanticsProperties.ProgressBarRangeInfo].current }

    private fun renderedRangeValues(): List<Float> = rangeThumbNodes().map {
        it.config[SemanticsProperties.ProgressBarRangeInfo].current
    }

    private fun awaitRenderedRange(start: Float, end: Float) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            val values = renderedRangeValues()
            values.size == 2 &&
                abs(values[0] - start) < 0.0001f &&
                abs(values[1] - end) < 0.0001f
        }
        val values = renderedRangeValues()
        assertEquals(start, values[0], 0.0001f)
        assertEquals(end, values[1], 0.0001f)
    }

    private fun renderedSingleValue(): Float =
        composeRule.onAllNodes(SemanticsMatcher("progress range") {
            it.config.contains(SemanticsProperties.ProgressBarRangeInfo)
        }).fetchSemanticsNodes()
            .single()
            .config[SemanticsProperties.ProgressBarRangeInfo]
            .current

    private fun awaitRenderedSingleValue(expected: Float) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { abs(renderedSingleValue() - expected) < 0.0001f }
                .getOrDefault(false)
        }
        assertEquals(expected, renderedSingleValue(), 0.0001f)
    }

    @Test
    fun controlledRangeResync_disjointUpwardAndDownwardTargets_doNotClamp() {
        val state = RangeSliderState(0.1f, 0.2f, 0, 0f..1f)

        state.setControlledRange(0.8f, 0.9f)
        assertEquals(0.8f, state.startValue, 0f)
        assertEquals(0.9f, state.endValue, 0f)

        state.setControlledRange(0.1f, 0.2f)
        assertEquals(0.1f, state.startValue, 0f)
        assertEquals(0.2f, state.endValue, 0f)

        // Repeating the upward transformation proves the result depends on the
        // target, not on which disjoint history produced the old thumb pair.
        state.setControlledRange(0.8f, 0.9f)
        assertEquals(0.8f, state.startValue, 0f)
        assertEquals(0.9f, state.endValue, 0f)
    }

    @Test
    fun rangeSlider_externalUpwardTranslation_movesBothThumbs() {
        var range by mutableStateOf(0.1f..0.2f)
        setContent {
            RangeSlider(
                value = range,
                onValueChange = { range = it },
                modifier = Modifier.testTag("range_up"),
            )
            Button(text = "Translate up", onClick = { range = 0.8f..0.9f })
        }
        awaitRenderedRange(0.1f, 0.2f)

        composeRule.onNodeWithText("Translate up").performClick()

        awaitRenderedRange(0.8f, 0.9f)
    }

    @Test
    fun rangeSlider_externalDownwardTranslation_movesBothThumbs() {
        var range by mutableStateOf(0.8f..0.9f)
        setContent {
            RangeSlider(
                value = range,
                onValueChange = { range = it },
                modifier = Modifier.testTag("range_down"),
            )
            Button(text = "Translate down", onClick = { range = 0.1f..0.2f })
        }
        awaitRenderedRange(0.8f, 0.9f)

        composeRule.onNodeWithText("Translate down").performClick()

        awaitRenderedRange(0.1f, 0.2f)
    }

    @Test
    fun rangeSlider_transformingParent_setProgressAndFinish_convergesToTarget() {
        var range by mutableStateOf(0.1f..0.2f)
        var finished = 0
        setContent {
            RangeSlider(
                value = range,
                onValueChange = { range = 0.8f..0.9f },
                onValueChangeFinished = { finished++ },
                modifier = Modifier.testTag("range_transform"),
            )
        }
        awaitRenderedRange(0.1f, 0.2f)
        val startThumb = rangeThumbNodes().first()

        composeRule.runOnIdle {
            val setProgress = startThumb.config[SemanticsActions.SetProgress].action
            assertTrue(
                "the start thumb must accept a new progress value",
                setProgress != null && setProgress.invoke(0.85f),
            )
        }

        awaitRenderedRange(0.8f, 0.9f)
        assertEquals(1, finished)
    }

    @Test
    fun slider_offTickValue_sameParametersAcrossHistories_renderSameTick() {
        var value by mutableFloatStateOf(0.25f)
        setContent {
            Slider(
                value = value,
                onValueChange = { value = it },
                steps = 1,
                modifier = Modifier.testTag("single_controlled"),
            )
            Button(text = "Detour", onClick = { value = 0.75f })
            Button(text = "Original", onClick = { value = 0.25f })
        }

        // Ticks are 0, .5, 1. Exact ties deterministically choose the lower tick.
        awaitRenderedSingleValue(0f)
        composeRule.onNodeWithText("Detour").performClick()
        awaitRenderedSingleValue(0.5f)
        composeRule.onNodeWithText("Original").performClick()
        awaitRenderedSingleValue(0f)
    }

    @Test
    fun rangeSlider_offTickValue_sameParametersAcrossHistories_renderSameTicks() {
        var range by mutableStateOf(0.25f..0.75f)
        setContent {
            RangeSlider(
                value = range,
                onValueChange = { range = it },
                steps = 1,
                modifier = Modifier.testTag("range_controlled"),
            )
            Button(text = "Range detour", onClick = { range = 0.8f..0.9f })
            Button(text = "Range original", onClick = { range = 0.25f..0.75f })
        }

        awaitRenderedRange(0f, 0.5f)
        composeRule.onNodeWithText("Range detour").performClick()
        awaitRenderedRange(1f, 1f)
        composeRule.onNodeWithText("Range original").performClick()
        awaitRenderedRange(0f, 0.5f)
    }
}
