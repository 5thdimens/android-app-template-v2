package com.template.uikit.component

import androidx.compose.material3.DatePicker as MaterialDatePicker
import androidx.compose.material3.DatePickerDialog as MaterialDatePickerDialog
import androidx.compose.material3.DatePickerState as MaterialDatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimePicker as MaterialTimePicker
import androidx.compose.material3.TimePickerState as MaterialTimePickerState
import androidx.compose.material3.rememberDatePickerState as MaterialRememberDatePickerState
import androidx.compose.material3.rememberTimePickerState as MaterialRememberTimePickerState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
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

/**
 * Ui-kit-owned date picker state (wraps Material `MaterialDatePickerState`).
 * Dates cross the ui-kit boundary as epoch millis — no date library types.
 */
@OptIn(ExperimentalMaterial3Api::class)
class DatePickerState internal constructor(
    internal val delegate: MaterialDatePickerState,
) {
    var selectedDateMillis: Long?
        get() = delegate.selectedDateMillis
        set(value) {
            delegate.selectedDateMillis = value
        }

    var displayedMonthMillis: Long
        get() = delegate.displayedMonthMillis
        set(value) {
            delegate.displayedMonthMillis = value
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
    val delegate = MaterialRememberDatePickerState(
        initialSelectedDateMillis = initialSelectedDateMillis,
        initialDisplayedMonthMillis = initialDisplayedMonthMillis,
        initialDisplayMode = initialDisplayMode.toMaterial(),
        yearRange = yearRange,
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

/** Ui-kit-owned time picker state (wraps Material `MaterialTimePickerState`). */
@OptIn(ExperimentalMaterial3Api::class)
class TimePickerState internal constructor(
    internal val delegate: MaterialTimePickerState,
) {
    var hour: Int
        get() = delegate.hour
        set(value) {
            delegate.hour = value
        }

    var minute: Int
        get() = delegate.minute
        set(value) {
            delegate.minute = value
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
    val delegate = MaterialRememberTimePickerState(
        initialHour = initialHour,
        initialMinute = initialMinute,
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
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (title != null) {
                Text(
                    text = title,
                    role = TextRole.TITLE_MEDIUM,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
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
    // When set and a date is present, a trailing clear glyph clears the
    // value to null (picker confirm also delivers null on clear).
    clearLabel: String? = null,
    testTag: String? = null,
) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    // Disabling closes an open picker: the dialog must not stay
    // confirmable over a field the caller just froze (e.g. save in flight).
    LaunchedEffect(enabled) {
        if (!enabled) showPicker = false
    }
    val colors = Theme.colors
    Column(modifier = modifier) {
        if (label != null) {
            Text(
                text = label,
                role = TextRole.LABEL_MEDIUM,
                color = if (enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                modifier = Modifier.padding(bottom = 4.dp),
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
                        .semantics(mergeDescendants = true) { role = Role.Button }
                        .clickable(enabled = enabled, role = Role.Button) { showPicker = true }
                        .padding(start = 2.dp, end = 10.dp),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(width = 36.dp, height = 48.dp),
                    ) {
                        Icon(
                            icon = Icons.CalendarToday,
                            contentDescription = null,
                            tint = IconTint.ON_SURFACE_VARIANT,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Box(
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 12.dp),
                    ) {
                        val text = valueMillis?.let(formatValue)
                        Text(
                            text = text ?: placeholder ?: "",
                            role = TextRole.BODY_MEDIUM,
                            color = if (text != null && enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                            tabularNums = true,
                            maxLines = 1,
                        )
                    }
                }
                if (valueMillis != null && clearLabel != null) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics {
                                role = Role.Button
                                contentDescription = clearLabel
                            }
                            .clickable(enabled = enabled, role = Role.Button) {
                                onValueChange(null)
                            },
                    ) {
                        Icon(
                            icon = Icons.Close,
                            contentDescription = clearLabel,
                            tint = IconTint.ON_SURFACE_VARIANT,
                            modifier = Modifier.size(18.dp),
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
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
    if (showPicker && enabled) {
        val dateState = rememberDatePickerState(initialSelectedDateMillis = valueMillis)
        DatePickerDialog(
            confirmLabel = confirmLabel,
            onConfirm = { millis ->
                onValueChange(millis)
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
    onTimeChange: (hour: Int, minute: Int) -> Unit,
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
    testTag: String? = null,
) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    // Disabling closes an open picker: the dialog must not stay
    // confirmable over a field the caller just froze (e.g. save in flight).
    LaunchedEffect(enabled) {
        if (!enabled) showPicker = false
    }
    val context = LocalContext.current
    val systemIs24Hour = remember(context) { DateFormat.is24HourFormat(context) }
    val use24Hour = is24Hour ?: systemIs24Hour
    // Observable locale (configuration change recomposes with the new one).
    val configuration = LocalConfiguration.current
    val locale = remember(configuration) {
        configuration.locales.get(0) ?: java.util.Locale.US
    }
    Column(modifier = modifier) {
        if (label != null) {
            Text(
                text = label,
                role = TextRole.LABEL_MEDIUM,
                color = if (enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                modifier = Modifier.padding(bottom = 4.dp),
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
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) { role = Role.Button }
                    .clickable(enabled = enabled, role = Role.Button) { showPicker = true }
                    .padding(start = 2.dp, end = 10.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(width = 36.dp, height = 48.dp),
                ) {
                    Icon(
                        icon = Icons.ScheduleOutlined,
                        contentDescription = null,
                        tint = IconTint.ON_SURFACE_VARIANT,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 12.dp),
                ) {
                    val text = if (hour != null && minute != null) {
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
                    Text(
                        text = text ?: placeholder ?: "",
                        role = TextRole.BODY_MEDIUM,
                        color = if (text != null && enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                        tabularNums = true,
                        maxLines = 1,
                    )
                }
            }
        }
        if (supportingText != null) {
            Text(
                text = supportingText,
                role = TextRole.BODY_SMALL,
                color = if (isError) TextColor.ERROR else TextColor.ON_SURFACE_VARIANT,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
    if (showPicker && enabled) {
        val timeState = rememberTimePickerState(
            initialHour = hour ?: 12,
            initialMinute = minute ?: 0,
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
