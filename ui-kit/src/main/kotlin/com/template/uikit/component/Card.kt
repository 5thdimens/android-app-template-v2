package com.template.uikit.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge as MaterialBadge
import androidx.compose.material3.BadgedBox as MaterialBadgedBox
import androidx.compose.material3.Card as MaterialCard
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem as MaterialListItem
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface as MaterialSurface
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Icons
import com.template.uikit.theme.ShapeToken
import com.template.uikit.theme.Theme
import com.template.uikit.theme.resolve

enum class CardVariant { FILLED, ELEVATED, OUTLINED }

/**
 * Design-system card. Clickable cards: pass [onClick] (Material ripple +
 * button semantics) and optionally [onClickLabel] for screen readers —
 * when a label is supplied the card uses a foundation `clickable` so the
 * spoken label is honoured exactly as before this library existed.
 *
 * [enabled] is honored on **every** path: clickable cards get Material /
 * foundation disabled behavior, and a non-clickable card dims to the
 * standard disabled container/content colors with `disabled()` semantics
 * (it has no actions to block — the dim is the whole state).
 */
@Composable
fun Card(
    modifier: Modifier = Modifier,
    variant: CardVariant = CardVariant.FILLED,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    enabled: Boolean = true,
    shape: ShapeToken = ShapeToken.MEDIUM,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cardModifier = when {
        onClick != null && onClickLabel != null ->
            // Clip before clickable so the foundation ripple stays inside
            // the card shape (the Material clickable overload clips itself;
            // this path previously let the ripple bleed square corners).
            modifier
                .clip(shape.resolve())
                // Role.Button for parity with the Material clickable path
                // (probed: the foundation path published no role at all).
                .clickable(enabled = enabled, onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
        !enabled && onClick == null -> modifier.semantics { disabled() }
        else -> modifier
    }
    val clickable = onClick != null && onClickLabel == null
    // Breeze cards: white surface, faintest hairline (line-2), 1dp shadow —
    // pinned here so every screen card matches the stitch spec exactly.
    // Disabled: M3 disabled container/content (onSurface 12% / 38%) on
    // every path — the foundation/non-clickable branches have no Material
    // disabled state of their own, so the switch happens here.
    val disabledContainer = Theme.colors.onSurface.copy(alpha = 0.12f)
    val disabledContent = Theme.colors.onSurface.copy(alpha = 0.38f)
    val colors = androidx.compose.material3.CardDefaults.cardColors(
        containerColor = if (enabled) Theme.colors.surface else disabledContainer,
        contentColor = if (enabled) Theme.colors.onSurface else disabledContent,
        disabledContainerColor = disabledContainer,
        disabledContentColor = disabledContent,
    )
    val border = BorderStroke(
        1.dp,
        if (enabled) Theme.colors.outlineVariant else disabledContainer,
    )
    when (variant) {
        CardVariant.FILLED -> if (clickable) {
            MaterialCard(
                onClick = onClick,
                modifier = cardModifier,
                enabled = enabled,
                shape = shape.resolve(),
                colors = colors,
                content = content,
            )
        } else {
            // Non-clickable: [colors] above already carry the disabled
            // container/content when `enabled` is false.
            MaterialCard(
                modifier = cardModifier,
                shape = shape.resolve(),
                colors = colors,
                content = content,
            )
        }

        CardVariant.ELEVATED -> if (clickable) {
            ElevatedCard(
                onClick = onClick,
                modifier = cardModifier,
                enabled = enabled,
                shape = shape.resolve(),
                colors = colors,
                content = content,
            )
        } else {
            ElevatedCard(
                modifier = cardModifier,
                shape = shape.resolve(),
                colors = colors,
                content = content,
            )
        }

        CardVariant.OUTLINED -> if (clickable) {
            OutlinedCard(
                onClick = onClick,
                modifier = cardModifier,
                enabled = enabled,
                shape = shape.resolve(),
                colors = colors,
                border = border,
                elevation = androidx.compose.material3.CardDefaults.outlinedCardElevation(
                    defaultElevation = 1.dp,
                ),
                content = content,
            )
        } else {
            OutlinedCard(
                modifier = cardModifier,
                shape = shape.resolve(),
                colors = colors,
                border = border,
                elevation = androidx.compose.material3.CardDefaults.outlinedCardElevation(
                    defaultElevation = 1.dp,
                ),
                content = content,
            )
        }
    }
}

/** MaterialSurface colour intent with its paired content colour resolved here. */
enum class SurfaceColor {
    SURFACE, SURFACE_VARIANT, SURFACE_CONTAINER, SURFACE_CONTAINER_HIGH,
    PRIMARY, PRIMARY_CONTAINER, SECONDARY_CONTAINER, TERTIARY_CONTAINER,
    ERROR_CONTAINER, SUCCESS_CONTAINER, WARNING_CONTAINER, INVERSE_SURFACE, ON_BACKGROUND,
}

/** Tonal surface container (scrim banners, menus, sheets' inner surfaces). */
@Composable
fun Surface(
    modifier: Modifier = Modifier,
    color: SurfaceColor = SurfaceColor.SURFACE,
    shape: ShapeToken = ShapeToken.MEDIUM,
    bordered: Boolean = false,
    // Drop shadow for floating cards (Stitch dialog/snackbar `shadow-lg`);
    // 0dp keeps the flat tonal treatment everywhere else.
    shadowElevation: androidx.compose.ui.unit.Dp = androidx.compose.ui.unit.Dp.Unspecified,
    content: @Composable () -> Unit,
) {
    val (container, contentColor) = when (color) {
        SurfaceColor.SURFACE ->
            Theme.colors.surface to Theme.colors.onSurface

        SurfaceColor.SURFACE_VARIANT ->
            Theme.colors.surfaceVariant to Theme.colors.onSurfaceVariant

        SurfaceColor.SURFACE_CONTAINER ->
            Theme.colors.surfaceContainer to Theme.colors.onSurface

        SurfaceColor.SURFACE_CONTAINER_HIGH ->
            Theme.colors.surfaceContainerHigh to Theme.colors.onSurface

        SurfaceColor.PRIMARY ->
            Theme.colors.primary to Theme.colors.onPrimary

        SurfaceColor.PRIMARY_CONTAINER ->
            Theme.colors.primaryContainer to Theme.colors.onPrimaryContainer

        SurfaceColor.SECONDARY_CONTAINER ->
            Theme.colors.secondaryContainer to Theme.colors.onSecondaryContainer

        SurfaceColor.TERTIARY_CONTAINER ->
            Theme.colors.tertiaryContainer to Theme.colors.onTertiaryContainer

        SurfaceColor.ERROR_CONTAINER ->
            Theme.colors.errorContainer to Theme.colors.onErrorContainer

        SurfaceColor.SUCCESS_CONTAINER ->
            Theme.statusColors.successContainer to Theme.statusColors.onSuccessContainer

        SurfaceColor.WARNING_CONTAINER ->
            Theme.statusColors.warningContainer to Theme.statusColors.onWarningContainer

        SurfaceColor.INVERSE_SURFACE ->
            Theme.colors.inverseSurface to Theme.colors.inverseOnSurface

        SurfaceColor.ON_BACKGROUND ->
            Theme.colors.onBackground to Theme.colors.inverseOnSurface
    }
    MaterialSurface(
        modifier = modifier,
        shape = shape.resolve(),
        color = container,
        contentColor = contentColor,
        border = if (bordered) BorderStroke(1.dp, Theme.colors.outlineVariant) else null,
        shadowElevation = if (shadowElevation == androidx.compose.ui.unit.Dp.Unspecified) {
            Theme.spacing.none
        } else {
            shadowElevation
        },
        tonalElevation = Theme.spacing.none,
        content = content,
    )
}

enum class DividerOrientation { HORIZONTAL, VERTICAL }

/** Hairline divider; thickness/colour are component tokens owned here. */
@Composable
fun Divider(
    modifier: Modifier = Modifier,
    orientation: DividerOrientation = DividerOrientation.HORIZONTAL,
) {
    when (orientation) {
        DividerOrientation.HORIZONTAL -> HorizontalDivider(
            modifier = modifier,
            color = Theme.colors.outlineVariant,
        )

        DividerOrientation.VERTICAL -> VerticalDivider(
            modifier = modifier,
            color = Theme.colors.outlineVariant,
        )
    }
}

/**
 * MaterialBadge over content. [text] = null renders the dot form; a short count /
 * label renders the pill form. Pair with [BadgedBox] for the usual case.
 */
@Composable
fun Badge(
    modifier: Modifier = Modifier,
    text: String? = null,
) {
    MaterialBadge(modifier = modifier) {
        if (text != null) {
            Text(text = text, role = TextRole.LABEL_SMALL)
        }
    }
}

/** Wraps [content] with an [Badge] anchored top-end (badge text may be null = dot). */
@Composable
fun BadgedBox(
    badgeText: String?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    MaterialBadgedBox(
        modifier = modifier,
        badge = { Badge(text = badgeText) },
        content = { content() },
    )
}

/**
 * Two/three-line list row. Text slots use ambient `MaterialListItem` styles
 * (`role = null`) so the row's internal hierarchy stays Material-correct.
 */
@Composable
fun ListItem(
    headline: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    supporting: String? = null,
    overline: String? = null,
    leadingIcon: Icons? = null,
    trailingText: String? = null,
) {
    // MaterialListItem has no enabled/dimmed variant of its own; a disabled
    // row dims via the ambient content color (all slots use role=null /
    // IconTint.DEFAULT, i.e. ambient) plus disabled() semantics.
    val ambientContent = LocalContentColor.current
    val itemModifier = if (enabled) {
        modifier
    } else {
        modifier.semantics { disabled() }
    }
    CompositionLocalProvider(
        LocalContentColor provides
            if (enabled) ambientContent else Theme.colors.onSurfaceVariant,
    ) {
        MaterialListItem(
            modifier = itemModifier,
            supportingContent = supporting?.let { text -> { Text(text = text, role = null) } },
            overlineContent = overline?.let { text -> { Text(text = text, role = null) } },
            leadingContent = leadingIcon?.let { glyph ->
                { Icon(icon = glyph, contentDescription = null) }
            },
            trailingContent = trailingText?.let { text -> { Text(text = text, role = null) } },
        ) {
            Text(text = headline, role = null)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun CardPreview() {
    Theme {
        androidx.compose.foundation.layout.Column(
            modifier = Modifier.padding(Theme.spacing.md),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Theme.spacing.sm),
        ) {
            Card(modifier = Modifier.fillMaxWidth().aspectRatio(2f)) {
                Text(
                    text = "Filled card",
                    modifier = Modifier
                        .padding(Theme.spacing.md)
                        .align(Alignment.CenterHorizontally),
                    role = TextRole.TITLE_MEDIUM,
                )
            }
            Surface(
                color = SurfaceColor.ERROR_CONTAINER,
                shape = ShapeToken.SMALL,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Error container surface",
                    modifier = Modifier.padding(Theme.spacing.md),
                    color = TextColor.ON_ERROR_CONTAINER,
                )
            }
            Divider()
            ListItem(
                headline = "Headline",
                supporting = "Supporting text",
                leadingIcon = Icons.Person,
                trailingText = "Now",
            )
            RowScopePreview()
        }
    }
}

@Composable
private fun RowScopePreview() {
    androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
        BadgedBox(badgeText = "3") {
            Icon(Icons.Notifications, contentDescription = "Notifications")
        }
        Badge(text = "New")
    }
}
