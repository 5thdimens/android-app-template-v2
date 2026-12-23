package com.template.uikit.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox as MaterialCheckbox
import androidx.compose.material3.RangeSlider as MaterialRangeSlider
import androidx.compose.material3.RangeSliderState
import androidx.compose.material3.RadioButton as MaterialRadioButton
import androidx.compose.material3.Slider as MaterialSlider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Switch as MaterialSwitch
import androidx.compose.material3.TriStateCheckbox as MaterialTriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme
import kotlin.math.abs

enum class ToggleState { ON, OFF, INDETERMINATE }

internal fun ToggleState.toMaterial(): ToggleableState = when (this) {
    ToggleState.ON -> ToggleableState.On
    ToggleState.OFF -> ToggleableState.Off
    ToggleState.INDETERMINATE -> ToggleableState.Indeterminate
}

/** MaterialCheckbox; [onCheckedChange] = null renders a non-interactive indicator. */
@Composable
fun Checkbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    MaterialCheckbox(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
    )
}

/** Tri-state checkbox for parent/child selection trees. */
@Composable
fun TriStateCheckbox(
    state: ToggleState,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    MaterialTriStateCheckbox(
        state = state.toMaterial(),
        onClick = onCheckedChange?.let { handler ->
            { handler(state != ToggleState.ON) }
        },
        modifier = modifier,
        enabled = enabled,
    )
}

/** Radio button; pair options in a column/row owned by the caller. */
@Composable
fun RadioButton(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    MaterialRadioButton(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
    )
}

/**
 * MaterialSwitch. [thumbIcon], when set, shows in the thumb only while on
 * (the standard Material checked-thumb treatment).
 */
@Composable
fun Switch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    thumbIcon: Icons? = null,
    thumbIconContentDescription: String? = null,
) {
    MaterialSwitch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        thumbContent = if (thumbIcon != null) {
            {
                if (checked) {
                    Icon(
                        icon = thumbIcon,
                        contentDescription = thumbIconContentDescription,
                    )
                }
            }
        } else {
            null
        },
    )
}

/**
 * Orders [range] and expands a degenerate (empty) range by 1: Material
 * slider states throw on inverted ranges (coerceIn crash) and require
 * start < endInclusive. Sanitizing here keeps a caller bug visual
 * instead of fatal.
 */
private fun sanitizeRange(range: ClosedFloatingPointRange<Float>): ClosedFloatingPointRange<Float> {
    var lo = minOf(range.start, range.endInclusive)
    var hi = maxOf(range.start, range.endInclusive)
    if (lo.isNaN()) lo = 0f
    if (hi.isNaN()) hi = lo + 1f
    if (hi <= lo) hi = lo + 1f
    // Float extremes defeat the expansion above (MAX_VALUE + 1f ==
    // MAX_VALUE; Inf + 1f == Inf): the range is still degenerate or
    // non-finite, which Material states cannot consume. Fall back to a
    // unit range so a caller bug degrades visually instead of throwing.
    // The width check matters too: -MAX..MAX has finite endpoints but an
    // infinite width, which poisons Material's fraction math (mid-range
    // values pin the thumb at the start edge).
    if (!lo.isFinite() || !hi.isFinite() || hi <= lo || !(hi - lo).isFinite()) return 0f..1f
    return lo..hi
}

/**
 * Upper bound on slider [Slider]-style discrete steps. Material builds a
 * tick array of `steps + 2` entries (both endpoints plus interior ticks):
 * `Int.MAX_VALUE` steps overflows that size to a negative array length and
 * crashes composition (probed), and even a merely huge count would draw
 * thousands of ticks per frame. 1000 ticks is far beyond any real
 * discrete slider.
 */
private const val MAX_SLIDER_STEPS = 1000

private fun sanitizeSteps(steps: Int): Int = steps.coerceIn(0, MAX_SLIDER_STEPS)

/** NaN values pass straight through coerceIn (all comparisons false) and
 * would poison the thumb fraction: degrade NaN to the range start. */
private fun Float.sanitizedValueIn(range: ClosedFloatingPointRange<Float>): Float =
    if (isNaN()) range.start else coerceIn(range)

/**
 * The single controlled-value policy for initial and external slider values.
 * Continuous sliders only clamp; discrete sliders use Material's nearest-tick
 * calculation, with the lower tick winning an exact tie. [range] and [steps]
 * must already be sanitized. Applying this before Material's constructor is
 * essential: constructors retain raw off-tick values while setters snap them.
 */
internal fun Float.controlledValueIn(
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
): Float {
    val coerced = sanitizedValueIn(range)
    if (steps <= 0) return coerced

    val lastIndex = steps + 1
    var closest = coerced
    var closestDistance = Float.POSITIVE_INFINITY
    for (index in 0..lastIndex) {
        // Keep Material's Double interpolation and Float distance comparison so
        // wrapper-controlled values land on exactly the same ticks as setters.
        val tick = (range.start.toDouble() +
            (range.endInclusive.toDouble() - range.start.toDouble()) *
            index.toDouble() / lastIndex.toDouble()).toFloat()
        val distance = abs(tick - coerced)
        if (distance < closestDistance) {
            closest = tick
            closestDistance = distance
        }
    }
    return closest
}

/**
 * Applies an ordered, already-controlled target without letting the old opposite
 * thumb clamp a disjoint translation. Moving above the old end requires writing
 * the end first; downward translations and overlapping targets write start first.
 */
internal fun RangeSliderState.setControlledRange(start: Float, end: Float) {
    if (start > endValue) {
        endValue = end
        startValue = start
    } else {
        startValue = start
        endValue = end
    }
}

/** Single-value slider. Identify the value with a label/`Text` at the call site. */
@Composable
fun Slider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    // State-based slider (the value-based overload is deprecated in
    // Material3 1.5): the remembered state is the drag source of truth,
    // external [value] changes are pushed in when they differ — but never
    // mid-drag, where a transforming parent (snap/round) would fight the
    // thumb. The drag-end sync below lands any skipped external value
    // once the drag finishes, so UI and [value] always converge.
    // Inverted/degenerate valueRange and negative steps are caller bugs
    // that throw inside SliderState; sanitize instead of crashing.
    val safeRange = sanitizeRange(valueRange)
    val safeSteps = sanitizeSteps(steps)
    val controlledValue = value.controlledValueIn(safeRange, safeSteps)
    val sliderState = remember(safeRange, safeSteps) {
        SliderState(controlledValue, safeSteps, safeRange)
    }
    val currentValue by rememberUpdatedState(controlledValue)
    LaunchedEffect(controlledValue, safeRange, safeSteps) {
        if (!sliderState.isDragging && sliderState.value != controlledValue) {
            sliderState.value = controlledValue
        }
    }
    LaunchedEffect(sliderState) {
        snapshotFlow { sliderState.isDragging }.collect { dragging ->
            if (!dragging) {
                if (sliderState.value != currentValue) sliderState.value = currentValue
            }
        }
    }
    MaterialSlider(
        state = sliderState,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        onValueChangeFinished = onValueChangeFinished,
    )
}

/**
 * Breeze form-tile radio option (stitch New Survey "Exposure Condition"):
 * a full-width 14dp tile on the idle surface-2 fill that lifts to
 * surface with a 1.5dp primary outline when selected, carrying a custom
 * 20dp radio glyph (6dp primary ring when on, hairline ring when off).
 */
@Composable
fun RadioTileOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = Theme.colors
    val status = Theme.statusColors
    val container by animateColorAsState(
        targetValue = when {
            !enabled -> colors.surfaceVariant.copy(alpha = 0.55f)
            selected -> colors.surface
            else -> colors.surfaceVariant
        },
        animationSpec = tween(Theme.motion.stateChangeMs),
        label = "radio_tile_bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            !enabled -> colors.outlineVariant.copy(alpha = 0.6f)
            selected -> colors.primary
            else -> Color.Transparent
        },
        animationSpec = tween(Theme.motion.stateChangeMs),
        label = "radio_tile_border",
    )
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Theme.spacing.fieldHeight)
            .clip(Theme.shapes.medium)
            .selectable(
                selected = selected,
                onClick = onClick,
                enabled = enabled,
                role = Role.RadioButton,
            ),
        color = SurfaceColor.SURFACE,
        shape = com.template.uikit.theme.ShapeToken.MEDIUM,
        content = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Theme.spacing.md),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(container)
                    .border(
                        width = if (selected && enabled) 1.5.dp else 1.dp,
                        color = border,
                        shape = Theme.shapes.medium,
                    )
                    .padding(horizontal = Theme.spacing.lg, vertical = Theme.spacing.md),
            ) {
                Box(
                    modifier = Modifier
                        .size(Theme.spacing.iconMd)
                        .clip(CircleShape)
                        .border(
                            width = if (selected) 6.dp else 1.5.dp,
                            color = when {
                                !enabled -> colors.outline.copy(alpha = 0.5f)
                                selected -> colors.primary
                                else -> colors.outline
                            },
                            shape = CircleShape,
                        )
                        .background(colors.surface),
                )
                Text(
                    text = label,
                    role = TextRole.BODY_MEDIUM,
                    color = if (enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                )
            }
        },
    )
}

/**
 * Breeze form-tile checkbox option (stitch New Survey sample flags):
 * same tile chrome as [RadioTileOption] with a 20dp rounded square glyph
 * that fills primary with a white check when on.
 */
@Composable
fun CheckboxTileOption(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = Theme.colors
    val status = Theme.statusColors
    val container by animateColorAsState(
        targetValue = when {
            !enabled -> colors.surfaceVariant.copy(alpha = 0.55f)
            checked -> colors.surface
            else -> colors.surfaceVariant
        },
        animationSpec = tween(Theme.motion.stateChangeMs),
        label = "checkbox_tile_bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            !enabled -> colors.outlineVariant.copy(alpha = 0.6f)
            checked -> colors.primary
            else -> Color.Transparent
        },
        animationSpec = tween(Theme.motion.stateChangeMs),
        label = "checkbox_tile_border",
    )
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Theme.spacing.fieldHeight)
            .clip(Theme.shapes.medium)
            .toggleable(
                value = checked,
                onValueChange = onCheckedChange,
                enabled = enabled,
                role = Role.Checkbox,
            ),
        color = SurfaceColor.SURFACE,
        shape = com.template.uikit.theme.ShapeToken.MEDIUM,
        content = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Theme.spacing.md),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(container)
                    .border(
                        width = if (checked && enabled) 1.5.dp else 1.dp,
                        color = border,
                        shape = Theme.shapes.medium,
                    )
                    .padding(horizontal = Theme.spacing.lg, vertical = Theme.spacing.md),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(Theme.spacing.iconMd)
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (checked) {
                                if (enabled) colors.primary else colors.primary.copy(alpha = 0.5f)
                            } else {
                                colors.surface
                            },
                        )
                        .border(
                            width = 1.5.dp,
                            color = when {
                                !enabled -> colors.outline.copy(alpha = 0.5f)
                                checked -> colors.primary
                                else -> colors.outline
                            },
                            shape = RoundedCornerShape(6.dp),
                        ),
                ) {
                    if (checked) {
                        Icon(
                            icon = Icons.Check,
                            contentDescription = null,
                            tint = IconTint.ON_PRIMARY,
                            modifier = Modifier.size(Theme.spacing.iconXs),
                        )
                    }
                }
                Text(
                    text = label,
                    role = TextRole.BODY_MEDIUM,
                    color = if (enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                )
            }
        },
    )
}

/** Two-thumb range slider over [valueRange]. */
@Composable
fun RangeSlider(
    value: ClosedFloatingPointRange<Float>,
    onValueChange: (ClosedFloatingPointRange<Float>) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    // An inverted range (start > endInclusive) is a caller bug, but
    // coercing each end independently would preserve the inversion and
    // crash inside RangeSliderState; order the pair first, and sanitize
    // valueRange/steps the same way as [Slider].
    val safeRange = sanitizeRange(valueRange)
    val safeSteps = sanitizeSteps(steps)
    val controlledStart = minOf(value.start, value.endInclusive)
        .controlledValueIn(safeRange, safeSteps)
    val controlledEnd = maxOf(value.start, value.endInclusive)
        .controlledValueIn(safeRange, safeSteps)
    val rangeState = remember(safeRange, safeSteps) {
        RangeSliderState(
            controlledStart,
            controlledEnd,
            safeSteps,
            safeRange,
        )
    }
    // RangeSliderState exposes no public dragging flag, so drag state is
    // tracked from the value-change callbacks: external values must not be
    // written into the state mid-drag (a transforming parent — snap,
    // min-separation — would fight the thumb the gesture is driving and
    // the thumbs jitter until drag end). External changes apply while
    // idle; the parent's authoritative range is resynced at drag end.
    var isDragging by remember { mutableStateOf(false) }
    LaunchedEffect(controlledStart, controlledEnd, safeRange, safeSteps, isDragging) {
        if (!isDragging &&
            (rangeState.startValue != controlledStart || rangeState.endValue != controlledEnd)
        ) {
            rangeState.setControlledRange(controlledStart, controlledEnd)
        }
    }
    val currentStart by rememberUpdatedState(controlledStart)
    val currentEnd by rememberUpdatedState(controlledEnd)
    MaterialRangeSlider(
        state = rangeState,
        onValueChange = { range ->
            isDragging = true
            onValueChange(range)
        },
        modifier = modifier,
        enabled = enabled,
        onValueChangeFinished = {
            isDragging = false
            if (rangeState.startValue != currentStart || rangeState.endValue != currentEnd) {
                rangeState.setControlledRange(currentStart, currentEnd)
            }
            onValueChangeFinished?.invoke()
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun SelectionPreview() {
    Theme {
        var checked by remember { mutableStateOf(true) }
        var volume by remember { mutableFloatStateOf(0.6f) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Theme.spacing.md),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Theme.spacing.sm),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = checked, onCheckedChange = { checked = it })
                Text("MaterialCheckbox")
                TriStateCheckbox(state = ToggleState.INDETERMINATE, onCheckedChange = {})
                RadioButton(selected = true, onClick = {})
                Switch(checked = checked, onCheckedChange = { checked = it }, thumbIcon = Icons.Check)
            }
            Slider(value = volume, onValueChange = { volume = it })
        }
    }
}
