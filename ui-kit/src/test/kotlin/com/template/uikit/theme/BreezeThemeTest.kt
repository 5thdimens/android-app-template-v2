package com.template.uikit.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the Breeze token contract (Stitch DESIGN.md, project
 * 9404398787114819956). If a future edit changes a hex/size, this test is
 * the deliberate place that must be updated with the design change.
 */
class BreezeThemeTest {

    @Test fun breezeReferencePaletteIsVerbatim() {
        assertEquals(Color(0xFFF44C26), Palette.Primary)
        assertEquals(Color(0xFFFFEEEA), Palette.PrimarySoft)
        assertEquals(Color(0xFFC32C00), Palette.OnPrimarySoft)
        assertEquals(Color(0xFF2C86D0), Palette.Secondary)
        assertEquals(Color(0xFFE6F2FF), Palette.SecondarySoft)
        assertEquals(Color(0xFF00AE96), Palette.Tertiary)
        assertEquals(Color(0xFFD2FBF1), Palette.TertiarySoft)
        assertEquals(Color(0xFF181A1C), Palette.Ink)
        assertEquals(Color(0xFF66686D), Palette.Ink2)
        assertEquals(Color(0xFF97999C), Palette.Ink3)
        assertEquals(Color(0xFFF3F5F7), Palette.Surface2)
        assertEquals(Color(0xFFE8EAED), Palette.Surface3)
        assertEquals(Color(0xFFE2E4E7), Palette.Line)
        assertEquals(Color(0xFFEEF0F2), Palette.Line2)
        assertEquals(Color(0xFF1C1E20), Palette.Inverse)
        assertEquals(Color(0xFF159A49), Palette.Success)
        assertEquals(Color(0xFF1F1F1F), Palette.OnSuccess) // spec-verbatim dark on-colour
        assertEquals(Color(0xFFC97D00), Palette.Warning)
        assertEquals(Color(0xFF282828), Palette.OnWarning) // spec-verbatim dark on-colour
        assertEquals(Color(0xFFD32F34), Palette.Danger)
        assertEquals(Color(0xFFFFFFFF), Palette.OnSecondary) // stitch1 OnSecondaryWhite
        assertEquals(Color(0xFF0C5D99), Palette.OnSecondarySoft)
        assertEquals(Color(0xFFFFFFFF), Palette.OnTertiary) // stitch1 OnTertiaryWhite
        assertEquals(Color(0xFF00695A), Palette.OnTertiarySoft)
    }

    @Test fun lightSchemeMapsBreezeOntoEveryM3Role() {
        val s = BreezeLightColorScheme
        assertEquals(Palette.Primary, s.primary)
        assertEquals(Palette.OnPrimary, s.onPrimary)
        assertEquals(Palette.PrimarySoft, s.primaryContainer)
        assertEquals(Palette.OnPrimarySoft, s.onPrimaryContainer)
        assertEquals(Palette.Secondary, s.secondary)
        assertEquals(Palette.SecondarySoft, s.secondaryContainer)
        assertEquals(Palette.OnSecondarySoft, s.onSecondaryContainer)
        assertEquals(Palette.Tertiary, s.tertiary)
        assertEquals(Palette.TertiarySoft, s.tertiaryContainer)
        assertEquals(Palette.OnTertiarySoft, s.onTertiaryContainer)
        assertEquals(Palette.Danger, s.error)
        assertEquals(Palette.DangerSoft, s.errorContainer)
        assertEquals(Palette.Background, s.background)
        assertEquals(Palette.Surface, s.surface)
        assertEquals(Palette.Surface2, s.surfaceVariant)
        assertEquals(Palette.Ink2, s.onSurfaceVariant)
        assertEquals(Palette.Line, s.outline)
        assertEquals(Palette.Line2, s.outlineVariant)
        assertEquals(Palette.Inverse, s.inverseSurface)
        assertEquals(Palette.OnInverse, s.inverseOnSurface)
    }

    @Test fun darkSchemeUsesStitch1DarkRampAndKeepsBrandPrimary() {
        val s = BreezeDarkColorScheme
        assertEquals(Palette.DarkSurface, s.surface)
        assertEquals(Palette.DarkBackground, s.background)
        assertEquals(Palette.DarkOnSurface, s.onSurface)
        assertEquals(Palette.DarkOnSurface2, s.onSurfaceVariant)
        assertEquals(Palette.DarkLine, s.outline)
        assertEquals(Palette.Primary, s.primary)
        assertEquals(Palette.Primary, s.inversePrimary)
        assertEquals(Palette.Danger, s.error)
        assertEquals(LightStatusColors.success, Palette.Success)
        assertEquals(DarkStatusColors.success, Palette.DarkSuccess)
        assertEquals(DarkStatusColors.warning, Palette.DarkWarning)
        assertEquals(Palette.DarkOnSuccess, DarkStatusColors.onSuccessContainer)
    }

    @Test fun typographyIsFigtreeAtBreezeSizes() {
        val t = BreezeTypography
        // Every role must carry the actual 5-weight Figtree family, not a
        // default/placeholder family.
        assertEquals(BreezeFontFamily, t.displayLarge.fontFamily)
        assertEquals(BreezeFontFamily, t.bodyMedium.fontFamily)
        assertTrue(BreezeFontFamily !== FontFamily.Default)
        assertEquals(32.sp, t.displayLarge.fontSize)
        assertEquals(38.sp, t.displayLarge.lineHeight)
        assertEquals(FontWeight.ExtraBold, t.displayLarge.fontWeight)
        assertEquals((-0.8).sp, t.displayLarge.letterSpacing)
        assertEquals(28.sp, t.headlineLarge.fontSize)
        assertEquals(FontWeight.Bold, t.headlineLarge.fontWeight)
        assertEquals(18.sp, t.titleLarge.fontSize)
        assertEquals(FontWeight.SemiBold, t.titleLarge.fontWeight)
        assertEquals(16.sp, t.bodyLarge.fontSize)
        assertEquals(24.sp, t.bodyLarge.lineHeight)
        assertEquals(FontWeight.Normal, t.bodyLarge.fontWeight)
        assertEquals(14.sp, t.bodyMedium.fontSize)
        assertEquals(13.sp, t.bodySmall.fontSize)
        assertEquals(14.sp, t.labelLarge.fontSize)
        assertEquals(FontWeight.SemiBold, t.labelLarge.fontWeight)
        assertEquals(12.sp, t.labelMedium.fontSize)
        assertEquals(0.1.sp, t.labelMedium.letterSpacing)
        assertEquals(0.2.sp, t.labelSmall.letterSpacing)
    }

    @Test fun shapesMatchBreezeRadiusScale() {
        val sh = BreezeShapes
        // RoundedCornerShape stores percent/dp; compare via the M3 getters'
        // corner size by checking the concrete values we set.
        assertEquals(androidx.compose.foundation.shape.RoundedCornerShape(10.dp), sh.extraSmall)
        assertEquals(androidx.compose.foundation.shape.RoundedCornerShape(10.dp), sh.small)
        assertEquals(androidx.compose.foundation.shape.RoundedCornerShape(14.dp), sh.medium)
        assertEquals(androidx.compose.foundation.shape.RoundedCornerShape(18.dp), sh.large)
        assertEquals(androidx.compose.foundation.shape.RoundedCornerShape(24.dp), sh.extraLarge)
    }

    @Test fun spacingAndMotionMatchBreeze() {
        val spacing = Spacing()
        assertEquals(4.dp, spacing.xs)
        assertEquals(8.dp, spacing.sm)
        assertEquals(12.dp, spacing.md)
        assertEquals(16.dp, spacing.lg)
        assertEquals(24.dp, spacing.xl)
        assertEquals(28.dp, spacing.section)
        assertEquals(16.dp, spacing.pageMargin)

        val motion = Motion()
        assertEquals(120, motion.stateChangeMs)
        assertEquals(220, motion.surfaceEnterMs)
        assertEquals(150, motion.surfaceExitMs)
    }

    @Test fun breezeIconTokensExistForFieldScreens() {
        // Compile-time existence is the real assertion; values only checked
        // for count sanity so a dropped entry fails here.
        val names = Icons.entries.map { it.name }
        listOf(
            "Clipboard", "GuidelinesBook", "Tag", "Visibility", "PhotoCamera",
            "UploadFile", "FolderOpen", "WaterDrop", "HistoryEdu", "SwapVert",
            "MyLocation", "HealthAndSafety", "CloudSync", "Sunny", "Science",
            "Schedule", "Download", "Share", "Search", "Notifications",
            "DeleteSweep", "Logout",
        ).forEach { assertTrue("missing Breeze icon token: $it", it in names) }
    }
}
