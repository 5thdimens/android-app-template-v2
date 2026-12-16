package com.template.uikit.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon as MaterialIcon
import androidx.compose.material3.IconButton as MaterialIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme

/**
 * MaterialIcon tint intent — `DEFAULT` preserves the ambient content
 * colour. It resolves to [LocalContentColor] explicitly rather than
 * `Color.Unspecified`: with an unspecified tint the material vector's own
 * black path fill shows through (icons inside primary/destructive
 * buttons rendered black-on-coral/red on device), while the ambient
 * colour is what button/slot content colours intend.
 */
enum class IconTint {
    DEFAULT, PRIMARY, ON_PRIMARY, ON_SURFACE, ON_SURFACE_VARIANT, ERROR, ON_ERROR_CONTAINER,
    SECONDARY, TERTIARY, WARNING, SUCCESS, ON_SUCCESS_CONTAINER, ON_WARNING_CONTAINER,
    ON_PRIMARY_CONTAINER, ON_SECONDARY_CONTAINER, ON_TERTIARY_CONTAINER, ON_SUCCESS, ON_WARNING,
}

@Composable
internal fun IconTint.resolve(): Color = when (this) {
    IconTint.DEFAULT -> LocalContentColor.current
    IconTint.PRIMARY -> Theme.colors.primary
    IconTint.ON_PRIMARY -> Theme.colors.onPrimary
    IconTint.ON_SURFACE -> Theme.colors.onSurface
    IconTint.ON_SURFACE_VARIANT -> Theme.colors.onSurfaceVariant
    IconTint.ERROR -> Theme.colors.error
    IconTint.ON_ERROR_CONTAINER -> Theme.colors.onErrorContainer
    IconTint.SECONDARY -> Theme.colors.secondary
    IconTint.TERTIARY -> Theme.colors.tertiary
    IconTint.WARNING -> Theme.statusColors.warning
    IconTint.SUCCESS -> Theme.statusColors.success
    IconTint.ON_SUCCESS_CONTAINER -> Theme.statusColors.onSuccessContainer
    IconTint.ON_WARNING_CONTAINER -> Theme.statusColors.onWarningContainer
    IconTint.ON_PRIMARY_CONTAINER -> Theme.colors.onPrimaryContainer
    IconTint.ON_SECONDARY_CONTAINER -> Theme.colors.onSecondaryContainer
    IconTint.ON_TERTIARY_CONTAINER -> Theme.colors.onTertiaryContainer
    IconTint.ON_SUCCESS -> Theme.statusColors.onSuccess
    IconTint.ON_WARNING -> Theme.statusColors.onWarning
}

/** Design-system icon. Features pass an [Icons] token + localised description. */
@Composable
fun Icon(
    icon: Icons,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: IconTint = IconTint.DEFAULT,
) {
    MaterialIcon(
        imageVector = icon.imageVector,
        contentDescription = contentDescription,
        modifier = modifier,
        tint = tint.resolve(),
    )
}

enum class IconButtonVariant {
    STANDARD, FILLED, FILLED_TONAL, OUTLINED,
    /** Neutral surface-2 disc (Breeze top-bar/action circles: grey fill, ink glyph). */
    SURFACE,
}

/** MaterialIcon button with design-system variants; minimum touch target inherited from Material3. */
@Composable
fun IconButton(
    onClick: () -> Unit,
    icon: Icons,
    contentDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    variant: IconButtonVariant = IconButtonVariant.STANDARD,
) {
    val content: @Composable () -> Unit = { Icon(icon, contentDescription) }
    when (variant) {
        IconButtonVariant.STANDARD -> MaterialIconButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
        ) { content() }

        IconButtonVariant.FILLED -> FilledIconButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            colors = IconButtonDefaults.filledIconButtonColors(),
        ) { content() }

        IconButtonVariant.FILLED_TONAL -> FilledTonalIconButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            colors = IconButtonDefaults.filledTonalIconButtonColors(),
        ) { content() }

        IconButtonVariant.SURFACE -> CircleIconButton(
            onClick = onClick,
            icon = icon,
            contentDescription = contentDescription,
            modifier = modifier,
            enabled = enabled,
        )

        IconButtonVariant.OUTLINED -> OutlinedIconButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            colors = IconButtonDefaults.outlinedIconButtonColors(),
        ) { content() }
    }
}

/**
 * Breeze top-bar / row-action disc: 40dp surface-2 circle with a line-2
 * hairline and a 20dp glyph, inside a 48dp touch target (the stitch app-bar
 * search/alerts and detail edit/share/delete affordances).
 */
@Composable
fun CircleIconButton(
    onClick: () -> Unit,
    icon: Icons,
    contentDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    testTag: String? = null,
) {
    val spacing = Theme.spacing
    var chain = modifier
        .size(spacing.fieldHeight)
        .clip(CircleShape)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    if (testTag != null) chain = chain.testTag(testTag)
    Box(contentAlignment = Alignment.Center, modifier = chain) {
        Surface(
            color = SurfaceColor.SURFACE_VARIANT,
            shape = com.template.uikit.theme.ShapeToken.FULL,
            bordered = true,
            modifier = Modifier.size(spacing.tileMd),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    icon = icon,
                    contentDescription = contentDescription,
                    // Disabled disc keeps its fill (the caller may need the
                    // affordance visible in layout) but the glyph drops to
                    // the muted ink so the state reads at a glance — the
                    // Material variants dim their glyphs the same way.
                    tint = if (enabled) IconTint.ON_SURFACE else IconTint.ON_SURFACE_VARIANT,
                    modifier = Modifier.size(spacing.iconMd),
                )
            }
        }
    }
}

/**
 * Standard toolbar back affordance. Centralised so the back glyph, RTL
 * mirroring (Material `MaterialIcon` handles it for ArrowBack) and disabled state
 * behave identically on every screen.
 */
@Composable
fun BackButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    IconButton(
        onClick = onClick,
        icon = Icons.Back,
        contentDescription = contentDescription,
        modifier = modifier,
        enabled = enabled,
    )
}

@Preview(showBackground = true)
@Composable
private fun IconPreview() {
    Theme {
        androidx.compose.foundation.layout.Row {
            Icon(Icons.Favorite, contentDescription = "Favourite", tint = IconTint.ERROR)
            IconButton(onClick = {}, icon = Icons.Settings, contentDescription = "Settings")
            BackButton(onClick = {}, contentDescription = "Back")
        }
    }
}
