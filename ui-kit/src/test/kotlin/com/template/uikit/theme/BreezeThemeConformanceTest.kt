package com.template.uikit.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Properties

/**
 * Conformance gate: diffs the implementation in this module against the
 * Stitch-extracted specification fixture
 * (`src/test/resources/breeze_spec.properties`, from Stitch project
 * 9404398787114819956 — light Breeze asset node_6348944191757511864 and
 * Breeze Dark asset node_8638609753771344532 via MCP).
 *
 * This test never hardcodes expected design values itself — every
 * expectation comes from the fixture, so a Stitch-side change surfaces as
 * a fixture-vs-code diff here instead of silent drift. All mismatches are
 * collected and reported together.
 */
class BreezeThemeConformanceTest {

    private val spec: Properties = Properties().apply {
        val loader = javaClass.classLoader
            ?: Thread.currentThread().contextClassLoader
            ?: ClassLoader.getSystemClassLoader()
        val stream = loader.getResourceAsStream("breeze_spec.properties")
        requireNotNull(stream) { "breeze_spec.properties missing from test classpath" }
        stream.use { load(it) }
    }

    private val mismatches = mutableListOf<String>()

    private fun check(what: String, expected: Any?, actual: Any?) {
        if (expected != actual) {
            mismatches += "$what: spec=$expected actual=$actual"
        }
    }

    private fun hex(color: Color): String =
        "#" + String.format("%06X", color.toArgb() and 0xFFFFFF)

    @Test fun paletteMatchesStitchColorsExactly() {
        val paletteBySpecId: Map<String, Color> = mapOf(
            "background" to Palette.Background,
            "on-background" to Palette.OnBackground,
            "danger" to Palette.Danger,
            "on-danger" to Palette.OnDanger,
            "danger-soft" to Palette.DangerSoft,
            "ink" to Palette.Ink,
            "ink-2" to Palette.Ink2,
            "ink-3" to Palette.Ink3,
            "inverse" to Palette.Inverse,
            "on-inverse" to Palette.OnInverse,
            "line" to Palette.Line,
            "line-2" to Palette.Line2,
            "primary" to Palette.Primary,
            "on-primary" to Palette.OnPrimary,
            "primary-soft" to Palette.PrimarySoft,
            "on-primary-soft" to Palette.OnPrimarySoft,
            "secondary" to Palette.Secondary,
            "on-secondary" to Palette.OnSecondary,
            "secondary-soft" to Palette.SecondarySoft,
            "on-secondary-soft" to Palette.OnSecondarySoft,
            "success" to Palette.Success,
            "on-success" to Palette.OnSuccess,
            "success-soft" to Palette.SuccessSoft,
            "surface" to Palette.Surface,
            "on-surface" to Palette.OnSurface,
            "surface-2" to Palette.Surface2,
            "on-surface-2" to Palette.OnSurface2,
            "surface-3" to Palette.Surface3,
            "tertiary" to Palette.Tertiary,
            "on-tertiary" to Palette.OnTertiary,
            "tertiary-soft" to Palette.TertiarySoft,
            "on-tertiary-soft" to Palette.OnTertiarySoft,
            "warning" to Palette.Warning,
            "on-warning" to Palette.OnWarning,
            "warning-soft" to Palette.WarningSoft,
        )
        for ((id, color) in paletteBySpecId) {
            val expected = spec.getProperty("color.$id")
                ?: fail("fixture missing color.$id")
            check("color.$id", expected.uppercase(), hex(color))
        }
        // Semantic roles must actually consume the spec colours (not just
        // sit in the palette): the success/warning status slots included.
        check("scheme.primary", spec.getProperty("color.primary"), hex(BreezeLightColorScheme.primary))
        check(
            "scheme.primaryContainer",
            spec.getProperty("color.primary-soft"),
            hex(BreezeLightColorScheme.primaryContainer),
        )
        check("scheme.error", spec.getProperty("color.danger"), hex(BreezeLightColorScheme.error))
        check("scheme.background", spec.getProperty("color.background"), hex(BreezeLightColorScheme.background))
        check("scheme.outline", spec.getProperty("color.line"), hex(BreezeLightColorScheme.outline))
        check("status.success", spec.getProperty("color.success"), hex(LightStatusColors.success))
        check("status.onSuccess", spec.getProperty("color.on-success"), hex(LightStatusColors.onSuccess))
        check(
            "status.successContainer",
            spec.getProperty("color.success-soft"),
            hex(LightStatusColors.successContainer),
        )
        check("status.warning", spec.getProperty("color.warning"), hex(LightStatusColors.warning))
        check("status.onWarning", spec.getProperty("color.on-warning"), hex(LightStatusColors.onWarning))
        check(
            "status.warningContainer",
            spec.getProperty("color.warning-soft"),
            hex(LightStatusColors.warningContainer),
        )
        assertNoMismatches()
    }

    @Test fun darkPaletteMatchesStitchDarkColorsExactly() {
        val paletteBySpecId: Map<String, Color> = mapOf(
            "background" to Palette.DarkBackground,
            "on-background" to Palette.DarkOnSurface,
            "danger" to Palette.DarkDanger,
            "on-danger" to Palette.DarkOnDanger,
            "danger-soft" to Palette.DarkDangerSoft,
            "ink" to Palette.DarkInk,
            "ink-2" to Palette.DarkInk2,
            "ink-3" to Palette.DarkInk3,
            "inverse" to Palette.DarkInverse,
            "on-inverse" to Palette.DarkOnInverse,
            "line" to Palette.DarkLine,
            "line-2" to Palette.DarkLine2,
            "primary" to Palette.Primary,
            "on-primary" to Palette.OnPrimary,
            "primary-soft" to Palette.DarkPrimarySoft,
            "on-primary-soft" to Palette.DarkOnPrimarySoft,
            "secondary" to Palette.DarkSecondary,
            "on-secondary" to Palette.DarkOnSecondary,
            "secondary-soft" to Palette.DarkSecondarySoft,
            "on-secondary-soft" to Palette.DarkOnSecondarySoft,
            "success" to Palette.DarkSuccess,
            // Derived in fixture (Stitch fg == value; see fixture header).
            "on-success" to Palette.DarkOnSuccess,
            "success-soft" to Palette.DarkSuccessSoft,
            "surface" to Palette.DarkSurface,
            "on-surface" to Palette.DarkOnSurface,
            "surface-2" to Palette.DarkSurface2,
            "on-surface-2" to Palette.DarkInk,
            "surface-3" to Palette.DarkSurface3,
            "tertiary" to Palette.DarkTertiary,
            "on-tertiary" to Palette.DarkOnTertiary,
            "tertiary-soft" to Palette.DarkTertiarySoft,
            "on-tertiary-soft" to Palette.DarkOnTertiarySoft,
            "warning" to Palette.DarkWarning,
            "on-warning" to Palette.DarkOnWarning,
            "warning-soft" to Palette.DarkWarningSoft,
        )
        for ((id, color) in paletteBySpecId) {
            val expected = spec.getProperty("dark.color.$id")
                ?: fail("fixture missing dark.color.$id")
            check("dark.color.$id", expected.uppercase(), hex(color))
        }
        // Semantic dark roles must consume the spec colours.
        check("dark.scheme.primary", spec.getProperty("dark.color.primary"), hex(BreezeDarkColorScheme.primary))
        check(
            "dark.scheme.primaryContainer",
            spec.getProperty("dark.color.primary-soft"),
            hex(BreezeDarkColorScheme.primaryContainer),
        )
        check("dark.scheme.secondary", spec.getProperty("dark.color.secondary"), hex(BreezeDarkColorScheme.secondary))
        check("dark.scheme.tertiary", spec.getProperty("dark.color.tertiary"), hex(BreezeDarkColorScheme.tertiary))
        check("dark.scheme.error", spec.getProperty("dark.color.danger"), hex(BreezeDarkColorScheme.error))
        check("dark.scheme.background", spec.getProperty("dark.color.background"), hex(BreezeDarkColorScheme.background))
        check("dark.scheme.surface", spec.getProperty("dark.color.surface"), hex(BreezeDarkColorScheme.surface))
        check("dark.scheme.outline", spec.getProperty("dark.color.line"), hex(BreezeDarkColorScheme.outline))
        check("dark.status.success", spec.getProperty("dark.color.success"), hex(DarkStatusColors.success))
        check("dark.status.onSuccess", spec.getProperty("dark.color.on-success"), hex(DarkStatusColors.onSuccess))
        check(
            "dark.status.successContainer",
            spec.getProperty("dark.color.success-soft"),
            hex(DarkStatusColors.successContainer),
        )
        check("dark.status.warning", spec.getProperty("dark.color.warning"), hex(DarkStatusColors.warning))
        check("dark.status.onWarning", spec.getProperty("dark.color.on-warning"), hex(DarkStatusColors.onWarning))
        check(
            "dark.status.warningContainer",
            spec.getProperty("dark.color.warning-soft"),
            hex(DarkStatusColors.warningContainer),
        )
        assertNoMismatches()
    }

    @Test fun typographyMatchesStitchTypeScaleExactly() {
        val roles: Map<String, androidx.compose.ui.text.TextStyle> = mapOf(
            "display-lg" to BreezeTypography.displayLarge,
            "headline-lg" to BreezeTypography.headlineLarge,
            "headline-md" to BreezeTypography.headlineMedium,
            "title-lg" to BreezeTypography.titleLarge,
            "title-md" to BreezeTypography.titleMedium,
            "body-lg" to BreezeTypography.bodyLarge,
            "body-md" to BreezeTypography.bodyMedium,
            "body-sm" to BreezeTypography.bodySmall,
            "label-lg" to BreezeTypography.labelLarge,
            "label-md" to BreezeTypography.labelMedium,
            "label-sm" to BreezeTypography.labelSmall,
        )
        for ((id, style) in roles) {
            val raw = spec.getProperty("type.$id.size") ?: fail("fixture missing type.$id")
            val parts = raw.split("|")
            val size = parts[0].removeSuffix("px").toDouble()
            val lineHeight = parts[1].removeSuffix("px").toDouble()
            val weight = parts[2].toInt()
            val tracking = parts[3].removeSuffix("px").toDouble()
            check("type.$id.fontSize", size.sp, style.fontSize)
            check("type.$id.lineHeight", lineHeight.sp, style.lineHeight)
            val expectedWeight = when (weight) {
                400 -> FontWeight.Normal
                600 -> FontWeight.SemiBold
                700 -> FontWeight.Bold
                800 -> FontWeight.ExtraBold
                else -> fail("unmapped spec weight $weight for type.$id")
            }
            check("type.$id.fontWeight", expectedWeight, style.fontWeight)
            check("type.$id.letterSpacing", tracking.sp, style.letterSpacing)
            check("type.$id.fontFamily", BreezeFontFamily, style.fontFamily)
        }
        assertNoMismatches()
    }

    @Test fun spacingMatchesStitchGuttersExactly() {
        val spacing = Spacing()
        val bySpecId = mapOf(
            "gutter-xs" to spacing.xs,
            "gutter-sm" to spacing.sm,
            "gutter-md" to spacing.md,
            "gutter-lg" to spacing.lg,
            "gutter-xl" to spacing.xl,
            "section" to spacing.section,
            "page-margin" to spacing.pageMargin,
        )
        for ((id, actual) in bySpecId) {
            val expectedPx = (spec.getProperty("spacing.$id") ?: fail("fixture missing spacing.$id"))
                .removeSuffix("px").toDouble()
            check("spacing.$id", expectedPx.dp, actual)
        }
        assertNoMismatches()
    }

    @Test fun shapesMatchStitchRadiusMapping() {
        fun cornerDp(specPx: Double): RoundedCornerShape =
            RoundedCornerShape(specPx.dp)

        fun specDp(key: String): Double =
            (spec.getProperty("radius.$key") ?: fail("fixture missing radius.$key"))
                .removeSuffix("px").toDouble()

        // stitch1 FieldSyncShapes mapping: sm=extraSmall=small=10,
        // DEFAULT/md=medium=14, lg=large=18, xl=extraLarge=24.
        check("radius.sm->extraSmall", cornerDp(specDp("sm")), BreezeShapes.extraSmall)
        check("radius.sm->small", cornerDp(specDp("sm")), BreezeShapes.small)
        check("radius.DEFAULT->medium", cornerDp(specDp("DEFAULT")), BreezeShapes.medium)
        check("radius.md->medium", cornerDp(specDp("md")), BreezeShapes.medium)
        check("radius.lg->large", cornerDp(specDp("lg")), BreezeShapes.large)
        check("radius.xl->extraLarge", cornerDp(specDp("xl")), BreezeShapes.extraLarge)
        // radius.full=9999px is realised as CircleShape by the Button/Chip
        // wrappers (asserted in the on-device E2E pixel test). The spec
        // token itself is pinned here so a fixture edit is deliberate:
        check("radius.full spec value", 9999.0, specDp("full"))
        assertNoMismatches()
    }

    @Test fun motionMatchesStitchDurationsExactly() {
        val motion = Motion()
        fun specMs(key: String): Int =
            (spec.getProperty("motion.$key") ?: fail("fixture missing motion.$key"))
                .removeSuffix("ms").toInt()
        check("motion.state-change", specMs("state-change"), motion.stateChangeMs)
        check("motion.surface-enter", specMs("surface-enter"), motion.surfaceEnterMs)
        check("motion.surface-exit", specMs("surface-exit"), motion.surfaceExitMs)
        assertNoMismatches()
    }

    private fun fail(message: String): Nothing = throw AssertionError(message)

    private fun assertNoMismatches() {
        assertTrue(
            "Breeze implementation drifts from the Stitch spec fixture:\n" +
                mismatches.joinToString("\n"),
            mismatches.isEmpty(),
        )
        mismatches.clear()
    }
}
