package com.template.uikit.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Three-tier tokens (blueprint §3.2):
 *  1. Reference palette below (raw values).
 *  2. Semantic tokens = Material3 [androidx.compose.material3.ColorScheme] roles
 *     (`surface`, `onSurface`, `primary`, `error`, …) — features must use these,
 *     never hard-coded hex.
 *  3. Component overrides live next to each component in `:ui-kit`.
 */
object AppPalette {
    val Blue500 = Color(0xFF2563EB)
    val Blue700 = Color(0xFF1D4ED8)
    val Slate50 = Color(0xFFF8FAFC)
    val Slate900 = Color(0xFF0F172A)
    val Slate500 = Color(0xFF64748B)
    val Red500 = Color(0xFFEF4444)
    val Green600 = Color(0xFF16A34A)
}

/** Spacing scale — access via [LocalAppSpacing] instead of magic dp values in features. */
data class AppSpacing(
    val none: androidx.compose.ui.unit.Dp = 0.dp,
    val xs: androidx.compose.ui.unit.Dp = 4.dp,
    val sm: androidx.compose.ui.unit.Dp = 8.dp,
    val md: androidx.compose.ui.unit.Dp = 16.dp,
    val lg: androidx.compose.ui.unit.Dp = 24.dp,
    val xl: androidx.compose.ui.unit.Dp = 32.dp,
)

val LocalAppSpacing = staticCompositionLocalOf { AppSpacing() }

/** Object-style accessor: `AppSpacingScope.md` is not needed; screens read the local. */
object AppThemeTokens {
    val spacing: AppSpacing @Composable get() = LocalAppSpacing.current
}

@Composable
fun AppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> darkColorScheme(
            primary = AppPalette.Blue500,
            secondary = AppPalette.Slate500,
            surface = AppPalette.Slate900,
            error = AppPalette.Red500,
        )
        else -> lightColorScheme(
            primary = AppPalette.Blue700,
            secondary = AppPalette.Slate500,
            surface = AppPalette.Slate50,
            error = AppPalette.Red500,
        )
    }

    CompositionLocalProvider(LocalAppSpacing provides AppSpacing()) {
        MaterialTheme(colorScheme = colorScheme, content = content)
    }
}
