package com.template.uikit.theme

import androidx.compose.material3.ColorScheme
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
        assertEquals(Color(0xFF191919), Palette.OnSecondary) // Stitch manifest foreground
        assertEquals(Color(0xFF0C5D99), Palette.OnSecondarySoft)
        assertEquals(Color(0xFF333333), Palette.OnTertiary) // Stitch manifest foreground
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

    @Test fun darkSchemeUsesStitchDarkRampAndKeepsBrandPrimary() {
        val s = BreezeDarkColorScheme
        // Verbatim Stitch Breeze Dark values (asset node_8638609753771344532).
        assertEquals(Color(0xFF101112), s.background)
        assertEquals(Color(0xFF1C1D1E), s.surface)
        assertEquals(Color(0xFF252628), s.surfaceVariant)
        assertEquals(Color(0xFF313336), s.surfaceContainerHigh)
        assertEquals(Color(0xFFF5F6F8), s.onSurface)
        assertEquals(Color(0xFFA9ABAF), s.onSurfaceVariant)
        assertEquals(Color(0xFF313336), s.outline)
        assertEquals(Color(0xFF262729), s.outlineVariant)
        assertEquals(Color(0xFF4A241B), s.primaryContainer)
        assertEquals(Color(0xFFFFC9BB), s.onPrimaryContainer)
        assertEquals(Color(0xFF6AB1F3), s.secondary)
        assertEquals(Color(0xFF171819), s.onSecondary)
        assertEquals(Color(0xFF1B3248), s.secondaryContainer)
        assertEquals(Color(0xFFB8DCFF), s.onSecondaryContainer)
        assertEquals(Color(0xFF4BCFB6), s.tertiary)
        assertEquals(Color(0xFF0C3930), s.tertiaryContainer)
        assertEquals(Color(0xFF93EBD7), s.onTertiaryContainer)
        assertEquals(Color(0xFFF86F69), s.error)
        assertEquals(Color(0xFF171819), s.onError)
        assertEquals(Color(0xFF4A2321), s.errorContainer)
        assertEquals(Color(0xFFE7E8EB), s.inverseSurface)
        assertEquals(Color(0xFF171819), s.inverseOnSurface)
        // Brand primary is mode-invariant.
        assertEquals(Palette.Primary, s.primary)
        assertEquals(Palette.Primary, s.inversePrimary)
        // Status: bright values on soft containers; derived dark ink on solids.
        assertEquals(LightStatusColors.success, Palette.Success)
        assertEquals(Color(0xFF60CB7C), DarkStatusColors.success)
        assertEquals(Color(0xFF171819), DarkStatusColors.onSuccess)
        assertEquals(Color(0xFF60CB7C), DarkStatusColors.onSuccessContainer)
        assertEquals(Color(0xFF1D3723), DarkStatusColors.successContainer)
        assertEquals(Color(0xFFF5B34C), DarkStatusColors.warning)
        assertEquals(Color(0xFF171819), DarkStatusColors.onWarning)
        assertEquals(Color(0xFFF5B34C), DarkStatusColors.onWarningContainer)
        assertEquals(Color(0xFF432E14), DarkStatusColors.warningContainer)
        assertEquals(Color(0xFF7A7C80), DarkStatusColors.ink3)
        assertEquals(Color(0xFF262729), DarkStatusColors.line2)
    }

    @Test fun registryResolvesBreezeDefinitionWholesale() {
        val definition = AppThemes.resolve(AppThemes.BREEZE_ID)
        assertEquals(AppThemes.BREEZE_ID, definition.id)
        assertEquals(BreezeLightColorScheme, definition.lightColorScheme)
        assertEquals(BreezeDarkColorScheme, definition.darkColorScheme)
        assertEquals(BreezeTypography, definition.typography)
        assertEquals(BreezeShapes, definition.shapes)
        assertEquals(listOf(AppThemes.BREEZE_ID), AppThemes.available)
        // Unknown/stale persisted ids degrade to Breeze, never crash.
        assertEquals(BreezeThemeDefinition, AppThemes.resolve("NO_SUCH_THEME"))
    }

    @Test fun definitionCopyWithDifferentSchemeResolvesIndependently() {
        // Proves a future/test definition can be swapped without touching
        // feature code: copy the Breeze definition, change one role.
        val fake = BreezeThemeDefinition.copy(
            lightColorScheme = BreezeLightColorScheme.copy(primary = Color(0xFF0000FF)),
        )
        assertEquals(Color(0xFF0000FF), fake.lightColorScheme.primary)
        assertEquals(Palette.Primary, AppThemes.resolve(AppThemes.BREEZE_ID).lightColorScheme.primary)
    }

    @Test fun builderBuildsDefinitionFromTokenSheetWithoutMaterialTypes() {
        // The composition-root seam: a brand spec (plain Color/Dp/Sp
        // values) becomes a full definition; *Fixed roles derive from
        // the containers.
        val definition = appThemeDefinition(
            id = "TESTBRAND",
            light = BreezeLightSpec.copy(primary = Color(0xFF0000FF)),
            dark = BreezeDarkSpec,
            typography = BreezeTypographySpec,
            shapes = BreezeShapeSpec,
            spacing = Spacing(),
            lightStatusColors = LightStatusColors,
            darkStatusColors = DarkStatusColors,
            motion = Motion(),
        )
        assertEquals("TESTBRAND", definition.id)
        assertEquals(Color(0xFF0000FF), definition.lightColorScheme.primary)
        assertEquals(Palette.PrimarySoft, definition.lightColorScheme.primaryFixed)
        assertEquals(Palette.OnPrimarySoft, definition.lightColorScheme.onPrimaryFixed)
        // ColorScheme/Typography/Shapes are identity-equal classes: compare fields.
        assertEquals(BreezeTypography.displayLarge, definition.typography.displayLarge)
        assertEquals(BreezeTypography.bodyMedium, definition.typography.bodyMedium)
        assertEquals(BreezeShapes.medium, definition.shapes.medium)
        assertEquals(BreezeShapes.extraLarge, definition.shapes.extraLarge)
    }

    @Test fun lightBuilderDerivesEveryFixedRoleFromSentinelContainers() {
        val spec = fixedRoleSentinelSpec()
        assertFixedRolesMatchContainers(spec.toLightColorScheme(), spec)
    }

    @Test fun darkBuilderDerivesEveryFixedRoleFromSentinelContainers() {
        val spec = fixedRoleSentinelSpec()
        assertFixedRolesMatchContainers(spec.toDarkColorScheme(), spec)
    }

    private fun fixedRoleSentinelSpec() = BreezeLightSpec.copy(
        primaryContainer = Color(0xFF110101),
        onPrimaryContainer = Color(0xFF110102),
        secondaryContainer = Color(0xFF220201),
        onSecondaryContainer = Color(0xFF220202),
        tertiaryContainer = Color(0xFF330301),
        onTertiaryContainer = Color(0xFF330302),
    )

    private fun assertFixedRolesMatchContainers(scheme: ColorScheme, spec: ColorSchemeSpec) {
        assertEquals(spec.primaryContainer, scheme.primaryFixed)
        assertEquals(spec.primaryContainer, scheme.primaryFixedDim)
        assertEquals(spec.onPrimaryContainer, scheme.onPrimaryFixed)
        assertEquals(spec.onPrimaryContainer, scheme.onPrimaryFixedVariant)
        assertEquals(spec.secondaryContainer, scheme.secondaryFixed)
        assertEquals(spec.secondaryContainer, scheme.secondaryFixedDim)
        assertEquals(spec.onSecondaryContainer, scheme.onSecondaryFixed)
        assertEquals(spec.onSecondaryContainer, scheme.onSecondaryFixedVariant)
        assertEquals(spec.tertiaryContainer, scheme.tertiaryFixed)
        assertEquals(spec.tertiaryContainer, scheme.tertiaryFixedDim)
        assertEquals(spec.onTertiaryContainer, scheme.onTertiaryFixed)
        assertEquals(spec.onTertiaryContainer, scheme.onTertiaryFixedVariant)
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
