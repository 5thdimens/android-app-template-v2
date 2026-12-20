package com.template.uikit.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.test.platform.app.InstrumentationRegistry
import com.template.uikit.R
import com.template.uikit.component.Button
import com.template.uikit.component.captureComposeRoot
import com.template.uikit.component.ButtonVariant
import com.template.uikit.component.Text
import com.template.uikit.component.TextRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * On-device end-to-end conformance test for the Breeze design system.
 *
 * Unlike the JVM spec-diff test, this renders the real [Theme] and real
 * `:ui-kit` components on a physical device and verifies:
 *  1. the resolved semantic tokens (colors/typography/spacing/status/motion),
 *  2. the *rendered pixels* of color swatches and pill buttons equal the
 *     Stitch-specified hex values (container colors sampled from the
 *     captured bitmap, tolerance ≤3/channel),
 *  3. the Figtree font resources are packaged in the APK and loadable,
 *  4. the dark scheme branch resolves to the Stitch Breeze Dark ramp,
 *  5. a swapped AppThemeDefinition renders its own scheme (switchable seam).
 *
 * Expected values come from the Stitch project fixture semantics
 * (Palette/spec properties); see BreezeThemeConformanceTest for the
 * fixture-diff half of the gate.
 */
@OptIn(ExperimentalComposeUiApi::class)
// Robolectric port (pass 29): host JVM runner, NATIVE graphics for
// real pixel rasterization via PixelCaptureTestSupport.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w800dp-h1200dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BreezeDesignSystemE2ETest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var capturedScheme: androidx.compose.material3.ColorScheme? = null
    private var capturedTypography: androidx.compose.material3.Typography? = null
    private var capturedStatus: StatusColors? = null
    private var capturedSpacing: Spacing? = null
    private var capturedMotion: Motion? = null
    private var capturedShapes: androidx.compose.material3.Shapes? = null

    @Composable
    private fun CaptureTokens() {
        capturedScheme = Theme.colors
        capturedTypography = Theme.typography
        capturedStatus = Theme.statusColors
        capturedSpacing = Theme.spacing
        capturedMotion = Theme.motion
        capturedShapes = Theme.shapes
    }

    private fun channelDiff(a: Int, b: Int): Int {
        val dr = abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF))
        val dg = abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF))
        val db = abs((a and 0xFF) - (b and 0xFF))
        return maxOf(dr, dg, db)
    }

    /**
     * Samples a rendered node from a root bitmap. [boundsInRoot] may be in
     * px or dp depending on platform version, so coordinates are scaled by
     * bitmapWidth/rootWidth. Returns the centre pixel for swatches, or the
     * first matching pixel along the centre row for [searchRow] (buttons,
     * whose centres carry label glyphs).
     */
    private fun sample(
        bitmap: android.graphics.Bitmap,
        tag: String,
        expected: Color,
        searchRow: Boolean = false,
    ): Int {
        val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
        val rootBounds = composeRule.onNodeWithTag("swatches").fetchSemanticsNode().boundsInRoot
        val scaleX = bitmap.width.toFloat() / rootBounds.right.coerceAtLeast(1f)
        val scaleY = bitmap.height.toFloat() /
            composeRule.onNodeWithTag("swatches").fetchSemanticsNode().boundsInRoot.bottom
                .coerceAtLeast(1f)
        val b = node.boundsInRoot
        val left = (b.left * scaleX).toInt().coerceIn(0, bitmap.width - 1)
        val right = (b.right * scaleX).toInt().coerceIn(left + 1, bitmap.width)
        val top = (b.top * scaleY).toInt().coerceIn(0, bitmap.height - 1)
        val bottom = (b.bottom * scaleY).toInt().coerceIn(top + 1, bitmap.height)
        val expectedArgb = expected.toArgb()
        if (searchRow) {
            val midY = (top + bottom) / 2
            var firstPixel = bitmap.getPixel(left, midY)
            for (x in left until right) {
                val px = bitmap.getPixel(x, midY)
                if (channelDiff(px, expectedArgb) <= 3) return px
                if (x == left) firstPixel = px
            }
            return firstPixel
        }
        val cx = (left + right) / 2
        val cy = (top + bottom) / 2
        return bitmap.getPixel(cx, cy)
    }

    private fun assertSwatch(tag: String, expected: Color, bitmap: android.graphics.Bitmap, searchRow: Boolean = false) {
        val actual = sample(bitmap, tag, expected, searchRow)
        val diff = channelDiff(actual, expected.toArgb())
        assertTrue(
            "swatch $tag: expected #%06X rendered, got #%06X (channel diff $diff)".format(
                expected.toArgb() and 0xFFFFFF,
                actual and 0xFFFFFF,
            ),
            diff <= 3,
        )
    }

    @Test
    fun lightThemeTokensAndRenderedPixelsMatchStitchSpec() {
        composeRule.setContent {
            Theme(darkTheme = false) {
                CaptureTokens()
                Column(modifier = Modifier.testTag("swatches")) {
                    Box(
                        Modifier.size(56.dp).testTag("sw-primary")
                            .background(Theme.colors.primary),
                    )
                    Box(
                        Modifier.size(56.dp).testTag("sw-primary-container")
                            .background(Theme.colors.primaryContainer),
                    )
                    Box(
                        Modifier.size(56.dp).testTag("sw-secondary")
                            .background(Theme.colors.secondary),
                    )
                    Box(
                        Modifier.size(56.dp).testTag("sw-tertiary")
                            .background(Theme.colors.tertiary),
                    )
                    Box(
                        Modifier.size(56.dp).testTag("sw-error")
                            .background(Theme.colors.error),
                    )
                    Box(
                        Modifier.size(56.dp).testTag("sw-surface-variant")
                            .background(Theme.colors.surfaceVariant),
                    )
                    Box(
                        Modifier.size(56.dp).testTag("sw-success-container")
                            .background(Theme.statusColors.successContainer),
                    )
                    Box(
                        Modifier.size(56.dp).testTag("sw-warning-container")
                            .background(Theme.statusColors.warningContainer),
                    )
                    Button(
                        text = "Primary action",
                        onClick = {},
                        modifier = Modifier.testTag("btn-primary"),
                    )
                    Button(
                        text = "Delete",
                        onClick = {},
                        variant = ButtonVariant.DESTRUCTIVE,
                        modifier = Modifier.testTag("btn-danger"),
                    )
                    Text(
                        text = "FieldSync",
                        role = TextRole.DISPLAY_LARGE,
                        modifier = Modifier.testTag("txt-display"),
                    )
                }
            }
        }
        composeRule.onNodeWithTag("sw-primary").assertExists()
        composeRule.onNodeWithTag("txt-display").assertExists()

        composeRule.runOnIdle {
            val scheme = capturedScheme!!
            assertEquals(Palette.Primary, scheme.primary)
            assertEquals(Palette.PrimarySoft, scheme.primaryContainer)
            assertEquals(Palette.Secondary, scheme.secondary)
            assertEquals(Palette.Tertiary, scheme.tertiary)
            assertEquals(Palette.Danger, scheme.error)
            assertEquals(Palette.Surface2, scheme.surfaceVariant)
            assertEquals(Palette.Line, scheme.outline)
            assertEquals(Palette.SuccessSoft, capturedStatus!!.successContainer)
            assertEquals(Palette.WarningSoft, capturedStatus!!.warningContainer)
            assertEquals(32f, capturedTypography!!.displayLarge.fontSize.value)
            assertEquals(
                BreezeFontFamily,
                capturedTypography!!.displayLarge.fontFamily,
            )
            assertEquals(16.dp, capturedSpacing!!.lg)
            assertEquals(28.dp, capturedSpacing!!.section)
            assertEquals(120, capturedMotion!!.stateChangeMs)
            assertEquals(220, capturedMotion!!.surfaceEnterMs)
        }

        val bitmap = captureComposeRoot(composeRule.activity)
        assertSwatch("sw-primary", Palette.Primary, bitmap)
        assertSwatch("sw-primary-container", Palette.PrimarySoft, bitmap)
        assertSwatch("sw-secondary", Palette.Secondary, bitmap)
        assertSwatch("sw-tertiary", Palette.Tertiary, bitmap)
        assertSwatch("sw-error", Palette.Danger, bitmap)
        assertSwatch("sw-surface-variant", Palette.Surface2, bitmap)
        assertSwatch("sw-success-container", Palette.SuccessSoft, bitmap)
        assertSwatch("sw-warning-container", Palette.WarningSoft, bitmap)
        assertSwatch("btn-primary", Palette.Primary, bitmap, searchRow = true)
        assertSwatch("btn-danger", Palette.Danger, bitmap, searchRow = true)
    }

    @Test
    fun definitionOverrideSwitchesRenderedScheme() {
        // Proves the switchable-theme seam end-to-end (rendered pixels,
        // not just resolution): a copied definition differing in
        // colour, typography, shapes, spacing and status colours
        // renders all of them through the same Theme root and real
        // components feature code uses — no feature edits needed to
        // swap brands, and no Breeze value leaks through.
        val fakeBlue = Color(0xFF0000FF)
        val fakeGreen = Color(0xFF00FF00)
        val fakeDefinition = BreezeThemeDefinition.copy(
            darkColorScheme = BreezeDarkColorScheme.copy(primary = fakeBlue),
            typography = BreezeTypography.copy(
                bodyMedium = BreezeTypography.bodyMedium.copy(fontSize = 22.sp),
            ),
            shapes = androidx.compose.material3.Shapes(medium = RoundedCornerShape(4.dp)),
            spacing = BreezeThemeDefinition.spacing.copy(xl = 40.dp),
            darkStatusColors = DarkStatusColors.copy(success = fakeGreen),
        )
        composeRule.setContent {
            Theme(definition = fakeDefinition, darkTheme = true) {
                CaptureTokens()
                Column(modifier = Modifier.testTag("swatches")) {
                    Box(
                        Modifier.size(56.dp).testTag("sw-fake-primary")
                            .background(Theme.colors.primary),
                    )
                    Button(text = "Fake brand", onClick = {}, modifier = Modifier.testTag("btn-fake"))
                }
            }
        }
        composeRule.runOnIdle {
            assertEquals(fakeBlue, capturedScheme!!.primary)
            assertEquals(22.sp, capturedTypography!!.bodyMedium.fontSize)
            assertEquals(RoundedCornerShape(4.dp), capturedShapes!!.medium)
            assertEquals(40.dp, capturedSpacing!!.xl)
            assertEquals(fakeGreen, capturedStatus!!.success)
        }
        val bitmap = captureComposeRoot(composeRule.activity)
        // sample() keys off the "swatches" root tag; wrap assert manually:
        val node = composeRule.onNodeWithTag("sw-fake-primary").fetchSemanticsNode()
        val b = node.boundsInRoot
        val cx = (b.left + b.right).toInt() / 2
        val cy = (b.top + b.bottom).toInt() / 2
        val scaleX = bitmap.width.toFloat() / composeRule.onRoot().fetchSemanticsNode().boundsInRoot.width
        val scaleY = bitmap.height.toFloat() / composeRule.onRoot().fetchSemanticsNode().boundsInRoot.height
        val px = bitmap.getPixel((cx * scaleX).toInt().coerceIn(0, bitmap.width - 1), (cy * scaleY).toInt().coerceIn(0, bitmap.height - 1))
        val diff = channelDiff(px, fakeBlue.toArgb())
        assertTrue("fake-definition swatch: channel diff $diff", diff <= 3)
        // The real component follows the fake definition too.
        assertSwatch("btn-fake", fakeBlue, bitmap, searchRow = true)
    }

    @Test
    fun figtreeFontResourcesArePackagedAndLoadable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fontIds = listOf(
            R.font.figtree_regular,
            R.font.figtree_medium,
            R.font.figtree_semibold,
            R.font.figtree_bold,
            R.font.figtree_extrabold,
        )
        for (id in fontIds) {
            val bytes = context.resources.openRawResource(id).use { input ->
                ByteArray(4).also { input.read(it) }
            }
            // TrueType outline table version 0x00010000.
            assertEquals(
                "font resource $id is not a TrueType font",
                0x00010000,
                (bytes[0].toInt() and 0xFF shl 24) or
                    (bytes[1].toInt() and 0xFF shl 16) or
                    (bytes[2].toInt() and 0xFF shl 8) or
                    (bytes[3].toInt() and 0xFF),
            )
        }
    }

    @Test
    fun darkThemeResolvesStitchDarkRampOnDevice() {
        composeRule.setContent {
            Theme(darkTheme = true) {
                CaptureTokens()
                Column(modifier = Modifier.testTag("swatches")) {
                    Box(
                        Modifier.size(56.dp).testTag("sw-dark-bg")
                            .background(Theme.colors.background),
                    )
                    Box(
                        Modifier.size(56.dp).testTag("sw-dark-surface")
                            .background(Theme.colors.surface),
                    )
                    Box(
                        Modifier.size(56.dp).testTag("sw-dark-primary")
                            .background(Theme.colors.primary),
                    )
                }
            }
        }
        composeRule.runOnIdle {
            assertEquals(Palette.DarkBackground, capturedScheme!!.background)
            assertEquals(Palette.DarkSurface, capturedScheme!!.surface)
            assertEquals(Palette.Primary, capturedScheme!!.primary)
        }
        val bitmap = captureComposeRoot(composeRule.activity)
        assertSwatch("sw-dark-bg", Palette.DarkBackground, bitmap)
        assertSwatch("sw-dark-surface", Palette.DarkSurface, bitmap)
        assertSwatch("sw-dark-primary", Palette.Primary, bitmap)
    }
}
