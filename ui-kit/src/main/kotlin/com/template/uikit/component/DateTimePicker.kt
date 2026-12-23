package com.template.uikit.component

import androidx.compose.material3.DatePicker as MaterialDatePicker
import androidx.compose.material3.DatePickerDialog as MaterialDatePickerDialog
import androidx.compose.material3.DatePickerState as MaterialDatePickerState
import androidx.compose.material3.DateRangePicker as MaterialDateRangePicker
import androidx.compose.material3.DateRangePickerState as MaterialDateRangePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimePicker as MaterialTimePicker
import androidx.compose.material3.TimePickerState as MaterialTimePickerState
import androidx.compose.material3.rememberDatePickerState as MaterialRememberDatePickerState
import androidx.compose.material3.rememberDateRangePickerState as MaterialRememberDateRangePickerState
import androidx.compose.material3.rememberTimePickerState as MaterialRememberTimePickerState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme

/** Initial display mode for [rememberDatePickerState] (calendar vs text input). */
enum class DatePickerDisplayMode { DATEPICKER, INPUT }

@OptIn(ExperimentalMaterial3Api::class)
internal fun DatePickerDisplayMode.toMaterial() = when (this) {
    DatePickerDisplayMode.DATEPICKER -> androidx.compose.material3.DisplayMode.Picker
    DatePickerDisplayMode.INPUT -> androidx.compose.material3.DisplayMode.Input
}

@OptIn(ExperimentalMaterial3Api::class)
internal fun androidx.compose.material3.DisplayMode.toWrapper() = when (this) {
    androidx.compose.material3.DisplayMode.Picker -> DatePickerDisplayMode.DATEPICKER
    androidx.compose.material3.DisplayMode.Input -> DatePickerDisplayMode.INPUT
    else -> DatePickerDisplayMode.DATEPICKER
}

// Material's calendar model converts epoch millis via Instant (verified:
// Long.MAX_VALUE throws ArithmeticException: long overflow during state
// init) and navigates a fixed year list. Sanitize both inputs instead of
// letting caller extremes crash composition: empty/inverted ranges fall
// back to the default window, years clamp to a UI-sane 1..9999 window,
// and every millis seed/setter clamps into that window's bounds.
private val DEFAULT_PICKER_YEAR_RANGE: IntRange = 1900..2100

private fun sanitizeYearRange(range: IntRange): IntRange {
    if (range.isEmpty()) return DEFAULT_PICKER_YEAR_RANGE
    val lo = range.first.coerceIn(1, 9999)
    val hi = range.last.coerceIn(1, 9999)
    return lo..hi
}

private fun yearRangeBounds(range: IntRange): LongRange {
    val safe = sanitizeYearRange(range)
    val start = java.time.LocalDate.of(safe.first, 1, 1)
        .atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
    val end = java.time.LocalDate.of(safe.last, 12, 31)
        .atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
    return start..end
}

private fun Long?.clampedTo(bounds: LongRange): Long? = this?.coerceIn(bounds.first, bounds.last)

private fun Long.clampedTo(bounds: LongRange): Long = coerceIn(bounds.first, bounds.last)

/** Current-month seed for empty pickers; factories remember it per bounds. */
private fun currentUtcMonthStartMillis(): Long = java.time.LocalDate.now(java.time.ZoneOffset.UTC)
    .withDayOfMonth(1)
    .atStartOfDay(java.time.ZoneOffset.UTC)
    .toInstant()
    .toEpochMilli()

/**
 * Ui-kit-owned date picker state (wraps Material `MaterialDatePickerState`).
 * Dates cross the ui-kit boundary as epoch millis — no date library types.
 */
@OptIn(ExperimentalMaterial3Api::class)
class DatePickerState internal constructor(
    internal val delegate: MaterialDatePickerState,
) {
    private val safeBounds: LongRange = yearRangeBounds(delegate.yearRange)

    var selectedDateMillis: Long?
        get() = delegate.selectedDateMillis
        set(value) {
            delegate.selectedDateMillis = value.clampedTo(safeBounds)
        }

    var displayedMonthMillis: Long
        get() = delegate.displayedMonthMillis
        set(value) {
            delegate.displayedMonthMillis = value.clampedTo(safeBounds)
        }

    var displayMode: DatePickerDisplayMode
        get() = delegate.displayMode.toWrapper()
        set(value) {
            delegate.displayMode = value.toMaterial()
        }

    /** Navigable year bounds fixed at construction (see [rememberDatePickerState]). */
    val yearRange: IntRange get() = delegate.yearRange

    // Note: Material3 1.5 exposes only the millis; derive y/m/d from the
    // epoch value at the call site if needed (java.time, feature-side).
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberDatePickerState(
    initialSelectedDateMillis: Long? = null,
    initialDisplayedMonthMillis: Long? = null,
    initialDisplayMode: DatePickerDisplayMode = DatePickerDisplayMode.DATEPICKER,
    yearRange: IntRange = 1900..2100,
): DatePickerState {
    val safeRange = sanitizeYearRange(yearRange)
    val bounds = yearRangeBounds(safeRange)
    val selectedDateMillis = initialSelectedDateMillis.clampedTo(bounds)
    val fallbackDisplayedMonthMillis = remember(bounds) {
        currentUtcMonthStartMillis().clampedTo(bounds)
    }
    val displayedMonthMillis = initialDisplayedMonthMillis.clampedTo(bounds)
        ?: selectedDateMillis
        // Preserve Material's current-month default when it is navigable;
        // otherwise choose the nearest month inside the supplied range.
        ?: fallbackDisplayedMonthMillis
    val delegate = MaterialRememberDatePickerState(
        initialSelectedDateMillis = selectedDateMillis,
        initialDisplayedMonthMillis = displayedMonthMillis,
        initialDisplayMode = initialDisplayMode.toMaterial(),
        yearRange = safeRange,
    )
    return remember(delegate) { DatePickerState(delegate) }
}

/** Material date picker (modal calendar + input modes). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DatePicker(
    modifier: Modifier = Modifier,
    state: DatePickerState? = null,
) {
    val internalState = rememberDatePickerState()
    val effective = state ?: internalState
    MaterialDatePicker(state = effective.delegate, modifier = modifier)
}

/**
 * Date picker in a dialog with design-system confirm/dismiss actions.
 * [onConfirm] receives the selected epoch millis (null = cleared/none).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DatePickerDialog(
    confirmLabel: String,
    onConfirm: (Long?) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    state: DatePickerState? = null,
    dismissLabel: String? = null,
) {
    val internalState = rememberDatePickerState()
    val effective = state ?: internalState
    MaterialDatePickerDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        // Pin the dialog container to the same surface the ui-kit
        // Dialog wrapper uses, so date/time dialogs match every other
        // dialog surface in both modes.
        colors = androidx.compose.material3.DatePickerDefaults.colors(
            containerColor = Theme.colors.surfaceContainerHigh,
        ),
        confirmButton = {
            Button(
                text = confirmLabel,
                onClick = { onConfirm(effective.selectedDateMillis) },
                variant = ButtonVariant.TEXT,
            )
        },
        dismissButton = dismissLabel?.let { label ->
            {
                Button(
                    text = label,
                    onClick = onDismiss,
                    variant = ButtonVariant.TEXT,
                )
            }
        },
    ) {
        DatePicker(state = effective)
    }
}

/**
 * Ui-kit-owned date-range picker state (wraps Material
 * `MaterialDateRangePickerState`). Dates cross as epoch millis; null
 * endpoints mean "not chosen yet".
 *
 * Per-endpoint setters preserve the other endpoint: Material's
 * `setSelection` drops the end whenever start is null or start > end
 * (verified against the Material3 bytecode), so a naive pass-through
 * silently wiped a valid end on every start-only write (probed). The
 * wrapper instead extends the other endpoint to the written value
 * (single-day range) when the pair would cross or the other side is
 * unset; writing null to either end clears the whole selection, since
 * Material has no representable half-open range.
 */
@OptIn(ExperimentalMaterial3Api::class)
class DateRangePickerState internal constructor(
    internal val delegate: MaterialDateRangePickerState,
) {
    private val safeBounds: LongRange = yearRangeBounds(delegate.yearRange)

    var selectedStartDateMillis: Long?
        get() = delegate.selectedStartDateMillis
        set(value) {
            val start = value.clampedTo(safeBounds)
            if (start == null) {
                delegate.setSelection(null, null)
            } else {
                val end = delegate.selectedEndDateMillis.clampedTo(safeBounds)
                delegate.setSelection(start, if (end == null || end < start) start else end)
            }
        }

    var selectedEndDateMillis: Long?
        get() = delegate.selectedEndDateMillis
        set(value) {
            val end = value.clampedTo(safeBounds)
            if (end == null) {
                delegate.setSelection(null, null)
            } else {
                val start = delegate.selectedStartDateMillis.clampedTo(safeBounds)
                delegate.setSelection(if (start == null || start > end) end else start, end)
            }
        }

    val yearRange: IntRange get() = delegate.yearRange
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberDateRangePickerState(
    initialStartDateMillis: Long? = null,
    initialEndDateMillis: Long? = null,
    initialDisplayedMonthMillis: Long? = null,
    yearRange: IntRange = 1900..2100,
): DateRangePickerState {
    val safeRange = sanitizeYearRange(yearRange)
    val bounds = yearRangeBounds(safeRange)
    val selectedStartDateMillis = initialStartDateMillis.clampedTo(bounds)
    val selectedEndDateMillis = initialEndDateMillis.clampedTo(bounds)
    val fallbackDisplayedMonthMillis = remember(bounds) {
        currentUtcMonthStartMillis().clampedTo(bounds)
    }
    val displayedMonthMillis = initialDisplayedMonthMillis.clampedTo(bounds)
        ?: selectedStartDateMillis
        ?: selectedEndDateMillis
        ?: fallbackDisplayedMonthMillis
    val delegate = MaterialRememberDateRangePickerState(
        initialSelectedStartDateMillis = selectedStartDateMillis,
        initialSelectedEndDateMillis = selectedEndDateMillis,
        initialDisplayedMonthMillis = displayedMonthMillis,
        yearRange = safeRange,
    )
    return remember(delegate) { DateRangePickerState(delegate) }
}

/** Material date-range picker (calendar range selection). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateRangePicker(
    modifier: Modifier = Modifier,
    state: DateRangePickerState? = null,
) {
    val internalState = rememberDateRangePickerState()
    val effective = state ?: internalState
    MaterialDateRangePicker(state = effective.delegate, modifier = modifier)
}

/**
 * Date-range picker in a dialog with design-system actions. [onConfirm]
 * receives the selected start/end epoch millis (either may be null when
 * the user clears or picks a single day).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateRangePickerDialog(
    confirmLabel: String,
    onConfirm: (startMillis: Long?, endMillis: Long?) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    state: DateRangePickerState? = null,
    dismissLabel: String? = null,
) {
    val internalState = rememberDateRangePickerState()
    val effective = state ?: internalState
    // Material3 ships no DateRangePickerDialog; compose it from the
    // design-system Dialog + action row (mirrors TimePickerDialog).
    Dialog(onDismissRequest = onDismiss, modifier = modifier) {
        // Scrollable outer column for small/landscape windows, but the
        // picker itself gets an explicit bounded height: a scroll column
        // measures children at infinite max-height, and the range
        // picker's internal LazyColumn throws IllegalStateException under
        // unbounded constraints (device-found crash; the dialog had no
        // feature callers, so it shipped latent). Bounding to a fraction
        // of the dialog's available height keeps the month list finite
        // while the outer scroll still handles overflow.
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            // Captured explicitly: inside the scroll Column's lambda there
            // are two implicit receivers and `maxHeight` will not resolve.
            val pickerHeight = maxHeight * 0.8f
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                DateRangePicker(
                    state = effective,
                    modifier = Modifier.height(pickerHeight),
                )
            Row(
                modifier = Modifier.fillMaxWidth().padding(
                    horizontal = Theme.spacing.lg,
                    vertical = Theme.spacing.sm,
                ),
                horizontalArrangement = Arrangement.End,
            ) {
                if (dismissLabel != null) {
                    Button(
                        text = dismissLabel,
                        onClick = onDismiss,
                        variant = ButtonVariant.TEXT,
                    )
                }
                Button(
                    text = confirmLabel,
                    onClick = {
                        onConfirm(
                            effective.selectedStartDateMillis,
                            effective.selectedEndDateMillis,
                        )
                    },
                    variant = ButtonVariant.TEXT,
                )
            }
            }
        }
    }
}

/** Ui-kit-owned time picker state (wraps Material `MaterialTimePickerState`). */
@OptIn(ExperimentalMaterial3Api::class)
class TimePickerState internal constructor(
    internal val delegate: MaterialTimePickerState,
) {
    var hour: Int
        get() = delegate.hour
        set(value) {
            delegate.hour = value.coerceIn(0, 23)
        }

    var minute: Int
        get() = delegate.minute
        set(value) {
            delegate.minute = value.coerceIn(0, 59)
        }

    var is24Hour: Boolean
        get() = delegate.is24hour
        set(value) {
            delegate.is24hour = value
        }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberTimePickerState(
    initialHour: Int = 12,
    initialMinute: Int = 0,
    is24Hour: Boolean = true,
): TimePickerState {
    // Material throws IAE outside [0..23]/[0..59]: clamp caller values
    // (TimeField already clamps its own seeds; the public wrapper must
    // not trust its callers either).
    val delegate = MaterialRememberTimePickerState(
        initialHour = initialHour.coerceIn(0, 23),
        initialMinute = initialMinute.coerceIn(0, 59),
        is24Hour = is24Hour,
    )
    return remember(delegate) { TimePickerState(delegate) }
}

/**
 * Clock-dial time picker in a design-system dialog with confirm/dismiss
 * actions (the stitch "Select Collection Time" sheet). [onConfirm]
 * receives the chosen hour/minute.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePickerDialog(
    confirmLabel: String,
    onConfirm: (hour: Int, minute: Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    state: TimePickerState? = null,
    title: String? = null,
    dismissLabel: String? = null,
) {
    val internalState = rememberTimePickerState()
    val effective = state ?: internalState
    Dialog(onDismissRequest = onDismiss, modifier = modifier) {
        Column(
            // Scrollable so small/landscape windows (or large font
            // scales) cannot push the confirm row off-window.
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(Theme.spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (title != null) {
                Text(
                    text = title,
                    role = TextRole.TITLE_MEDIUM,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = Theme.spacing.lg),
                )
            }
            TimePicker(state = effective)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                if (dismissLabel != null) {
                    Button(
                        text = dismissLabel,
                        onClick = onDismiss,
                        variant = ButtonVariant.TEXT,
                    )
                }
                Button(
                    text = confirmLabel,
                    onClick = { onConfirm(effective.hour, effective.minute) },
                    variant = ButtonVariant.TEXT,
                )
            }
        }
    }
}

/** Keeps an existing field value navigable instead of clamping it to 1900..2100. */
private fun dateFieldYearRange(valueMillis: Long?): IntRange {
    if (valueMillis == null) return DEFAULT_PICKER_YEAR_RANGE
    val year = java.time.Instant.ofEpochMilli(valueMillis)
        .atZone(java.time.ZoneOffset.UTC)
        .year
    return minOf(DEFAULT_PICKER_YEAR_RANGE.first, year)..
        maxOf(DEFAULT_PICKER_YEAR_RANGE.last, year)
}

/** Associates the visible external label and empty-state hint with the button. */
private fun SemanticsPropertyReceiver.fieldButtonSemantics(
    label: String?,
    placeholder: String?,
    text: String?,
) {
    role = Role.Button
    val accessibleLabel = label?.takeIf { it.isNotBlank() }
    if (accessibleLabel != null) {
        val accessibleValue = text?.takeIf { it.isNotBlank() }
        contentDescription = if (accessibleValue == null) {
            accessibleLabel
        } else {
            "$accessibleLabel, $accessibleValue"
        }
    }
    // The placeholder remains merged Text (and therefore an accessible name
    // when no label exists); HintText also identifies it specifically as a hint.
    if (text == null) {
        placeholder?.takeIf { it.isNotBlank() }?.let { hintText = it }
    }
}

/**
 * Form date input: a Breeze field showing the formatted date (tabular)
 * with a leading calendar glyph; tapping the glyph or the field opens
 * the [DatePickerDialog]. The caller formats the value (epoch millis in,
 * display string out) and supplies the dialog button copy.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(
    valueMillis: Long?,
    onValueChange: (Long?) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    isError: Boolean = false,
    enabled: Boolean = true,
    supportingText: String? = null,
    formatValue: (Long) -> String,
    confirmLabel: String,
    dismissLabel: String? = null,
    // Trailing clear (×) glyph: shown while a date is present unless
    // [showClearButton] is false; tapping clears the value to null
    // (picker confirm also delivers null on clear). [clearLabel] is its
    // localised accessible name.
    clearLabel: String? = null,
    showClearButton: Boolean = false,
    testTag: String? = null,
) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    // Disabling closes an open picker: the dialog must not stay
    // confirmable over a field the caller just froze (e.g. save in flight).
    LaunchedEffect(enabled) {
        if (!enabled) showPicker = false
    }
    val text = valueMillis?.let(formatValue)
    Column(modifier = modifier) {
        if (label != null) {
            Text(
                text = label,
                role = TextRole.LABEL_MEDIUM,
                color = if (enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                modifier = Modifier.padding(bottom = Theme.spacing.xs),
            )
        }
        var chain: Modifier = Modifier.fillMaxWidth()
        if (testTag != null) chain = chain.testTag(testTag)
        FieldShell(
            modifier = chain,
            active = showPicker,
            isError = isError,
            enabled = enabled,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                // One merged button node (glyph + value) instead of nested
                // clickables TalkBack would focus twice.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .semantics(mergeDescendants = true) {
                            fieldButtonSemantics(label, placeholder, text)
                        }
                        .clickable(enabled = enabled, role = Role.Button) { showPicker = true }
                        .padding(start = Theme.spacing.micro, end = Theme.spacing.gapSm),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(width = Theme.spacing.tileSm, height = Theme.spacing.fieldHeight),
                    ) {
                        Icon(
                            icon = Icons.CalendarToday,
                            contentDescription = null,
                            tint = IconTint.ON_SURFACE_VARIANT,
                            modifier = Modifier.size(Theme.spacing.iconSm),
                        )
                    }
                    Box(
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = Theme.spacing.md),
                    ) {
                        Text(
                            text = text ?: placeholder ?: "",
                            role = TextRole.BODY_MEDIUM,
                            color = if (text != null && enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                            tabularNums = true,
                            maxLines = 1,
                        )
                    }
                }
                if (valueMillis != null && showClearButton && enabled) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .defaultMinSize(
                                minWidth = Theme.spacing.fieldHeight,
                                minHeight = Theme.spacing.fieldHeight,
                            )
                            // clickable owns the merged button semantics;
                            // the icon's clearLabel is the accessible name.
                            .clickable(enabled = enabled, role = Role.Button) {
                                onValueChange(null)
                            },
                    ) {
                        Icon(
                            icon = Icons.Close,
                            contentDescription = clearLabel?.takeIf { it.isNotBlank() }
                                ?: stringResource(com.template.uikit.R.string.uikit_clear),
                            tint = IconTint.ON_SURFACE_VARIANT,
                            modifier = Modifier.size(Theme.spacing.iconSm),
                        )
                    }
                }
            }
        }
        if (supportingText != null) {
            Text(
                text = supportingText,
                role = TextRole.BODY_SMALL,
                color = if (isError) TextColor.ERROR else TextColor.ON_SURFACE_VARIANT,
                modifier = Modifier.padding(top = Theme.spacing.xs),
            )
        }
    }
    if (showPicker && enabled) {
        val dateState = rememberDatePickerState(
            initialSelectedDateMillis = valueMillis,
            yearRange = dateFieldYearRange(valueMillis),
        )
        // Material canonicalizes dates to UTC midnight. Save the opening pair
        // so Confirm without an edit round-trips the caller's exact value (also
        // across recreation), while a real selection returns canonical millis.
        val originalHolder = rememberSaveable(dateState) { mutableStateOf(valueMillis) }
        val initialHolder = rememberSaveable(dateState) {
            mutableStateOf(dateState.selectedDateMillis)
        }
        val originalValue by originalHolder
        val initialMillis by initialHolder
        // External value changes while the picker is open: reseed ONLY when
        // the user has not diverged from the opening selection. Confirming
        // an untouched dialog then round-trips the NEW caller value instead
        // of overwriting it with the stale opening one; a diverged (edited)
        // dialog keeps the user's in-flight selection.
        LaunchedEffect(valueMillis) {
            if (valueMillis != originalHolder.value &&
                dateState.selectedDateMillis == initialHolder.value
            ) {
                // rememberDatePickerState keys on the initial value, so a
                // changed valueMillis alone never reseeds the state.
                dateState.selectedDateMillis = valueMillis
                originalHolder.value = valueMillis
                initialHolder.value = dateState.selectedDateMillis
            }
        }
        DatePickerDialog(
            confirmLabel = confirmLabel,
            onConfirm = { millis ->
                onValueChange(if (millis == initialMillis) originalValue else millis)
                showPicker = false
            },
            onDismiss = { showPicker = false },
            state = dateState,
            dismissLabel = dismissLabel,
        )
    }
}

/**
 * Form time input: a Breeze field showing `HH:mm` (tabular) with a
 * leading clock glyph; tapping opens the [TimePickerDialog]. Pair with
 * [DateField] in a row for the stitch timestamp pair.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeField(
    hour: Int?,
    minute: Int?,
    // Nullable pair: (null, null) is the clear action (trailing × glyph
    // or picker-side clear), mirroring [DateField]'s nullable value.
    onTimeChange: (hour: Int?, minute: Int?) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    isError: Boolean = false,
    enabled: Boolean = true,
    supportingText: String? = null,
    confirmLabel: String,
    dismissLabel: String? = null,
    dialogTitle: String? = null,
    // Null follows the device setting (DateFormat.is24HourFormat).
    is24Hour: Boolean? = null,
    // Trailing clear (×): shown while a time is present unless
    // [showClearButton] is false; [clearLabel] is its accessible name.
    clearLabel: String? = null,
    showClearButton: Boolean = false,
    testTag: String? = null,
) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    // Disabling closes an open picker: the dialog must not stay
    // confirmable over a field the caller just froze (e.g. save in flight).
    LaunchedEffect(enabled) {
        if (!enabled) showPicker = false
    }
    val context = LocalContext.current
    // Read the current setting on every recomposition; remember(context) would
    // pin the initial 12/24-hour choice even after Settings.System changes.
    val systemIs24Hour = DateFormat.is24HourFormat(context)
    val use24Hour = is24Hour ?: systemIs24Hour
    // Observable locale (configuration change recomposes with the new one).
    val configuration = LocalConfiguration.current
    val locale = remember(configuration) {
        configuration.locales.get(0) ?: java.util.Locale.US
    }
    // Out-of-range caller values render the placeholder instead of crashing;
    // the picker seeds below are clamped independently.
    val text = if (hour != null && minute != null && hour in 0..23 && minute in 0..59) {
        if (use24Hour) {
            String.format(java.util.Locale.US, "%02d:%02d", hour, minute)
        } else {
            java.time.format.DateTimeFormatter
                .ofPattern("h:mm a", locale)
                .format(java.time.LocalTime.of(hour, minute))
        }
    } else {
        null
    }
    Column(modifier = modifier) {
        if (label != null) {
            Text(
                text = label,
                role = TextRole.LABEL_MEDIUM,
                color = if (enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                modifier = Modifier.padding(bottom = Theme.spacing.xs),
            )
        }
        var chain: Modifier = Modifier.fillMaxWidth()
        if (testTag != null) chain = chain.testTag(testTag)
        FieldShell(
            modifier = chain,
            active = showPicker,
            isError = isError,
            enabled = enabled,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                // One merged button node (glyph + value), like [DateField];
                // the clear sibling stays outside it so its tap cannot
                // reopen the picker.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .semantics(mergeDescendants = true) {
                            fieldButtonSemantics(label, placeholder, text)
                        }
                        .clickable(enabled = enabled, role = Role.Button) { showPicker = true }
                        .padding(start = Theme.spacing.micro, end = Theme.spacing.gapSm),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(width = Theme.spacing.tileSm, height = Theme.spacing.fieldHeight),
                    ) {
                        Icon(
                            icon = Icons.ScheduleOutlined,
                        contentDescription = null,
                        tint = IconTint.ON_SURFACE_VARIANT,
                        modifier = Modifier.size(Theme.spacing.iconSm),
                    )
                }
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = Theme.spacing.md),
                ) {
                    Text(
                        text = text ?: placeholder ?: "",
                        role = TextRole.BODY_MEDIUM,
                        color = if (text != null && enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                        tabularNums = true,
                        maxLines = 1,
                    )
                    }
                }
                // Either part set shows clear: a partial pair (hour only)
                // renders the placeholder but must still be clearable —
                // requiring both trapped the stale partial value.
                if ((hour != null || minute != null) && showClearButton && enabled) {
                    ClearFieldButton(
                        contentDescription = clearLabel,
                        enabled = enabled,
                    ) { onTimeChange(null, null) }
                }
            }
        }
        if (supportingText != null) {
            Text(
                text = supportingText,
                role = TextRole.BODY_SMALL,
                color = if (isError) TextColor.ERROR else TextColor.ON_SURFACE_VARIANT,
                modifier = Modifier.padding(top = Theme.spacing.xs),
            )
        }
    }
    if (showPicker && enabled) {
        // rememberTimePickerState is initial-only: toggling the system
        // 12/24-hour setting while the dialog is open would leave the dial
        // in the opening format. Keying on the format recreates the state
        // (seeded from the current hour/minute params) so the dial always
        // matches the setting the field behind it is rendering.
        key(use24Hour) {
            val timeState = rememberTimePickerState(
                initialHour = (hour ?: 12).coerceIn(0, 23),
                initialMinute = (minute ?: 0).coerceIn(0, 59),
                is24Hour = use24Hour,
            )
            TimePickerDialog(
                confirmLabel = confirmLabel,
                onConfirm = { selectedHour, selectedMinute ->
                    onTimeChange(selectedHour, selectedMinute)
                    showPicker = false
                },
                onDismiss = { showPicker = false },
                state = timeState,
                title = dialogTitle,
                dismissLabel = dismissLabel,
            )
        }
    }
}

/** Material clock-dial time picker. Pair with [TextField] input if needed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePicker(
    modifier: Modifier = Modifier,
    state: TimePickerState? = null,
) {
    val internalState = rememberTimePickerState()
    val effective = state ?: internalState
    MaterialTimePicker(state = effective.delegate, modifier = modifier)
}

@Preview(showBackground = true)
@Composable
private fun DateTimePickerPreview() {
    Theme {
        TimePicker()
    }
}
