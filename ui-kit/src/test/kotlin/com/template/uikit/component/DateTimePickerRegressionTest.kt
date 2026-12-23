package com.template.uikit.component

import android.content.res.Configuration
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.template.uikit.theme.Theme
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class DateTimePickerRegressionTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun setContent(content: @Composable () -> Unit) {
        composeRule.setContent {
            Theme {
                Column { content() }
            }
        }
    }

    private fun utcMillis(
        year: Int,
        month: Int,
        day: Int,
        hour: Int = 0,
        minute: Int = 0,
    ): Long = LocalDateTime.of(year, month, day, hour, minute)
        .toInstant(ZoneOffset.UTC)
        .toEpochMilli()

    private fun monthStart(year: Int, month: Int): Long = utcMillis(year, month, 1)

    private fun awaitText(text: String) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithText(text).fetchSemanticsNode() }.isSuccess
        }
    }

    @Test
    fun datePickerFactory_nullDisplayedMonth_usesSelectionAndPreservesExplicitMonth() {
        val selected = utcMillis(2024, 7, 15, 13, 45)
        val explicitMonth = monthStart(2022, 3)
        lateinit var selectedState: DatePickerState
        lateinit var explicitState: DatePickerState
        setContent {
            selectedState = rememberDatePickerState(
                initialSelectedDateMillis = selected,
                yearRange = 2020..2030,
            )
            explicitState = rememberDatePickerState(
                initialSelectedDateMillis = selected,
                initialDisplayedMonthMillis = explicitMonth,
                yearRange = 2020..2030,
            )
        }

        assertEquals(monthStart(2024, 7), selectedState.displayedMonthMillis)
        assertEquals(explicitMonth, explicitState.displayedMonthMillis)
    }

    @Test
    fun datePickerFactory_emptySelection_customFutureRange_startsInsideRange() {
        val futureYear = java.time.Year.now(ZoneOffset.UTC).value + 100
        lateinit var state: DatePickerState
        setContent {
            state = rememberDatePickerState(yearRange = futureYear..futureYear)
        }

        assertEquals(monthStart(futureYear, 1), state.displayedMonthMillis)
        assertTrue(state.yearRange.contains(futureYear))
    }

    @Test
    fun dateRangeFactory_nullDisplayedMonth_usesSelectionOrMonthInsideRange() {
        val start = utcMillis(2024, 7, 15)
        val end = utcMillis(2024, 7, 20)
        val futureYear = java.time.Year.now(ZoneOffset.UTC).value + 100
        lateinit var selectedState: DateRangePickerState
        lateinit var emptyState: DateRangePickerState
        setContent {
            selectedState = rememberDateRangePickerState(
                initialStartDateMillis = start,
                initialEndDateMillis = end,
                yearRange = 2020..2030,
            )
            emptyState = rememberDateRangePickerState(
                yearRange = futureYear..futureYear,
            )
        }

        assertEquals(monthStart(2024, 7), selectedState.delegate.displayedMonthMillis)
        assertEquals(monthStart(futureYear, 1), emptyState.delegate.displayedMonthMillis)
    }

    private fun assertUnchangedConfirmRoundTrips(original: Long) {
        val confirmed = AtomicReference<Long?>(null)
        val calls = AtomicInteger(0)
        setContent {
            DateField(
                valueMillis = original,
                onValueChange = {
                    confirmed.set(it)
                    calls.incrementAndGet()
                },
                formatValue = { "formatted date" },
                confirmLabel = "OK",
            )
        }
        composeRule.onNodeWithText("formatted date").performClick()
        awaitText("OK")

        composeRule.onNodeWithText("OK")
            .performSemanticsAction(SemanticsActions.OnClick)

        composeRule.waitUntil(timeoutMillis = 5_000) { calls.get() == 1 }
        assertEquals(original, confirmed.get())
    }

    @Test
    fun dateField_unchangedConfirm_roundTripsOriginal1899Value() {
        assertUnchangedConfirmRoundTrips(utcMillis(1899, 12, 31, 23, 30))
    }

    @Test
    fun dateField_unchangedConfirm_roundTripsOriginal2500Value() {
        assertUnchangedConfirmRoundTrips(utcMillis(2500, 1, 1, 13, 45))
    }

    @Test
    fun timeField_systemHourFormat_changesOnRecompositionAndConfigurationChange() {
        val resolver = composeRule.activity.contentResolver
        Settings.System.putString(resolver, Settings.System.TIME_12_24, "24")
        val initialConfiguration = Configuration(composeRule.activity.resources.configuration)
            .apply { setLocale(Locale.US) }
        var configuration by mutableStateOf(initialConfiguration)
        var recompositionTick by mutableIntStateOf(0)
        setContent {
            CompositionLocalProvider(LocalConfiguration provides configuration) {
                Text(text = "recomposition $recompositionTick")
                TimeField(
                    hour = 13,
                    minute = 5,
                    onTimeChange = { _, _ -> },
                    confirmLabel = "OK",
                    is24Hour = null,
                    // Change a real input so Compose cannot skip TimeField
                    // while only a sibling Text recomposes.
                    supportingText = "tick $recompositionTick",
                )
            }
        }
        composeRule.onNodeWithText("13:05").assertIsDisplayed()

        // Same configuration, unrelated recomposition: the new Settings value
        // must still be read instead of the remember(context) cached value.
        Settings.System.putString(resolver, Settings.System.TIME_12_24, "12")
        assertFalse(android.text.format.DateFormat.is24HourFormat(composeRule.activity))
        composeRule.runOnIdle { recompositionTick++ }
        awaitText("1:05 PM")

        // A configuration-driven recomposition follows a subsequent change too.
        Settings.System.putString(resolver, Settings.System.TIME_12_24, "24")
        composeRule.runOnIdle {
            configuration = Configuration(initialConfiguration).apply {
                fontScale = initialConfiguration.fontScale + 0.1f
            }
        }
        awaitText("13:05")
    }

    @Test
    fun dateAndTimeField_emptyLabelsAndPlaceholders_areOnMergedButtons() {
        setContent {
            DateField(
                valueMillis = null,
                onValueChange = {},
                label = "Date",
                placeholder = "Pick date",
                formatValue = { "unused" },
                confirmLabel = "OK",
            )
            TimeField(
                hour = null,
                minute = null,
                onTimeChange = { _, _ -> },
                label = "Time",
                placeholder = "Pick time",
                confirmLabel = "OK",
                is24Hour = true,
            )
        }

        val date = composeRule.onNodeWithContentDescription("Date").fetchSemanticsNode()
        val time = composeRule.onNodeWithContentDescription("Time").fetchSemanticsNode()
        assertEquals(Role.Button, date.config[SemanticsProperties.Role])
        assertEquals(Role.Button, time.config[SemanticsProperties.Role])
        assertEquals("Pick date", date.config[SemanticsProperties.HintText])
        assertEquals("Pick time", time.config[SemanticsProperties.HintText])
        assertEquals(listOf("Pick date"), date.config[SemanticsProperties.Text].map { it.text })
        assertEquals(listOf("Pick time"), time.config[SemanticsProperties.Text].map { it.text })
        assertTrue(SemanticsActions.OnClick in date.config)
        assertTrue(SemanticsActions.OnClick in time.config)
    }

    @Test
    fun dateAndTimeField_labelsKeepCurrentValueInAccessibleName() {
        setContent {
            DateField(
                valueMillis = utcMillis(2023, 12, 9),
                onValueChange = {},
                label = "Date",
                placeholder = "Pick date",
                formatValue = { "09 Dec 2023" },
                confirmLabel = "OK",
            )
            TimeField(
                hour = 13,
                minute = 5,
                onTimeChange = { _, _ -> },
                label = "Time",
                placeholder = "Pick time",
                confirmLabel = "OK",
                is24Hour = true,
            )
        }

        val date = composeRule.onNodeWithContentDescription("Date, 09 Dec 2023")
            .fetchSemanticsNode()
        val time = composeRule.onNodeWithContentDescription("Time, 13:05")
            .fetchSemanticsNode()
        assertEquals(listOf("09 Dec 2023"), date.config[SemanticsProperties.Text].map { it.text })
        assertEquals(listOf("13:05"), time.config[SemanticsProperties.Text].map { it.text })
        assertFalse(SemanticsProperties.HintText in date.config)
        assertFalse(SemanticsProperties.HintText in time.config)
    }
}
