package com.template.uikit.component

import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.template.uikit.theme.Theme

/** Type role token — features pick a role, never a raw `TextStyle`. */
enum class TextRole {
    DISPLAY_LARGE, DISPLAY_MEDIUM, DISPLAY_SMALL,
    HEADLINE_LARGE, HEADLINE_MEDIUM, HEADLINE_SMALL,
    TITLE_LARGE, TITLE_MEDIUM, TITLE_SMALL,
    BODY_LARGE, BODY_MEDIUM, BODY_SMALL,
    LABEL_LARGE, LABEL_MEDIUM, LABEL_SMALL,
}

@Composable
internal fun TextRole.toTextStyle() = when (this) {
    TextRole.DISPLAY_LARGE -> Theme.typography.displayLarge
    TextRole.DISPLAY_MEDIUM -> Theme.typography.displayMedium
    TextRole.DISPLAY_SMALL -> Theme.typography.displaySmall
    TextRole.HEADLINE_LARGE -> Theme.typography.headlineLarge
    TextRole.HEADLINE_MEDIUM -> Theme.typography.headlineMedium
    TextRole.HEADLINE_SMALL -> Theme.typography.headlineSmall
    TextRole.TITLE_LARGE -> Theme.typography.titleLarge
    TextRole.TITLE_MEDIUM -> Theme.typography.titleMedium
    TextRole.TITLE_SMALL -> Theme.typography.titleSmall
    TextRole.BODY_LARGE -> Theme.typography.bodyLarge
    TextRole.BODY_MEDIUM -> Theme.typography.bodyMedium
    TextRole.BODY_SMALL -> Theme.typography.bodySmall
    TextRole.LABEL_LARGE -> Theme.typography.labelLarge
    TextRole.LABEL_MEDIUM -> Theme.typography.labelMedium
    TextRole.LABEL_SMALL -> Theme.typography.labelSmall
}

/** Colour intent token — resolved against the theme here, never in features. */
enum class TextColor {
    DEFAULT, PRIMARY, ON_PRIMARY, ON_SURFACE, ON_SURFACE_VARIANT,
    ERROR, ON_ERROR, ON_ERROR_CONTAINER, SECONDARY, TERTIARY,
    // Breeze status text (success/warning have no M3 role — Theme.statusColors).
    SUCCESS, WARNING, ON_SUCCESS_CONTAINER, ON_WARNING_CONTAINER,
    // Soft-container foregrounds (status pills, tiles, forgot-password link).
    ON_SUCCESS, ON_WARNING, ON_PRIMARY_CONTAINER, ON_SECONDARY_CONTAINER, ON_TERTIARY_CONTAINER,
    INVERSE_ON_SURFACE,
    // Tertiary ink (field placeholders per the Stitch Field Inputs spec).
    INK3,
}

@Composable
internal fun TextColor.resolve(): Color = when (this) {
    TextColor.DEFAULT -> Color.Unspecified
    TextColor.PRIMARY -> Theme.colors.primary
    TextColor.ON_PRIMARY -> Theme.colors.onPrimary
    TextColor.ON_SURFACE -> Theme.colors.onSurface
    TextColor.ON_SURFACE_VARIANT -> Theme.colors.onSurfaceVariant
    TextColor.ERROR -> Theme.colors.error
    TextColor.ON_ERROR -> Theme.colors.onError
    TextColor.ON_ERROR_CONTAINER -> Theme.colors.onErrorContainer
    TextColor.SECONDARY -> Theme.colors.secondary
    TextColor.TERTIARY -> Theme.colors.tertiary
    TextColor.SUCCESS -> Theme.statusColors.success
    TextColor.WARNING -> Theme.statusColors.warning
    TextColor.ON_SUCCESS_CONTAINER -> Theme.statusColors.onSuccessContainer
    TextColor.ON_WARNING_CONTAINER -> Theme.statusColors.onWarningContainer
    TextColor.ON_SUCCESS -> Theme.statusColors.onSuccess
    TextColor.ON_WARNING -> Theme.statusColors.onWarning
    TextColor.ON_PRIMARY_CONTAINER -> Theme.colors.onPrimaryContainer
    TextColor.ON_SECONDARY_CONTAINER -> Theme.colors.onSecondaryContainer
    TextColor.ON_TERTIARY_CONTAINER -> Theme.colors.onTertiaryContainer
    TextColor.INVERSE_ON_SURFACE -> Theme.colors.inverseOnSurface
    TextColor.INK3 -> Theme.statusColors.ink3
}

/**
 * Design-system text. [role] = null preserves the ambient text style (used
 * inside Material containers such as `ListItem`/`AlertDialog` slots that
 * already provide the correct style); otherwise the role token wins.
 * [color] = `DEFAULT` likewise preserves the ambient content colour.
 */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    role: TextRole? = TextRole.BODY_MEDIUM,
    color: TextColor = TextColor.DEFAULT,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    // Numeric telemetry (counts, timestamps, attribute values) sets in
    // tabular figures per the stitch screens; species names set italic.
    tabularNums: Boolean = false,
    italic: Boolean = false,
    onTextLayout: ((androidx.compose.ui.text.TextLayoutResult) -> Unit)? = null,
) {
    val base = role?.toTextStyle() ?: androidx.compose.material3.LocalTextStyle.current
    MaterialText(
        text = text,
        modifier = modifier,
        color = color.resolve(),
        style = base.copy(
            fontFeatureSettings = if (tabularNums) "tnum" else base.fontFeatureSettings,
            fontStyle = if (italic) androidx.compose.ui.text.font.FontStyle.Italic else base.fontStyle,
        ),
        textAlign = textAlign,
        // Material/BasicText requires maxLines >= 1 (IAE otherwise):
        // sanitize at the funnel so no caller can crash every screen
        // that renders a copy bound (e.g. ExpandableText collapsed=0).
        maxLines = maxLines.coerceAtLeast(1),
        overflow = overflow,
        onTextLayout = onTextLayout,
    )
}

/** [AnnotatedString] overload for styled spans; same token contract as the [String] one. */
@Composable
fun Text(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    role: TextRole? = TextRole.BODY_MEDIUM,
    color: TextColor = TextColor.DEFAULT,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    tabularNums: Boolean = false,
    italic: Boolean = false,
) {
    val base = role?.toTextStyle() ?: androidx.compose.material3.LocalTextStyle.current
    MaterialText(
        text = text,
        modifier = modifier,
        color = color.resolve(),
        style = base.copy(
            fontFeatureSettings = if (tabularNums) "tnum" else base.fontFeatureSettings,
            fontStyle = if (italic) androidx.compose.ui.text.font.FontStyle.Italic else base.fontStyle,
        ),
        textAlign = textAlign,
        maxLines = maxLines.coerceAtLeast(1),
        overflow = overflow,
    )
}

@Preview(showBackground = true)
@Composable
private fun TextPreview() {
    Theme {
        androidx.compose.foundation.layout.Column {
            Text("Title large", role = TextRole.TITLE_LARGE)
            Text("Body medium on surface variant", color = TextColor.ON_SURFACE_VARIANT)
            Text("Label small error", role = TextRole.LABEL_SMALL, color = TextColor.ERROR)
        }
    }
}
