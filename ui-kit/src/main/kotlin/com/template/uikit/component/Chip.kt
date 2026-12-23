package com.template.uikit.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip as MaterialAssistChip
import androidx.compose.material3.ElevatedAssistChip
import androidx.compose.material3.ElevatedFilterChip
import androidx.compose.material3.ElevatedSuggestionChip
import androidx.compose.material3.FilterChip as MaterialFilterChip
import androidx.compose.material3.InputChip as MaterialInputChip
import androidx.compose.material3.SuggestionChip as MaterialSuggestionChip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Icons
import com.template.uikit.theme.ShapeToken
import com.template.uikit.theme.Theme
import com.template.uikit.theme.resolve

/** Breeze chips are pill-shaped (9999px stadium via `ShapeToken.FULL`).
 *  Assist chip: smart/action shortcut (calendar invite, reply…). */
@Composable
fun AssistChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: Icons? = null,
    elevated: Boolean = false,
) {
    val labelContent: @Composable () -> Unit = { Text(text = label, role = TextRole.LABEL_MEDIUM) }
    val leadingIcon: (@Composable () -> Unit)? = icon?.let { glyph ->
        { Icon(icon = glyph, contentDescription = null) }
    }
    if (elevated) {
        ElevatedAssistChip(
            onClick = onClick,
            label = labelContent,
            modifier = modifier,
            shape = ShapeToken.FULL.resolve(),
            enabled = enabled,
            leadingIcon = leadingIcon,
        )
    } else {
        MaterialAssistChip(
            onClick = onClick,
            label = labelContent,
            modifier = modifier,
            shape = ShapeToken.FULL.resolve(),
            enabled = enabled,
            leadingIcon = leadingIcon,
        )
    }
}

/** Suggestion chip: dynamic reply/suggestion row item. */
@Composable
fun SuggestionChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: Icons? = null,
    elevated: Boolean = false,
) {
    val labelContent: @Composable () -> Unit = { Text(text = label, role = TextRole.LABEL_MEDIUM) }
    val leadingIcon: (@Composable () -> Unit)? = icon?.let { glyph ->
        { Icon(icon = glyph, contentDescription = null) }
    }
    if (elevated) {
        ElevatedSuggestionChip(
            onClick = onClick,
            label = labelContent,
            modifier = modifier,
            shape = ShapeToken.FULL.resolve(),
            enabled = enabled,
            icon = leadingIcon,
        )
    } else {
        MaterialSuggestionChip(
            onClick = onClick,
            label = labelContent,
            modifier = modifier,
            shape = ShapeToken.FULL.resolve(),
            enabled = enabled,
            icon = leadingIcon,
        )
    }
}

/**
 * Filter chip for faceted selection. The leading glyph slot shows the
 * check while selected (unless [showCheckWhenSelected] is false), else
 * the caller-supplied [icon] (if any).
 */
@Composable
fun FilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: Icons? = null,
    showCheckWhenSelected: Boolean = true,
    elevated: Boolean = false,
) {
    val leadingIcon: @Composable () -> Unit = {
        when {
            selected && showCheckWhenSelected -> Icon(icon = Icons.Check, contentDescription = null)
            icon != null -> Icon(icon = icon, contentDescription = null)
        }
    }
    val chipColors = Theme.colors
    if (elevated) {
        ElevatedFilterChip(
            selected = selected,
            onClick = onClick,
            label = { Text(text = label, role = TextRole.LABEL_MEDIUM) },
            modifier = modifier,
            shape = ShapeToken.FULL.resolve(),
            enabled = enabled,
            leadingIcon = leadingIcon,
            // Same Breeze selected treatment as the standard path
            // below: elevation must not change the chip's colours.
            colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
                containerColor = chipColors.surfaceVariant,
                labelColor = chipColors.onSurface,
                iconColor = chipColors.onSurfaceVariant,
                selectedContainerColor = chipColors.onBackground,
                selectedLabelColor = chipColors.inverseOnSurface,
                selectedLeadingIconColor = chipColors.inverseOnSurface,
            ),
        )
    } else if (!showCheckWhenSelected && icon == null) {
        // Breeze screen filter chip (stitch Surveys): a plain pill — ink
        // fill with inverse text when selected, surface-2 fill with a
        // line-2 hairline when not; label-medium at 16x9dp padding.
        // The visual pill is ~34dp tall, so the 48dp touch target wraps
        // it (same pattern as PillAction): hit area meets a11y size
        // without changing the specimen geometry.
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .defaultMinSize(
                    minWidth = Theme.spacing.fieldHeight,
                    minHeight = Theme.spacing.fieldHeight,
                )
                .clip(RoundedCornerShape(50))
                // toggleable (not clickable + selected semantics): TalkBack
                // derives the checked state from ToggleableState, which
                // only toggleable/selectable publish — a bare `selected`
                // property announces "not checked" in both states.
                .toggleable(
                    value = selected,
                    onValueChange = { onClick() },
                    enabled = enabled,
                    role = Role.Checkbox,
                ),
        ) {
            Surface(
                // Disabled loses the selected ink-fill (and its text contrast
                // treatment): a disabled selected chip must not read as a
                // selected enabled one.
                color = if (selected && enabled) SurfaceColor.ON_BACKGROUND else SurfaceColor.SURFACE_VARIANT,
                shape = com.template.uikit.theme.ShapeToken.FULL,
                bordered = !(selected && enabled),
            ) {
                Text(
                    text = label,
                    role = TextRole.LABEL_MEDIUM,
                    color = when {
                        selected && enabled -> TextColor.INVERSE_ON_SURFACE
                        enabled -> TextColor.ON_SURFACE
                        else -> TextColor.ON_SURFACE_VARIANT
                    },
                    modifier = Modifier.padding(horizontal = Theme.spacing.lg, vertical = Theme.spacing.chipVertical),
                )
            }
        }
    } else {
        MaterialFilterChip(
            selected = selected,
            onClick = onClick,
            label = { Text(text = label, role = TextRole.LABEL_MEDIUM) },
            modifier = modifier,
            shape = ShapeToken.FULL.resolve(),
            enabled = enabled,
            leadingIcon = leadingIcon,
            colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
                containerColor = chipColors.surfaceVariant,
                labelColor = chipColors.onSurface,
                iconColor = chipColors.onSurfaceVariant,
                selectedContainerColor = chipColors.onBackground,
                selectedLabelColor = chipColors.inverseOnSurface,
                selectedLeadingIconColor = chipColors.inverseOnSurface,
            ),
            border = androidx.compose.material3.FilterChipDefaults.filterChipBorder(
                enabled = enabled,
                selected = selected,
                borderWidth = Theme.spacing.hairline,
                selectedBorderWidth = Theme.spacing.hairline,
                borderColor = chipColors.outlineVariant,
                selectedBorderColor = chipColors.onBackground,
            ),
        )
    }
}

/**
 * Input chip for entered tokens/addresses. [avatarIcon] renders as the
 * leading avatar; [trailingIcon] (often a dismiss glyph, whose
 * description the caller localises) renders at the end.
 */
@Composable
fun InputChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    avatarIcon: Icons? = null,
    trailingIcon: Icons? = null,
    trailingIconContentDescription: String? = null,
    // When set, the trailing glyph becomes its own button (e.g. token
    // removal) instead of a decorative slot inside the chip-wide click —
    // previously tapping the dismiss glyph fired the chip's onClick.
    trailingIconOnClick: (() -> Unit)? = null,
) {
    MaterialInputChip(
        label = { Text(text = label, role = TextRole.LABEL_MEDIUM) },
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        shape = ShapeToken.FULL.resolve(),
        enabled = enabled,
        avatar = avatarIcon?.let { glyph ->
            { Icon(icon = glyph, contentDescription = null) }
        },
        trailingIcon = trailingIcon?.let { glyph ->
            if (trailingIconOnClick != null) {
                {
                    IconButton(
                        onClick = trailingIconOnClick,
                        icon = glyph,
                        contentDescription = trailingIconContentDescription
                            ?.takeIf { it.isNotBlank() }
                            ?: stringResource(com.template.uikit.R.string.uikit_chip_action),
                        enabled = enabled,
                        modifier = Modifier.size(Theme.spacing.tileSm),
                    )
                }
            } else {
                { Icon(icon = glyph, contentDescription = trailingIconContentDescription) }
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun ChipPreview() {
    Theme {
        var selected by remember { mutableStateOf(true) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Theme.spacing.md),
            verticalArrangement = Arrangement.spacedBy(Theme.spacing.sm),
        ) {
            AssistChip(label = "Add to calendar", onClick = {}, icon = Icons.Calendar)
            SuggestionChip(label = "Sounds great", onClick = {})
            FilterChip(label = "Photos", selected = selected, onClick = { selected = !selected })
            InputChip(
                label = "jetpack@compose.dev",
                selected = true,
                onClick = {},
                avatarIcon = Icons.Person,
                trailingIcon = Icons.Close,
                trailingIconContentDescription = "Remove",
            )
        }
    }
}
