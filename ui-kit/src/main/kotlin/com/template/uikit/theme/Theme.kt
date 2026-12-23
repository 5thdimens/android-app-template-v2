package com.template.uikit.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.template.uikit.R

/**
 * Breeze design system (Stitch project 9404398787114819956, "FieldSync
 * Mobile Data Collector"), extracted via Stitch MCP `list_design_systems`
 * (see the `breeze_spec.properties` fixture, the test-time source of
 * truth). **Stitch is the code of record for both modes**: the light
 * system (`assets/canvas_node_node_6348944191757511864`) and Breeze Dark
 * (`assets/canvas_node_node_8638609753771344532`) are applied verbatim.
 * The only derived values are the dark on-solid status colours noted at
 * [Palette.DarkSuccess] (Stitch's dark success/warning foreground equals
 * the colour itself, which is unusable as text on the solid fill).
 *
 * Theme switching: tokens are bundled per design system in an
 * [AppThemeDefinition] resolved through [AppThemes] by its string
 * registry key (the domain `ThemeId.name` convention); [Theme] takes
 * a definition and features never change when the brand swaps.
 * Adding a brand = one domain `ThemeId` entry + one
 * [appThemeDefinition] token sheet registered in `:app` (+ a Settings
 * and a Sign-In label string). No `:ui-kit` component changes.
 *
 * Three-tier tokens (blueprint §3.2):
 *  1. Reference palette below (raw Breeze values, verbatim hex).
 *  2. Semantic tokens = Material3 [ColorScheme] roles (all roles populated,
 *     so no component falls back to the default M3 baseline colours) —
 *     features reach them via [Theme.colors] / [Theme.typography] /
 *     [Theme.shapes] / [Theme.spacing] / [Theme.statusColors] /
 *     [Theme.motion], never raw hex, never a direct `MaterialTheme` import.
 *  3. Component overrides live next to each component in `:ui-kit`
 *     (e.g. pill shape on `Button`/`Chip`).
 */
internal object Palette {
    // Breeze primaries + soft tints (verbatim from DESIGN.md).
    val Primary = Color(0xFFF44C26)
    val OnPrimary = Color(0xFFFFFFFF)
    val PrimarySoft = Color(0xFFFFEEEA)
    val OnPrimarySoft = Color(0xFFC32C00)
    val Secondary = Color(0xFF2C86D0)
    // Stitch manifest foreground for secondary (dark ink on the blue).
    val OnSecondary = Color(0xFF191919)
    val SecondarySoft = Color(0xFFE6F2FF)
    val OnSecondarySoft = Color(0xFF0C5D99)
    val Tertiary = Color(0xFF00AE96)
    // Stitch manifest foreground for tertiary (dark grey on the teal).
    val OnTertiary = Color(0xFF333333)
    val TertiarySoft = Color(0xFFD2FBF1)
    val OnTertiarySoft = Color(0xFF00695A)

    // Breeze neutrals.
    val Background = Color(0xFFFFFFFF)
    val OnBackground = Color(0xFF181A1C)
    val Surface = Color(0xFFFFFFFF)
    val OnSurface = Color(0xFF181A1C)
    val Surface2 = Color(0xFFF3F5F7)
    val OnSurface2 = Color(0xFF181A1C)
    val Surface3 = Color(0xFFE8EAED)
    val Ink = Color(0xFF181A1C)
    val Ink2 = Color(0xFF66686D)
    val Ink3 = Color(0xFF97999C)
    val Line = Color(0xFFE2E4E7)
    val Line2 = Color(0xFFEEF0F2)
    val Inverse = Color(0xFF1C1E20)
    val OnInverse = Color(0xFFFFFFFF)
    val OnInverse2 = Color(0xFFAFB1B4)

    // Breeze semantic status (success/warning have no M3 role — see
    // [StatusColors]; danger maps to M3 error roles directly).
    val Success = Color(0xFF159A49)
    // Spec-verbatim dark on-colours (DESIGN.md `on-success`/`on-warning`):
    // dark text on these saturated hues out-contrasts white (~4.6:1 vs ~3.6:1).
    val OnSuccess = Color(0xFF1F1F1F)
    val SuccessSoft = Color(0xFFDAFBDF)
    val OnSuccessSoft = Color(0xFF0D5C2A) // derived: dark green text on SuccessSoft
    val Warning = Color(0xFFC97D00)
    val OnWarning = Color(0xFF282828)
    val WarningSoft = Color(0xFFFFEFD4)
    val OnWarningSoft = Color(0xFF7A4D00) // derived: dark amber text on WarningSoft
    val Danger = Color(0xFFD32F34)
    val OnDanger = Color(0xFFFFFFFF)
    val DangerSoft = Color(0xFFFFECEA)

    val White = Color(0xFFFFFFFF)
    val Black = Color(0xFF000000)

    // Breeze Dark ramp, verbatim from Stitch design system
    // `assets/canvas_node_node_8638609753771344532` ("Breeze Dark —
    // FieldSync Design System") via Stitch MCP `list_design_systems`.
    // Kept in the reference tier so every dark hex in the scheme below
    // is still a named token, never an inline literal.
    val DarkBackground = Color(0xFF101112)
    val DarkSurface = Color(0xFF1C1D1E)
    val DarkSurface2 = Color(0xFF252628)
    val DarkSurface3 = Color(0xFF313336)
    val DarkInk = Color(0xFFF5F6F8) // == DarkOnSurface
    val DarkOnSurface = Color(0xFFF5F6F8)
    val DarkInk2 = Color(0xFFA9ABAF) // == DarkOnSurface2
    val DarkOnSurface2 = Color(0xFFA9ABAF)
    val DarkInk3 = Color(0xFF7A7C80)
    val DarkLine = Color(0xFF313336)
    val DarkLine2 = Color(0xFF262729)
    val DarkPrimarySoft = Color(0xFF4A241B)
    val DarkOnPrimarySoft = Color(0xFFFFC9BB)
    val DarkSecondary = Color(0xFF6AB1F3)
    val DarkOnSecondary = Color(0xFF171819)
    val DarkSecondarySoft = Color(0xFF1B3248)
    val DarkOnSecondarySoft = Color(0xFFB8DCFF)
    val DarkTertiary = Color(0xFF4BCFB6)
    val DarkOnTertiary = Color(0xFF171819)
    val DarkTertiarySoft = Color(0xFF0C3930)
    val DarkOnTertiarySoft = Color(0xFF93EBD7)
    val DarkInverse = Color(0xFFE7E8EB)
    val DarkOnInverse = Color(0xFF171819)
    // Derived (see type KDoc): Stitch's dark success foreground is the
    // colour itself (#60CB7C), usable on the soft container but not as
    // text on the solid fill — solid-fill text uses the dark ink #171819,
    // and the bright value serves as on-success-container instead.
    val DarkSuccess = Color(0xFF60CB7C)
    val DarkOnSuccess = Color(0xFF171819) // derived dark ink on solid success
    val DarkSuccessSoft = Color(0xFF1D3723)
    val DarkWarning = Color(0xFFF5B34C)
    val DarkOnWarning = Color(0xFF171819) // derived dark ink on solid warning
    val DarkWarningSoft = Color(0xFF432E14)
    val DarkDanger = Color(0xFFF86F69)
    val DarkOnDanger = Color(0xFF171819)
    val DarkDangerSoft = Color(0xFF4A2321)
}

/**
 * Status colours that have no Material3 [ColorScheme] role (M3 has no
 * success/warning slots). Danger needs none: it is the error role.
 * Access via [Theme.statusColors]; never hex in features.
 */
data class StatusColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    // stitch1 extended neutrals beyond the M3 roles: tertiary ink for
    // placeholders, the faintest hairline, and the deepest neutral
    // fill (idle input/search fills). Required: a definition that
    // omits them must not silently inherit another brand's values.
    val ink3: Color,
    val line2: Color,
    val surface3: Color,
    // Alpha of the danger-soft fill behind an error field (Stitch Field
    // Inputs: 40% light / 30% dark). Defaulted so brand token sheets
    // written before this field stay source-compatible.
    val errorFieldFillAlpha: Float = 0.4f,
)

internal val LightStatusColors = StatusColors(
    success = Palette.Success,
    onSuccess = Palette.OnSuccess,
    successContainer = Palette.SuccessSoft,
    onSuccessContainer = Palette.OnSuccessSoft,
    warning = Palette.Warning,
    onWarning = Palette.OnWarning,
    warningContainer = Palette.WarningSoft,
    onWarningContainer = Palette.OnWarningSoft,
    ink3 = Palette.Ink3,
    line2 = Palette.Line2,
    surface3 = Palette.Surface3,
)

internal val DarkStatusColors = StatusColors(
    success = Palette.DarkSuccess,
    onSuccess = Palette.DarkOnSuccess,
    successContainer = Palette.DarkSuccessSoft,
    // Bright value on the soft container (Stitch dark foreground role).
    onSuccessContainer = Palette.DarkSuccess,
    warning = Palette.DarkWarning,
    onWarning = Palette.DarkOnWarning,
    warningContainer = Palette.DarkWarningSoft,
    onWarningContainer = Palette.DarkWarning,
    ink3 = Palette.DarkInk3,
    line2 = Palette.DarkLine2,
    surface3 = Palette.DarkSurface3,
    errorFieldFillAlpha = 0.3f,
)

internal val LocalStatusColors = staticCompositionLocalOf { LightStatusColors }

/**
 * Breeze motion durations (DESIGN.md `motion:` block), retained as plain
 * millisecond ints so they feed `animate*AsState`/`tween` directly.
 * `surfaceEnter` easing is cubic-bezier(0.2, 0, 0, 1) = M3 emphasized easing.
 */
data class Motion(
    val stateChangeMs: Int = 120,
    val surfaceEnterMs: Int = 220,
    val surfaceExitMs: Int = 150,
) {
    init {
        // Negative durations surface later as tween() IAEs deep inside
        // components (LoadingOverlay et al.): reject at the token seam.
        require(stateChangeMs >= 0 && surfaceEnterMs >= 0 && surfaceExitMs >= 0) {
            "Motion durations must be non-negative"
        }
    }
}

internal val LocalMotion = staticCompositionLocalOf { Motion() }

/**
 * Breeze spacing (`gutter-*` + `section` + `page-margin`, DESIGN.md).
 * Field names keep the template's `xs…xxl` vocabulary so existing call
 * sites compile; `xxl` (48dp) is a legacy extension beyond the Breeze
 * scale, retained for back-compat. New Breeze screens should prefer
 * [pageMargin]/[section] for shell rhythm.
 */
data class Spacing(
    val none: androidx.compose.ui.unit.Dp = 0.dp,
    val xs: androidx.compose.ui.unit.Dp = 4.dp,
    val sm: androidx.compose.ui.unit.Dp = 8.dp,
    val md: androidx.compose.ui.unit.Dp = 12.dp,
    val lg: androidx.compose.ui.unit.Dp = 16.dp,
    val xl: androidx.compose.ui.unit.Dp = 24.dp,
    val xxl: androidx.compose.ui.unit.Dp = 48.dp,
    val section: androidx.compose.ui.unit.Dp = 28.dp,
    val pageMargin: androidx.compose.ui.unit.Dp = 16.dp,
    // Fixed component dimensions from the stitch1 screens that the gutter
    // scale does not express (icon glyphs, soft tiles, control heights,
    // the detail hero). Kept here so features never hardcode dp.
    val micro: androidx.compose.ui.unit.Dp = 2.dp,
    val gapSm: androidx.compose.ui.unit.Dp = 10.dp,
    val iconXs: androidx.compose.ui.unit.Dp = 14.dp,
    val iconSm: androidx.compose.ui.unit.Dp = 18.dp,
    val iconMd: androidx.compose.ui.unit.Dp = 20.dp,
    val iconNav: androidx.compose.ui.unit.Dp = 22.dp,
    val tileSm: androidx.compose.ui.unit.Dp = 36.dp,
    val tileMd: androidx.compose.ui.unit.Dp = 40.dp,
    val tileLg: androidx.compose.ui.unit.Dp = 56.dp,
    val fieldHeight: androidx.compose.ui.unit.Dp = 48.dp,
    val detailHero: androidx.compose.ui.unit.Dp = 208.dp,
    // Screen-layout widths/heights tokenized so feature screens never
    // hardcode dp (measured on device against the stitch screens).
    val contentMaxWidth: androidx.compose.ui.unit.Dp = 600.dp,
    val authCardMaxWidth: androidx.compose.ui.unit.Dp = 420.dp,
    val searchMaxWidth: androidx.compose.ui.unit.Dp = 360.dp,
    val emptyTextMaxWidth: androidx.compose.ui.unit.Dp = 300.dp,
    val illustrationWidth: androidx.compose.ui.unit.Dp = 240.dp,
    val illustrationHeight: androidx.compose.ui.unit.Dp = 128.dp,
    val cardInset: androidx.compose.ui.unit.Dp = 14.dp,
    // Micro-gaps/chrome the gutter scale does not express.
    val gapXxs: androidx.compose.ui.unit.Dp = 5.dp,
    val gapXs: androidx.compose.ui.unit.Dp = 6.dp,
    val labelGap: androidx.compose.ui.unit.Dp = 7.dp,
    val chipVertical: androidx.compose.ui.unit.Dp = 9.dp,
    val attachmentPreview: androidx.compose.ui.unit.Dp = 128.dp,
    val textAreaMinHeight: androidx.compose.ui.unit.Dp = 96.dp,
    // Fixed dimensions from the Stitch Alert Dialogs / Snackbars / Field
    // Inputs specimen screens (dialog card, hero band, snackbar icon
    // tile + action pill, OTP boxes, stepper buttons).
    val dialogMaxWidth: androidx.compose.ui.unit.Dp = 344.dp,
    val dialogHeroHeight: androidx.compose.ui.unit.Dp = 128.dp,
    val dialogHeroDisc: androidx.compose.ui.unit.Dp = 52.dp,
    val snackbarTile: androidx.compose.ui.unit.Dp = 32.dp,
    val snackbarPillHeight: androidx.compose.ui.unit.Dp = 24.dp,
    val otpBoxHeight: androidx.compose.ui.unit.Dp = 44.dp,
    val stepperButton: androidx.compose.ui.unit.Dp = 28.dp,
    val colorSwatch: androidx.compose.ui.unit.Dp = 24.dp,
    val attachmentPillHeight: androidx.compose.ui.unit.Dp = 32.dp,
    // Hairline borders and floating elevation (dialog/snackbar shadow) plus
    // the specimen icon slots added with the Alert Dialogs / Field Inputs
    // chrome — kept here so components never hardcode dp.
    val hairline: androidx.compose.ui.unit.Dp = 1.dp,
    val floatingShadowElevation: androidx.compose.ui.unit.Dp = 6.dp,
    val dialogHeroIconWidth: androidx.compose.ui.unit.Dp = 96.dp,
    val dialogHeroIconHeight: androidx.compose.ui.unit.Dp = 80.dp,
    val dialogHeroGlyph: androidx.compose.ui.unit.Dp = 28.dp,
    val pillIcon: androidx.compose.ui.unit.Dp = 16.dp,
    // Alert/confirm dialog backdrop blur, matching LoadingOverlay's 4dp.
    val dialogBackdropBlur: androidx.compose.ui.unit.Dp = 4.dp,
)

internal val LocalSpacing = staticCompositionLocalOf { Spacing() }

/** Shape scale slot used by opinionated wrappers (features pick a token, never a `Shape`). */
enum class ShapeToken {
    EXTRA_SMALL, SMALL, MEDIUM, LARGE, EXTRA_LARGE, FULL,
    /** Top-corners-only extra-large (the overlapping detail sheet). */
    EXTRA_LARGE_TOP,
}

@Composable
internal fun ShapeToken.resolve(): Shape = when (this) {
    ShapeToken.EXTRA_SMALL -> Theme.shapes.extraSmall
    ShapeToken.SMALL -> Theme.shapes.small
    ShapeToken.MEDIUM -> Theme.shapes.medium
    ShapeToken.LARGE -> Theme.shapes.large
    ShapeToken.EXTRA_LARGE -> Theme.shapes.extraLarge
    // Stadium pill (50% corners): straight top/bottom edges with
    // semicircular ends at any aspect ratio. CircleShape would
    // render an ellipse (pointed ends) on wide pills like badges.
    ShapeToken.FULL -> RoundedCornerShape(50)
    ShapeToken.EXTRA_LARGE_TOP -> {
        val xl = Theme.shapes.extraLarge as? RoundedCornerShape
        if (xl != null) {
            RoundedCornerShape(
                topStart = xl.topStart,
                topEnd = xl.topEnd,
                bottomStart = androidx.compose.foundation.shape.CornerSize(0.dp),
                bottomEnd = androidx.compose.foundation.shape.CornerSize(0.dp),
            )
        } else {
            // Definitions built via appThemeDefinition always carry a
            // RoundedCornerShape here; fall back to the full shape
            // rather than a brand-specific literal.
            Theme.shapes.extraLarge
        }
    }
}

/**
 * Complete Material3 colour-role set as raw token values, so a brand
 * token sheet can be written in `:app` (or any composition-root
 * module) with only compose-ui types — no Material3 import needed.
 * Every role is required; the builder derives the M3 `*Fixed` roles
 * from the matching containers (the Stitch specs define no fixed
 * roles, and no component should read them as a distinct brand hue).
 */
data class ColorSchemeSpec(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val error: Color,
    val onError: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val background: Color,
    val onBackground: Color,
    val surface: Color,
    val onSurface: Color,
    val surfaceVariant: Color,
    val onSurfaceVariant: Color,
    val surfaceContainerLowest: Color,
    val surfaceContainerLow: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val surfaceContainerHighest: Color,
    val surfaceDim: Color,
    val surfaceBright: Color,
    val outline: Color,
    val outlineVariant: Color,
    val scrim: Color,
    val inverseSurface: Color,
    val inverseOnSurface: Color,
    val inversePrimary: Color,
)

internal fun ColorSchemeSpec.toLightColorScheme(): ColorScheme = lightColorScheme(
    primary = primary, onPrimary = onPrimary,
    primaryContainer = primaryContainer, onPrimaryContainer = onPrimaryContainer,
    primaryFixed = primaryContainer, onPrimaryFixed = onPrimaryContainer,
    onPrimaryFixedVariant = onPrimaryContainer, primaryFixedDim = primaryContainer,
    secondary = secondary, onSecondary = onSecondary,
    secondaryContainer = secondaryContainer, onSecondaryContainer = onSecondaryContainer,
    secondaryFixed = secondaryContainer, onSecondaryFixed = onSecondaryContainer,
    onSecondaryFixedVariant = onSecondaryContainer, secondaryFixedDim = secondaryContainer,
    tertiary = tertiary, onTertiary = onTertiary,
    tertiaryContainer = tertiaryContainer, onTertiaryContainer = onTertiaryContainer,
    tertiaryFixed = tertiaryContainer, onTertiaryFixed = onTertiaryContainer,
    onTertiaryFixedVariant = onTertiaryContainer, tertiaryFixedDim = tertiaryContainer,
    error = error, onError = onError,
    errorContainer = errorContainer, onErrorContainer = onErrorContainer,
    background = background, onBackground = onBackground,
    surface = surface, onSurface = onSurface,
    surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant,
    surfaceContainerLowest = surfaceContainerLowest,
    surfaceContainerLow = surfaceContainerLow,
    surfaceContainer = surfaceContainer,
    surfaceContainerHigh = surfaceContainerHigh,
    surfaceContainerHighest = surfaceContainerHighest,
    surfaceDim = surfaceDim, surfaceBright = surfaceBright,
    outline = outline, outlineVariant = outlineVariant, scrim = scrim,
    inverseSurface = inverseSurface, inverseOnSurface = inverseOnSurface,
    inversePrimary = inversePrimary,
)

internal fun ColorSchemeSpec.toDarkColorScheme(): ColorScheme = darkColorScheme(
    primary = primary, onPrimary = onPrimary,
    primaryContainer = primaryContainer, onPrimaryContainer = onPrimaryContainer,
    primaryFixed = primaryContainer, onPrimaryFixed = onPrimaryContainer,
    onPrimaryFixedVariant = onPrimaryContainer, primaryFixedDim = primaryContainer,
    secondary = secondary, onSecondary = onSecondary,
    secondaryContainer = secondaryContainer, onSecondaryContainer = onSecondaryContainer,
    secondaryFixed = secondaryContainer, onSecondaryFixed = onSecondaryContainer,
    onSecondaryFixedVariant = onSecondaryContainer, secondaryFixedDim = secondaryContainer,
    tertiary = tertiary, onTertiary = onTertiary,
    tertiaryContainer = tertiaryContainer, onTertiaryContainer = onTertiaryContainer,
    tertiaryFixed = tertiaryContainer, onTertiaryFixed = onTertiaryContainer,
    onTertiaryFixedVariant = onTertiaryContainer, tertiaryFixedDim = tertiaryContainer,
    error = error, onError = onError,
    errorContainer = errorContainer, onErrorContainer = onErrorContainer,
    background = background, onBackground = onBackground,
    surface = surface, onSurface = onSurface,
    surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant,
    surfaceContainerLowest = surfaceContainerLowest,
    surfaceContainerLow = surfaceContainerLow,
    surfaceContainer = surfaceContainer,
    surfaceContainerHigh = surfaceContainerHigh,
    surfaceContainerHighest = surfaceContainerHighest,
    surfaceDim = surfaceDim, surfaceBright = surfaceBright,
    outline = outline, outlineVariant = outlineVariant, scrim = scrim,
    inverseSurface = inverseSurface, inverseOnSurface = inverseOnSurface,
    inversePrimary = inversePrimary,
)

/** One type-scale step as raw token values (see [TypographySpec]). */
data class TypeStyleSpec(
    val fontSize: TextUnit,
    val lineHeight: TextUnit,
    val fontWeight: FontWeight,
    val letterSpacing: TextUnit,
)

/** Complete Material3 type scale as token values; every role required. */
data class TypographySpec(
    val fontFamily: FontFamily,
    val displayLarge: TypeStyleSpec,
    val displayMedium: TypeStyleSpec,
    val displaySmall: TypeStyleSpec,
    val headlineLarge: TypeStyleSpec,
    val headlineMedium: TypeStyleSpec,
    val headlineSmall: TypeStyleSpec,
    val titleLarge: TypeStyleSpec,
    val titleMedium: TypeStyleSpec,
    val titleSmall: TypeStyleSpec,
    val bodyLarge: TypeStyleSpec,
    val bodyMedium: TypeStyleSpec,
    val bodySmall: TypeStyleSpec,
    val labelLarge: TypeStyleSpec,
    val labelMedium: TypeStyleSpec,
    val labelSmall: TypeStyleSpec,
)

internal fun TypographySpec.toTypography(): Typography = Typography(
    displayLarge = displayLarge.toTextStyle(fontFamily),
    displayMedium = displayMedium.toTextStyle(fontFamily),
    displaySmall = displaySmall.toTextStyle(fontFamily),
    headlineLarge = headlineLarge.toTextStyle(fontFamily),
    headlineMedium = headlineMedium.toTextStyle(fontFamily),
    headlineSmall = headlineSmall.toTextStyle(fontFamily),
    titleLarge = titleLarge.toTextStyle(fontFamily),
    titleMedium = titleMedium.toTextStyle(fontFamily),
    titleSmall = titleSmall.toTextStyle(fontFamily),
    bodyLarge = bodyLarge.toTextStyle(fontFamily),
    bodyMedium = bodyMedium.toTextStyle(fontFamily),
    bodySmall = bodySmall.toTextStyle(fontFamily),
    labelLarge = labelLarge.toTextStyle(fontFamily),
    labelMedium = labelMedium.toTextStyle(fontFamily),
    labelSmall = labelSmall.toTextStyle(fontFamily),
)

private fun TypeStyleSpec.toTextStyle(fontFamily: FontFamily) = TextStyle(
    fontFamily = fontFamily,
    fontSize = fontSize,
    lineHeight = lineHeight,
    fontWeight = fontWeight,
    letterSpacing = letterSpacing,
)

/** Material3 shape scale as radii token values; every slot required. */
data class ShapeSpec(
    val extraSmall: Dp,
    val small: Dp,
    val medium: Dp,
    val large: Dp,
    val extraLarge: Dp,
)

internal fun ShapeSpec.toShapes() = Shapes(
    extraSmall = RoundedCornerShape(extraSmall),
    small = RoundedCornerShape(small),
    medium = RoundedCornerShape(medium),
    large = RoundedCornerShape(large),
    extraLarge = RoundedCornerShape(extraLarge),
)

/**
 * Breeze light scheme: every role mapped from the verbatim DESIGN.md
 * colours. Surface container ramp uses the only four neutral steps Breeze
 * defines (white → line-2 → surface-2 → surface-3), so `highest` reuses
 * surface-3 (Breeze has no darker neutral).
 */
internal val BreezeLightSpec = ColorSchemeSpec(
    primary = Palette.Primary,
    onPrimary = Palette.OnPrimary,
    primaryContainer = Palette.PrimarySoft,
    onPrimaryContainer = Palette.OnPrimarySoft,
    secondary = Palette.Secondary,
    onSecondary = Palette.OnSecondary,
    secondaryContainer = Palette.SecondarySoft,
    onSecondaryContainer = Palette.OnSecondarySoft,
    tertiary = Palette.Tertiary,
    onTertiary = Palette.OnTertiary,
    tertiaryContainer = Palette.TertiarySoft,
    onTertiaryContainer = Palette.OnTertiarySoft,
    error = Palette.Danger,
    onError = Palette.OnDanger,
    errorContainer = Palette.DangerSoft,
    onErrorContainer = Palette.Danger,
    background = Palette.Background,
    onBackground = Palette.OnBackground,
    surface = Palette.Surface,
    onSurface = Palette.OnSurface,
    surfaceVariant = Palette.Surface2,
    onSurfaceVariant = Palette.Ink2,
    surfaceContainerLowest = Palette.White,
    surfaceContainerLow = Palette.Surface2,
    surfaceContainer = Palette.Surface2,
    surfaceContainerHigh = Palette.Surface3,
    surfaceContainerHighest = Palette.Surface3,
    surfaceDim = Palette.Surface3,
    surfaceBright = Palette.White,
    outline = Palette.Line,
    outlineVariant = Palette.Line2,
    scrim = Palette.Black,
    inverseSurface = Palette.Inverse,
    inverseOnSurface = Palette.OnInverse,
    inversePrimary = Palette.Primary,
)

internal val BreezeLightColorScheme = BreezeLightSpec.toLightColorScheme()

/**
 * Breeze Dark scheme: every role mapped from the verbatim Stitch Dark
 * colours (see [Palette] dark ramp). Primary stays `#F44C26` in both
 * modes so primary-button contrast is unchanged; the supporting hues
 * brighten for dark surfaces (secondary `#6AB1F3`, tertiary `#4BCFB6`,
 * danger `#F86F69`) with dark-ink on-colours, per the Stitch manifest.
 */
internal val BreezeDarkSpec = ColorSchemeSpec(
    primary = Palette.Primary,
    onPrimary = Palette.OnPrimary,
    primaryContainer = Palette.DarkPrimarySoft,
    onPrimaryContainer = Palette.DarkOnPrimarySoft,
    secondary = Palette.DarkSecondary,
    onSecondary = Palette.DarkOnSecondary,
    secondaryContainer = Palette.DarkSecondarySoft,
    onSecondaryContainer = Palette.DarkOnSecondarySoft,
    tertiary = Palette.DarkTertiary,
    onTertiary = Palette.DarkOnTertiary,
    tertiaryContainer = Palette.DarkTertiarySoft,
    onTertiaryContainer = Palette.DarkOnTertiarySoft,
    error = Palette.DarkDanger,
    onError = Palette.DarkOnDanger,
    errorContainer = Palette.DarkDangerSoft,
    onErrorContainer = Palette.DarkDanger,
    background = Palette.DarkBackground,
    onBackground = Palette.DarkOnSurface,
    surface = Palette.DarkSurface,
    onSurface = Palette.DarkOnSurface,
    surfaceVariant = Palette.DarkSurface2,
    onSurfaceVariant = Palette.DarkOnSurface2,
    surfaceContainerLowest = Palette.DarkBackground,
    surfaceContainerLow = Palette.DarkSurface2,
    surfaceContainer = Palette.DarkSurface2,
    surfaceContainerHigh = Palette.DarkSurface3,
    surfaceContainerHighest = Palette.DarkSurface3,
    surfaceDim = Palette.DarkBackground,
    surfaceBright = Palette.DarkSurface3,
    outline = Palette.DarkLine,
    outlineVariant = Palette.DarkLine2,
    scrim = Palette.Black,
    inverseSurface = Palette.DarkInverse,
    inverseOnSurface = Palette.DarkOnInverse,
    inversePrimary = Palette.Primary,
)

internal val BreezeDarkColorScheme = BreezeDarkSpec.toDarkColorScheme()

/**
 * Figtree (SIL OFL 1.1, google/fonts `ofl/figtree`), static weights
 * 400–800 from Google Fonts. Breeze uses Figtree for every role; numeric
 * telemetry should additionally enable tabular figures (`tnum`) at the
 * call site via `TextStyle(fontFeatureSettings = "tnum")` — the type
 * scale itself stays feature-free.
 */
internal val BreezeFontFamily = FontFamily(
    Font(R.font.figtree_regular, FontWeight.Normal),
    Font(R.font.figtree_medium, FontWeight.Medium),
    Font(R.font.figtree_semibold, FontWeight.SemiBold),
    Font(R.font.figtree_bold, FontWeight.Bold),
    Font(R.font.figtree_extrabold, FontWeight.ExtraBold),
)

private fun breezeType(
    fontSize: Int,
    lineHeight: Int,
    weight: FontWeight,
    letterSpacing: Float,
) = TypeStyleSpec(
    fontSize = fontSize.sp,
    lineHeight = lineHeight.sp,
    fontWeight = weight,
    letterSpacing = letterSpacing.sp,
)

/**
 * Breeze type scale mapped onto the 15 Material3 roles. Breeze defines 11
 * steps (display-lg → label-sm); unmapped M3 roles reuse the nearest
 * Breeze step so the scale stays monotonic. Sizes/weights/leading/
 * tracking are verbatim DESIGN.md values.
 */
internal val BreezeTypographySpec = TypographySpec(
    fontFamily = BreezeFontFamily,
    displayLarge = breezeType(32, 38, FontWeight.ExtraBold, -0.8f), // display-lg
    displayMedium = breezeType(28, 34, FontWeight.Bold, -0.3f), // headline-lg
    displaySmall = breezeType(21, 27, FontWeight.Bold, -0.4f), // headline-md
    headlineLarge = breezeType(28, 34, FontWeight.Bold, -0.3f), // headline-lg
    headlineMedium = breezeType(21, 27, FontWeight.Bold, -0.4f), // headline-md
    headlineSmall = breezeType(18, 24, FontWeight.SemiBold, -0.1f), // title-lg
    titleLarge = breezeType(18, 24, FontWeight.SemiBold, -0.1f), // title-lg
    titleMedium = breezeType(16, 22, FontWeight.SemiBold, 0f), // title-md
    titleSmall = breezeType(14, 20, FontWeight.SemiBold, 0f), // label-lg @ title leading
    bodyLarge = breezeType(16, 24, FontWeight.Normal, 0f), // body-lg
    bodyMedium = breezeType(14, 20, FontWeight.Normal, 0f), // body-md
    bodySmall = breezeType(13, 18, FontWeight.Normal, 0f), // body-sm
    labelLarge = breezeType(14, 18, FontWeight.SemiBold, 0f), // label-lg
    labelMedium = breezeType(12, 16, FontWeight.SemiBold, 0.1f), // label-md
    labelSmall = breezeType(12, 16, FontWeight.SemiBold, 0.2f), // label-sm
)

internal val BreezeTypography = BreezeTypographySpec.toTypography()

/**
 * Breeze shapes (stitch1 `FieldSyncShapes`, matching DESIGN.md
 * `rounded:` sm 10 / DEFAULT+md 14 / lg 18 / xl 24 / full): the screen
 * cards are `large` (18dp), inputs `medium` (14dp); `FULL` is
 * a 50%-corner stadium (9999px pill) via [ShapeToken].
 */
internal val BreezeShapeSpec = ShapeSpec(
    extraSmall = 10.dp,
    small = 10.dp,
    medium = 14.dp,
    large = 18.dp,
    extraLarge = 24.dp,
)

internal val BreezeShapes = BreezeShapeSpec.toShapes()

/**
 * One complete design system: everything [Theme] needs to render, for
 * both colour modes. [id] is the registry key — by convention the
 * persisted domain `ThemeId.name` (e.g. `"BREEZE"`), so `:app` maps
 * the persisted choice by name with no ui-kit vocabulary to extend.
 * Build instances with [appThemeDefinition] from a token sheet; a
 * brand registered in `:app` renders through the same components with
 * zero `:ui-kit` changes. Feature code never changes.
 */
data class AppThemeDefinition(
    val id: String,
    val lightColorScheme: ColorScheme,
    val darkColorScheme: ColorScheme,
    val typography: Typography,
    val shapes: Shapes,
    val spacing: Spacing,
    val lightStatusColors: StatusColors,
    val darkStatusColors: StatusColors,
    val motion: Motion,
) {
    init {
        require(id.isNotBlank()) { "Theme definition id must not be blank" }
    }
}

/**
 * Builds an [AppThemeDefinition] from a complete token sheet. This is
 * the seam that lets a new brand be registered from `:app` without
 * touching `:ui-kit` components (or importing Material3 there): every
 * value is a compose-ui primitive, and completeness is enforced by
 * the spec types requiring every role.
 */
fun appThemeDefinition(
    id: String,
    light: ColorSchemeSpec,
    dark: ColorSchemeSpec,
    typography: TypographySpec,
    shapes: ShapeSpec,
    spacing: Spacing,
    lightStatusColors: StatusColors,
    darkStatusColors: StatusColors,
    motion: Motion,
): AppThemeDefinition = AppThemeDefinition(
    id = id,
    lightColorScheme = light.toLightColorScheme(),
    darkColorScheme = dark.toDarkColorScheme(),
    typography = typography.toTypography(),
    shapes = shapes.toShapes(),
    spacing = spacing,
    lightStatusColors = lightStatusColors,
    darkStatusColors = darkStatusColors,
    motion = motion,
)

/** Breeze as a switchable definition (light scheme + Breeze Dark scheme). */
internal val BreezeThemeDefinition = AppThemeDefinition(
    id = AppThemes.BREEZE_ID,
    lightColorScheme = BreezeLightColorScheme,
    darkColorScheme = BreezeDarkColorScheme,
    typography = BreezeTypography,
    shapes = BreezeShapes,
    spacing = Spacing(),
    lightStatusColors = LightStatusColors,
    darkStatusColors = DarkStatusColors,
    motion = Motion(),
)

/**
 * Registry of bundled design systems. [resolve] falls back to BREEZE
 * for an id with no registered definition, so a stale persisted choice
 * can never crash the shell. Brands registered in `:app` extend this
 * map at the composition root (see `AppThemeDefinitions` there);
 * `:ui-kit` itself never changes when a brand is added.
 */
object AppThemes {
    /** Registry key of the bundled Breeze system (Stitch project 9404398787114819956). */
    const val BREEZE_ID = "BREEZE"

    val definitions: Map<String, AppThemeDefinition> = mapOf(
        BREEZE_ID to BreezeThemeDefinition,
    )

    /** Ids the design-theme pickers should offer, in display order. */
    val available: List<String> = definitions.keys.toList()

    fun resolve(id: String): AppThemeDefinition =
        definitions[id] ?: definitions.getValue(BREEZE_ID)
}

/**
 * Semantic-token accessors for features (tier 2). Reading through here —
 * instead of importing `MaterialTheme` — keeps the token contract in
 * `:ui-kit` and lets the token implementation change without feature edits.
 */
object Theme {
    val colors: ColorScheme
        @Composable get() = MaterialTheme.colorScheme

    val typography: Typography
        @Composable get() = MaterialTheme.typography

    val shapes: Shapes
        @Composable get() = MaterialTheme.shapes

    val spacing: Spacing
        @Composable get() = LocalSpacing.current

    val statusColors: StatusColors
        @Composable get() = LocalStatusColors.current

    val motion: Motion
        @Composable get() = LocalMotion.current
}

/**
 * Root theme for a bundled design system selected by [themeId] (see
 * [AppThemes]). [darkTheme] picks the definition's light/dark scheme;
 * the persisted System/Light/Dark mode is resolved by the caller
 * (`:app`) into this boolean. There is deliberately no dynamic-color
 * escape hatch: wallpaper colours would silently override the brand
 * palette (and desync from the status/spacing/motion locals), which
 * breaks the "every component aligned with the app design system"
 * contract. Brands registered outside the bundled registry go through
 * the definition-explicit [Theme] overload below.
 */
@Composable
fun Theme(
    themeId: String = AppThemes.BREEZE_ID,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    Theme(
        definition = AppThemes.resolve(themeId),
        darkTheme = darkTheme,
        content = content,
    )
}

/**
 * Definition-explicit root: production `:app` passes the definition
 * registered at the composition root (bundled or brand), tests pass a
 * fake definition to prove switching renders without component edits.
 */
@Composable
fun Theme(
    definition: AppThemeDefinition,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) definition.darkColorScheme else definition.lightColorScheme

    CompositionLocalProvider(
        LocalSpacing provides definition.spacing,
        LocalStatusColors provides if (darkTheme) {
            definition.darkStatusColors
        } else {
            definition.lightStatusColors
        },
        LocalMotion provides definition.motion,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = definition.typography,
            shapes = definition.shapes,
            content = content,
        )
    }
}
