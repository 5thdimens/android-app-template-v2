package com.template.uikit.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button as MaterialButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExtendedFloatingActionButton as MaterialExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton as MaterialFloatingActionButton
import androidx.compose.material3.LargeFloatingActionButton
import androidx.compose.material3.MultiChoiceSegmentedButtonRow
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Icons
import com.template.uikit.theme.ShapeToken
import com.template.uikit.theme.Theme
import com.template.uikit.theme.resolve

/**
 * MaterialButton intent. `DESTRUCTIVE` is the ONLY way to get an error-coloured
 * button — fixes/audits for destructive actions grep this one enum.
 */
enum class ButtonVariant {
    PRIMARY, FILLED_TONAL, OUTLINED, TEXT, DESTRUCTIVE,
    /** Neutral grey fill (Breeze "Save Draft" style: surface-2, ink label). */
    SURFACE,
}

/**
 * Design-system button. Default label style is `LABEL_LARGE` (Material
 * button-provided); the optional leading icon uses the Material button
 * icon size so glyphs align with the label.
 */
@Composable
fun Button(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    variant: ButtonVariant = ButtonVariant.PRIMARY,
    icon: Icons? = null,
    iconContentDescription: String? = null,
    // Breeze primary actions are 48dp pills; compact toolbar actions
    // (e.g. "New Survey") drop to 36dp with a label-medium role.
    minHeight: Dp = Theme.spacing.fieldHeight,
    iconSize: Dp = Theme.spacing.iconSm,
    labelRole: TextRole = TextRole.LABEL_LARGE,
    maxLines: Int = Int.MAX_VALUE,
    overflow: androidx.compose.ui.text.style.TextOverflow = androidx.compose.ui.text.style.TextOverflow.Clip,
    contentPadding: androidx.compose.foundation.layout.PaddingValues =
        ButtonDefaults.ContentPadding,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        variant = variant,
        minHeight = minHeight,
        contentPadding = contentPadding,
    ) {
        if (icon != null) {
            Icon(
                icon = icon,
                contentDescription = iconContentDescription,
                modifier = Modifier
                    .padding(end = ButtonDefaults.IconSpacing)
                    .size(iconSize),
            )
        }
        Text(text = text, role = labelRole, maxLines = maxLines, overflow = overflow)
    }
}

/** Slot overload for buttons whose content is not a plain label. */
@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    variant: ButtonVariant = ButtonVariant.PRIMARY,
    minHeight: Dp = Theme.spacing.fieldHeight,
    contentPadding: androidx.compose.foundation.layout.PaddingValues =
        ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val sized = modifier.defaultMinSize(minHeight = minHeight)
    when (variant) {
        // Breeze controls are pill-shaped (9999px) — every variant, incl.
        // destructive, resolves to the FULL stadium here (tier-3 token).
        ButtonVariant.PRIMARY -> MaterialButton(
            onClick = onClick,
            modifier = sized,
            enabled = enabled,
            shape = ShapeToken.FULL.resolve(),
            contentPadding = contentPadding,
            content = content,
        )

        ButtonVariant.FILLED_TONAL -> FilledTonalButton(
            onClick = onClick,
            modifier = sized,
            enabled = enabled,
            shape = ShapeToken.FULL.resolve(),
            contentPadding = contentPadding,
            content = content,
        )

        ButtonVariant.OUTLINED -> OutlinedButton(
            onClick = onClick,
            modifier = sized,
            enabled = enabled,
            shape = ShapeToken.FULL.resolve(),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = Theme.colors.surface,
                contentColor = Theme.colors.onSurface,
            ),
            border = BorderStroke(1.dp, Theme.colors.outline),
            contentPadding = contentPadding,
            content = content,
        )

        ButtonVariant.TEXT -> TextButton(
            onClick = onClick,
            modifier = sized,
            enabled = enabled,
            shape = ShapeToken.FULL.resolve(),
            contentPadding = contentPadding,
            content = content,
        )

        ButtonVariant.SURFACE -> MaterialButton(
            onClick = onClick,
            modifier = sized,
            enabled = enabled,
            shape = ShapeToken.FULL.resolve(),
            colors = ButtonDefaults.buttonColors(
                containerColor = Theme.colors.surfaceVariant,
                contentColor = Theme.colors.onSurface,
            ),
            // Stitch "Save Draft": surface-2 fill with a line-2 hairline.
            border = BorderStroke(1.dp, Theme.colors.outlineVariant),
            contentPadding = contentPadding,
            content = content,
        )

        ButtonVariant.DESTRUCTIVE -> MaterialButton(
            onClick = onClick,
            modifier = sized,
            enabled = enabled,
            shape = ShapeToken.FULL.resolve(),
            colors = ButtonDefaults.buttonColors(
                containerColor = Theme.colors.error,
                contentColor = Theme.colors.onError,
            ),
            contentPadding = contentPadding,
            content = content,
        )
    }
}

enum class FabSize { SMALL, DEFAULT, LARGE }

enum class FabColor {
    PRIMARY_CONTAINER, SECONDARY_CONTAINER, TERTIARY_CONTAINER, SURFACE,
}

/**
 * Floating action button (icon-only). Material FABs expose no `enabled`
 * parameter, so this wrapper owns the disabled state: the click is
 * guarded, colors drop to the M3 disabled FAB pair (onSurface 12% / 38%),
 * and `disabled()` semantics are published.
 */
@Composable
fun FloatingActionButton(
    onClick: () -> Unit,
    icon: Icons,
    contentDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: FabSize = FabSize.DEFAULT,
    color: FabColor = FabColor.PRIMARY_CONTAINER,
) {
    val (fabContainer, fabContent) = fabColors(color, enabled)
    val fabModifier = if (enabled) modifier else modifier.semantics { disabled() }
    val fabOnClick: () -> Unit = { if (enabled) onClick() }
    val container = fabContainer
    val contentColor = fabContent
    val iconContent: @Composable () -> Unit = { Icon(icon, contentDescription) }
    when (size) {
        FabSize.SMALL -> SmallFloatingActionButton(
            onClick = fabOnClick,
            modifier = fabModifier,
            containerColor = container,
            contentColor = contentColor,
            content = iconContent,
        )

        FabSize.DEFAULT -> MaterialFloatingActionButton(
            onClick = fabOnClick,
            modifier = fabModifier,
            containerColor = container,
            contentColor = contentColor,
            content = iconContent,
        )

        FabSize.LARGE -> LargeFloatingActionButton(
            onClick = fabOnClick,
            modifier = fabModifier,
            containerColor = container,
            contentColor = contentColor,
            content = iconContent,
        )
    }
}

/** Resolves a [FabColor] to its container/content pair, honoring [enabled]. */
@Composable
private fun fabColors(color: FabColor, enabled: Boolean): Pair<androidx.compose.ui.graphics.Color, androidx.compose.ui.graphics.Color> {
    if (!enabled) {
        return Theme.colors.onSurface.copy(alpha = 0.12f) to
            Theme.colors.onSurface.copy(alpha = 0.38f)
    }
    return when (color) {
        FabColor.PRIMARY_CONTAINER ->
            Theme.colors.primaryContainer to Theme.colors.onPrimaryContainer

        FabColor.SECONDARY_CONTAINER ->
            Theme.colors.secondaryContainer to Theme.colors.onSecondaryContainer

        FabColor.TERTIARY_CONTAINER ->
            Theme.colors.tertiaryContainer to Theme.colors.onTertiaryContainer

        FabColor.SURFACE ->
            Theme.colors.surfaceContainerHigh to Theme.colors.primary
    }
}

/** Extended (labelled) floating action button. Disabled handling as [FloatingActionButton]. */
@Composable
fun ExtendedFloatingActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: Icons? = null,
    iconContentDescription: String? = null,
    color: FabColor = FabColor.PRIMARY_CONTAINER,
) {
    val (container, contentColor) = fabColors(color, enabled)
    MaterialExtendedFloatingActionButton(
        onClick = { if (enabled) onClick() },
        modifier = if (enabled) modifier else modifier.semantics { disabled() },
        shape = ShapeToken.FULL.resolve(),
        containerColor = container,
        contentColor = contentColor,
    ) {
        if (icon != null) {
            Icon(
                icon = icon,
                contentDescription = iconContentDescription,
                modifier = Modifier.padding(end = ButtonDefaults.IconSpacing),
            )
        }
        Text(text = text, role = TextRole.LABEL_LARGE)
    }
}

/** Single-choice segmented buttons; [selectedIndex] = -1 selects nothing. */
@Composable
fun SegmentedButtons(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    SingleChoiceSegmentedButtonRow(modifier = modifier) {
        options.forEachIndexed { index, label ->
            SegmentedButton(
                selected = index == selectedIndex,
                onClick = { onSelect(index) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                enabled = enabled,
                label = { Text(text = label, role = TextRole.LABEL_LARGE) },
            )
        }
    }
}

/** Multi-choice segmented buttons driven by a selected-index set. */
@Composable
fun MultiChoiceSegmentedButtons(
    options: List<String>,
    selectedIndices: Set<Int>,
    onToggle: (index: Int, selected: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    MultiChoiceSegmentedButtonRow(modifier = modifier) {
        options.forEachIndexed { index, label ->
            SegmentedButton(
                checked = index in selectedIndices,
                onCheckedChange = { checked -> onToggle(index, checked) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                enabled = enabled,
                label = { Text(text = label, role = TextRole.LABEL_LARGE) },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ButtonPreview() {
    Theme {
        androidx.compose.foundation.layout.Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Theme.spacing.md),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Theme.spacing.sm),
        ) {
            Button(text = "Primary", onClick = {}, icon = Icons.Add)
            Button(text = "Destructive", onClick = {}, variant = ButtonVariant.DESTRUCTIVE)
            Button(text = "Outlined", onClick = {}, variant = ButtonVariant.OUTLINED)
            Button(text = "Text", onClick = {}, variant = ButtonVariant.TEXT)
            SegmentedButtons(
                options = listOf("Day", "Week", "Month"),
                selectedIndex = 1,
                onSelect = {},
            )
        }
    }
}
