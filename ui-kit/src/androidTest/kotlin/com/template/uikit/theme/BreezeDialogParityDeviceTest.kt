package com.template.uikit.theme

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.performClick
import com.template.uikit.component.Checkbox
import com.template.uikit.component.ColorField
import com.template.uikit.component.ConfirmDialog
import com.template.uikit.component.DateField
import com.template.uikit.component.DecimalField
import com.template.uikit.component.DialogVariant
import com.template.uikit.component.ExposedDropdownMenu
import com.template.uikit.component.FileField
import com.template.uikit.component.ImageField
import com.template.uikit.component.NumericStepper
import com.template.uikit.component.OtpField
import com.template.uikit.component.OutlinedTextField
import com.template.uikit.component.RadioButton
import com.template.uikit.component.SearchField
import com.template.uikit.component.Slider
import com.template.uikit.component.Snackbar
import com.template.uikit.component.SnackbarSeverity
import com.template.uikit.component.Switch
import com.template.uikit.component.TagInput
import com.template.uikit.component.TextAreaField
import com.template.uikit.component.TextField
import com.template.uikit.component.TimeField
import com.template.uikit.theme.Icons
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device visual parity gate for the Stitch specimen screens (Alert
 * Dialogs / Snackbars / Field Inputs, Breeze light + dark): renders the
 * real components, captures pixels, and asserts the sampled colours
 * equal the Stitch token values (≤3/channel for solids, ≤8 for the
 * alpha-blended error fill). PNGs are written to the test app's
 * external files dir (`parity/`) for pull-and-eyeball review:
 *   adb pull /sdcard/Android/data/com.template.uikit.test/files/parity
 *
 * NOTE (pass 29+): only the dialog specimens remain here; the
 * fields/snackbars/extended parity tests moved to the Robolectric
 * BreezeVisualParityTest in src/test. The disjoint class name keeps
 * JVM vs device reports unambiguous (no test runs in both runners).
 * Dialog windows live outside the compose-root capture, so those
 * shots/asserts go through UiAutomator full-screen screenshots.
 */
@OptIn(ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class BreezeDialogParityDeviceTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var capturedScheme: ColorScheme? = null
    private var capturedStatus: StatusColors? = null

    private val density: Float
        get() = InstrumentationRegistry.getInstrumentation().targetContext
            .resources.displayMetrics.density

    private fun parityDir(): File =
        File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "parity")
            .apply { mkdirs() }

    private fun savePng(name: String, bitmap: Bitmap) {
        val file = File(parityDir(), "$name.png")
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
    }

    private fun channelDiff(a: Int, b: Int): Int {
        val dr = abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF))
        val dg = abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF))
        val db = abs(((a shr 0) and 0xFF) - ((b shr 0) and 0xFF))
        return maxOf(dr, dg, db)
    }

    private fun assertPixel(
        label: String,
        actualArgb: Int,
        expected: Color,
        tolerance: Int = 3,
    ) {
        val diff = channelDiff(actualArgb, expected.toArgb())
        assertTrue(
            "$label: expected ${expected.toArgb().toUInt().toString(16)} " +
                "got ${actualArgb.toUInt().toString(16)} (diff=$diff > $tolerance)",
            diff <= tolerance,
        )
    }

    /** Scales root-composited bounds into captured-bitmap coordinates.
     *  Uses the largest semantics root: focusing a text field (OTP test)
     *  brings up the IME window as a second root, which makes the
     *  single-root lookup fail intermittently. */
    private fun scaleOf(bitmap: Bitmap): Pair<Float, Float> {
        val root = composeRule.onAllNodes(isRoot()).fetchSemanticsNodes()
            .maxByOrNull { it.boundsInRoot.width * it.boundsInRoot.height }
            ?.boundsInRoot
            ?: composeRule.onRoot().fetchSemanticsNode().boundsInRoot
        val sx = if (root.width > 0) bitmap.width / root.width else 1f
        val sy = if (root.height > 0) bitmap.height / root.height else 1f
        return sx to sy
    }

    /** Pixel [xDp]/[yDp] inside the tagged node's bounds (pre-scale dp). */
    private fun pixelIn(bitmap: Bitmap, tag: String, xDp: Float, yDpFromCenter: Float = 0f): Int {
        val (sx, sy) = scaleOf(bitmap)
        val b = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val x = ((b.left + xDp * density) * sx).toInt().coerceIn(0, bitmap.width - 1)
        val y = ((b.center.y + yDpFromCenter * density) * sy).toInt().coerceIn(0, bitmap.height - 1)
        return bitmap.getPixel(x, y)
    }

    /** First pixel matching [expected] along the centre row of the node
     *  showing [text] (occurrence-indexed), widened by [widenDp] each side
     *  — for pills whose centres carry label glyphs. */
    private fun assertRowContains(
        bitmap: Bitmap,
        text: String,
        occurrence: Int,
        expected: Color,
        tolerance: Int = 3,
        widenDp: Float = 28f,
    ) {
        val (sx, sy) = scaleOf(bitmap)
        val b = composeRule.onAllNodesWithText(text)[occurrence]
            .fetchSemanticsNode().boundsInRoot
        val y = (b.center.y * sy).toInt().coerceIn(0, bitmap.height - 1)
        val x0 = ((b.left - widenDp * density) * sx).toInt().coerceAtLeast(0)
        val x1 = ((b.right + widenDp * density) * sx).toInt().coerceAtMost(bitmap.width - 1)
        val expectedArgb = expected.toArgb()
        for (x in x0..x1) {
            if (channelDiff(bitmap.getPixel(x, y), expectedArgb) <= tolerance) return
        }
        fail("row around '$text'[$occurrence] never matched expected colour along y=$y")
    }

    private fun blend(fg: Color, alpha: Float, bg: Color): Color = Color(
        red = fg.red * alpha + bg.red * (1 - alpha),
        green = fg.green * alpha + bg.green * (1 - alpha),
        blue = fg.blue * alpha + bg.blue * (1 - alpha),
    )

    // ------------------------------------------------------------------
    // Alert Dialogs specimen (full-screen UiAutomator capture)
    // ------------------------------------------------------------------

    @Test
    fun dialogInfoLight_parity() = dialogParity(
        dark = false,
        name = "dialog-info-light",
        title = "Sync 12 Pending Records?",
        message = "All verified logs from Grid Sector 4 will be uploaded to the central server.",
        confirm = "Sync Now",
        dismiss = "Cancel",
        variant = DialogVariant.INFO,
        // Stitch SVG disc fill (#1D74F2), not the secondary token.
        heroAssertions = { _, _, _ -> Color(0xFF1D74F2) },
    )

    @Test
    fun dialogErrorDark_parity() = dialogParity(
        dark = true,
        name = "dialog-error-dark",
        title = "Delete Survey #104?",
        message = "This permanently removes the canopy density record and attached site photo.",
        confirm = "Delete",
        dismiss = "Keep",
        variant = DialogVariant.ERROR,
        // Stitch dark SVG disc fill (#F85A53), not the error token.
        heroAssertions = { _, _, _ -> Color(0xFFF85A53) },
    )

    private fun dialogParity(
        dark: Boolean,
        name: String,
        title: String,
        message: String,
        confirm: String,
        dismiss: String?,
        variant: DialogVariant,
        heroDxDp: Float = 18f,
        heroDyDp: Float = -88f,
        heroAssertions: (ColorScheme, Bitmap, android.graphics.Rect) -> Color,
    ) {
        composeRule.setContent {
            Theme(darkTheme = dark) {
                capturedScheme = Theme.colors
                capturedStatus = Theme.statusColors
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Theme.colors.background),
                )
                ConfirmDialog(
                    title = title,
                    message = message,
                    confirmLabel = confirm,
                    onConfirm = {},
                    onDismiss = {},
                    dismissLabel = dismiss,
                    variant = variant,
                )
            }
        }
        composeRule.waitForIdle()
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.waitForIdle()
        Thread.sleep(500)
        val file = File(parityDir(), "$name.png")
        assertTrue("screenshot failed for $name", device.takeScreenshot(file))
        val bitmap = BitmapFactory.decodeFile(file.absolutePath)
            ?: fail("could not decode screenshot $name").let { throw AssertionError("unreachable") }
        val scheme = capturedScheme!!

        val confirmNode = device.findObject(By.text(confirm))
        val dismissNode = dismiss?.let { device.findObject(By.text(it)) }
        val titleNode = device.findObject(By.text(title))
        assertTrue("confirm button not found", confirmNode != null)
        assertTrue("dismiss button not found", dismiss == null || dismissNode != null)
        assertTrue("title not found", titleNode != null)

        // Confirm pill fill (row search across the whole width at the
        // label's centre height — the pill is the only saturated fill).
        val expectedConfirm = if (variant == DialogVariant.ERROR) scheme.error else scheme.primary
        // Tolerance 24: the focused pill in the dialog window carries a
        // Material state-layer overlay (white/black ~10%) over its fill.
        assertRowContainsBitmap(
            bitmap, y = confirmNode.visibleBounds.centerY(),
            expected = expectedConfirm, label = "confirm pill ($name)", tolerance = 24,
        )
        // Dismiss pill fill: surface-2 (dark: surfaceVariant ramp).
        if (dismissNode != null) {
            assertRowContainsBitmap(
                bitmap, y = dismissNode.visibleBounds.centerY(),
                expected = scheme.surfaceVariant, label = "dismiss pill ($name)", tolerance = 24,
            )
        }
        // Card surface just above the title (hero band background).
        val cardX = bitmap.width / 2
        val cardY = (titleNode.visibleBounds.top - 12 * density).toInt()
            .coerceIn(0, bitmap.height - 1)
        assertPixel("dialog card ($name)", bitmap.getPixel(cardX, cardY), scheme.surface)
        // Hero disc: its centre sits 64dp below the 128dp band's top,
        // and the band ends one 24dp content padding above the title —
        // so disc centre ≈ titleTop - 88dp. Sample 18dp right of centre
        // to stay off the white glyph strokes crossing the centre.
        val heroColor = heroAssertions(scheme, bitmap, titleNode.visibleBounds)
        val discX = (cardX + heroDxDp * density).toInt().coerceIn(0, bitmap.width - 1)
        val discY = (titleNode.visibleBounds.top + heroDyDp * density).toInt()
            .coerceIn(0, bitmap.height - 1)
        assertPixel("hero disc ($name)", bitmap.getPixel(discX, discY), heroColor)
    }

    // ------------------------------------------------------------------
    // Extended specimen coverage (second audit pass)
    // ------------------------------------------------------------------

    @Test
    fun dialogWarningLight_parity() = dialogParity(
        dark = false,
        name = "dialog-warning-light",
        title = "Discard Unsaved Entry?",
        message = "Your field notes and GPS coordinates for Grid Sector 4, Phase 2 haven't been saved.",
        confirm = "Discard",
        dismiss = "Keep Editing",
        variant = DialogVariant.WARNING,
        heroDxDp = 8f,
        heroDyDp = -84f,
        // Stitch light SVG triangle fill (#FFB016).
        heroAssertions = { _, _, _ -> Color(0xFFFFB016) },
    )

    @Test
    fun dialogSuccessLight_parity() = dialogParity(
        dark = false,
        name = "dialog-success-light",
        title = "Sector Templates Ready",
        message = "Urban Ecosystem Baseline forms for Grid Sector 4 are now available offline.",
        confirm = "Got It",
        dismiss = null,
        variant = DialogVariant.SUCCESS,
        // Stitch light SVG disc fill (#17B26A).
        heroAssertions = { _, _, _ -> Color(0xFF17B26A) },
    )

    @Test
    fun dialogDefaultLight_parity() = dialogParity(
        dark = false,
        name = "dialog-default-light",
        title = "Enable Offline Sync?",
        message = "Surveys saved while offline will queue locally and upload automatically once connected.",
        confirm = "Confirm",
        dismiss = "Cancel",
        variant = DialogVariant.DEFAULT,
        heroDxDp = 0f,
        heroDyDp = -12f,
        heroAssertions = { scheme, _, _ -> scheme.surface },
    )

    @Test
    fun dialogWarningDark_parity() = dialogParity(
        dark = true,
        name = "dialog-warning-dark",
        title = "Discard Unsaved Entry?",
        message = "Your field notes and GPS coordinates for Grid Sector 4, Phase 2 haven't been saved.",
        confirm = "Discard",
        dismiss = "Keep Editing",
        variant = DialogVariant.WARNING,
        heroDxDp = 8f,
        heroDyDp = -84f,
        // Stitch dark SVG triangle fill (#FFB82E).
        heroAssertions = { _, _, _ -> Color(0xFFFFB82E) },
    )

    @Test
    fun dialogSuccessDark_parity() = dialogParity(
        dark = true,
        name = "dialog-success-dark",
        title = "Sector Templates Ready",
        message = "Urban Ecosystem Baseline forms for Grid Sector 4 are now available offline.",
        confirm = "Got It",
        dismiss = null,
        variant = DialogVariant.SUCCESS,
        // Stitch dark SVG disc fill (#2AD182).
        heroAssertions = { _, _, _ -> Color(0xFF2AD182) },
    )
    private fun assertRowContainsBitmap(bitmap: Bitmap, y: Int, expected: Color, label: String, tolerance: Int = 3) {
        val row = y.coerceIn(0, bitmap.height - 1)
        val expectedArgb = expected.toArgb()
        for (x in 0 until bitmap.width) {
            if (channelDiff(bitmap.getPixel(x, row), expectedArgb) <= tolerance) return
        }
        fail("$label: no pixel on row y=$row matched expected colour")
    }
}
