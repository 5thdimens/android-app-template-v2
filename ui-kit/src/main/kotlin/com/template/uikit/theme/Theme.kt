package com.template.uikit.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.template.uikit.R

/**
 * Breeze design system (Stitch project 9404398787114819956, "FieldSync
 * Mobile Data Collector"). Token values are reconciled against the
 * exported Stitch app in `jeneapopovvv/stitch1` (`ui/theme/Color.kt`,
 * `Type.kt`, `Theme.kt`) — the code of record for this port — which in
 * turn matches the `DESIGN.md` tokens extracted via Stitch MCP
 * `list_design_systems` (see `breeze_spec.properties` fixture), except
 * the on-secondary/on-tertiary pair noted at [Palette.Secondary].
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
 *
 * The stitch1 app hardcodes light mode at its composition root, but its
 * theme file defines a full dark ramp; [BreezeDarkColorScheme] adopts
 * those repo dark tokens verbatim and this template follows the system
 * setting instead of forcing light.
 */
object Palette {
    // Breeze primaries + soft tints (verbatim from DESIGN.md).
    val Primary = Color(0xFFF44C26)
    val OnPrimary = Color(0xFFFFFFFF)
    val PrimarySoft = Color(0xFFFFEEEA)
    val OnPrimarySoft = Color(0xFFC32C00)
    val Secondary = Color(0xFF2C86D0)
    // stitch1 `Color.kt` (`OnSecondaryWhite`): white on the saturated blue.
    // (The Stitch DESIGN.md foreground pair was a dark ink instead; the
    // exported app code is the source of truth for this port.)
    val OnSecondary = Color(0xFFFFFFFF)
    val SecondarySoft = Color(0xFFE6F2FF)
    val OnSecondarySoft = Color(0xFF0C5D99)
    val Tertiary = Color(0xFF00AE96)
    val OnTertiary = Color(0xFFFFFFFF)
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

    // Dark ramp, verbatim from stitch1 `Color.kt` / `Theme.kt` dark scheme
    // (see type KDoc). Kept in the reference tier so every dark hex in the
    // scheme below is still a named token, never an inline literal.
    val DarkBackground = Color(0xFF121416)
    val DarkSurface = Color(0xFF191C1F)
    val DarkSurface2 = Color(0xFF23272B)
    val DarkSurface3 = Color(0xFF2E3338)
    val DarkOnSurface = Color(0xFFF2F4F7)
    val DarkOnSurface2 = Color(0xFFAFB4BC)
    val DarkLine = Color(0xFF2D3136)
    val DarkPrimaryContainer = Color(0xFF5A1908)
    val DarkSecondaryContainer = Color(0xFF0A3A61)
    val DarkTertiaryContainer = Color(0xFF00453B)
    val DarkErrorContainer = Color(0xFF5C1518)
    val DarkSuccess = Color(0xFF39C66B)
    val DarkOnSuccess = Color(0xFFE4FCE9)
    val DarkSuccessSoft = Color(0xFF143D23)
    val DarkWarning = Color(0xFFF3A72D)
    val DarkOnWarning = Color(0xFFFFEFD4)
    val DarkWarningSoft = Color(0xFF422C08)
    val DarkDangerSoft = Color(0xFF4B1618)
    val DarkInk3 = Color(0xFF838890) // stitch1 dark extended ink3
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
    // placeholders, the faintest hairline, and the deepest neutral fill
    // (idle input/search fills). Defaulted so existing constructions hold.
    val ink3: Color = Color(0xFF97999C),
    val line2: Color = Color(0xFFEEF0F2),
    val surface3: Color = Color(0xFFE8EAED),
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
)

internal val DarkStatusColors = StatusColors(
    success = Palette.DarkSuccess,
    onSuccess = Palette.DarkOnSuccess,
    successContainer = Palette.DarkSuccessSoft,
    onSuccessContainer = Palette.DarkOnSuccess,
    warning = Palette.DarkWarning,
    onWarning = Palette.DarkOnWarning,
    warningContainer = Palette.DarkWarningSoft,
    onWarningContainer = Palette.DarkOnWarning,
    ink3 = Palette.DarkInk3,
    line2 = Palette.DarkLine,
    surface3 = Palette.DarkSurface3,
)

val LocalStatusColors = staticCompositionLocalOf { LightStatusColors }

/**
 * Breeze motion durations (DESIGN.md `motion:` block), retained as plain
 * millisecond ints so they feed `animate*AsState`/`tween` directly.
 * `surfaceEnter` easing is cubic-bezier(0.2, 0, 0, 1) = M3 emphasized easing.
 */
data class Motion(
    val stateChangeMs: Int = 120,
    val surfaceEnterMs: Int = 220,
    val surfaceExitMs: Int = 150,
)

val LocalMotion = staticCompositionLocalOf { Motion() }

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
)

val LocalSpacing = staticCompositionLocalOf { Spacing() }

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
    ShapeToken.FULL -> androidx.compose.foundation.shape.CircleShape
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
            RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 0.dp, bottomEnd = 0.dp)
        }
    }
}

/**
 * Breeze light scheme: every role mapped from the verbatim DESIGN.md
 * colours. Surface container ramp uses the only four neutral steps Breeze
 * defines (white → line-2 → surface-2 → surface-3), so `highest` reuses
 * surface-3 (Breeze has no darker neutral).
 */
internal val BreezeLightColorScheme = lightColorScheme(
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

/**
 * Dark scheme: stitch1's exported dark tokens (brand hues retained,
 * containers from the `*Dark` ramp). Primary stays `#F44C26` so
 * primary-button contrast is unchanged.
 */
internal val BreezeDarkColorScheme = darkColorScheme(
    primary = Palette.Primary,
    onPrimary = Palette.OnPrimary,
    primaryContainer = Palette.DarkPrimaryContainer,
    onPrimaryContainer = Palette.PrimarySoft,
    secondary = Palette.Secondary,
    onSecondary = Palette.OnSecondary,
    secondaryContainer = Palette.DarkSecondaryContainer,
    onSecondaryContainer = Palette.SecondarySoft,
    tertiary = Palette.Tertiary,
    onTertiary = Palette.OnTertiary,
    tertiaryContainer = Palette.DarkTertiaryContainer,
    onTertiaryContainer = Palette.TertiarySoft,
    error = Palette.Danger,
    onError = Palette.OnDanger,
    errorContainer = Palette.DarkErrorContainer,
    onErrorContainer = Palette.DangerSoft,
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
    outlineVariant = Palette.DarkLine,
    scrim = Palette.Black,
    inverseSurface = Palette.DarkOnSurface,
    inverseOnSurface = Palette.DarkBackground,
    inversePrimary = Palette.Primary,
)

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

private fun breezeStyle(
    fontSize: Int,
    lineHeight: Int,
    weight: FontWeight,
    letterSpacing: Float,
) = TextStyle(
    fontFamily = BreezeFontFamily,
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
internal val BreezeTypography = Typography(
    displayLarge = breezeStyle(32, 38, FontWeight.ExtraBold, -0.8f), // display-lg
    displayMedium = breezeStyle(28, 34, FontWeight.Bold, -0.3f), // headline-lg
    displaySmall = breezeStyle(21, 27, FontWeight.Bold, -0.4f), // headline-md
    headlineLarge = breezeStyle(28, 34, FontWeight.Bold, -0.3f), // headline-lg
    headlineMedium = breezeStyle(21, 27, FontWeight.Bold, -0.4f), // headline-md
    headlineSmall = breezeStyle(18, 24, FontWeight.SemiBold, -0.1f), // title-lg
    titleLarge = breezeStyle(18, 24, FontWeight.SemiBold, -0.1f), // title-lg
    titleMedium = breezeStyle(16, 22, FontWeight.SemiBold, 0f), // title-md
    titleSmall = breezeStyle(14, 20, FontWeight.SemiBold, 0f), // label-lg @ title leading
    bodyLarge = breezeStyle(16, 24, FontWeight.Normal, 0f), // body-lg
    bodyMedium = breezeStyle(14, 20, FontWeight.Normal, 0f), // body-md
    bodySmall = breezeStyle(13, 18, FontWeight.Normal, 0f), // body-sm
    labelLarge = breezeStyle(14, 18, FontWeight.SemiBold, 0f), // label-lg
    labelMedium = breezeStyle(12, 16, FontWeight.SemiBold, 0.1f), // label-md
    labelSmall = breezeStyle(12, 16, FontWeight.SemiBold, 0.2f), // label-sm
)

/**
 * Breeze shapes (stitch1 `FieldSyncShapes`, matching DESIGN.md
 * `rounded:` sm 10 / DEFAULT+md 14 / lg 18 / xl 24 / full): the screen
 * cards are `large` (18dp), inputs `medium` (14dp); `FULL` is
 * `CircleShape` (9999px pill) via [ShapeToken].
 */
internal val BreezeShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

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
 * Root theme. [dynamicColor] defaults to **false**: dynamic colour would
 * silently override the Breeze palette on API 31+ devices, which breaks the
 * "every component aligned with the app design system" contract. Opt in
 * explicitly per-surface if a fork wants platform wallpaper colours.
 */
@Composable
fun Theme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> BreezeDarkColorScheme
        else -> BreezeLightColorScheme
    }

    CompositionLocalProvider(
        LocalSpacing provides Spacing(),
        LocalStatusColors provides if (darkTheme) DarkStatusColors else LightStatusColors,
        LocalMotion provides Motion(),
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = BreezeTypography,
            shapes = BreezeShapes,
            content = content,
        )
    }
}
