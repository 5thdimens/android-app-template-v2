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
 * Dialog windows live outside the compose-root capture, so those
 * shots/asserts go through UiAutomator full-screen screenshots.
 */
@OptIn(ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class BreezeVisualParityTest {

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
    // Field Inputs specimen
    // ------------------------------------------------------------------

    @Test
    fun fieldsLight_parity() = fieldsParity(dark = false, name = "fields-light")

    @Test
    fun fieldsDark_parity() = fieldsParity(dark = true, name = "fields-dark")

    private fun fieldsParity(dark: Boolean, name: String) {
        composeRule.setContent {
            Theme(darkTheme = dark) {
                capturedScheme = Theme.colors
                capturedStatus = Theme.statusColors
                Column(
                    verticalArrangement = Arrangement.spacedBy(Theme.spacing.md),
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Theme.colors.background)
                        .padding(Theme.spacing.lg),
                ) {
                    TextField(
                        value = "", onValueChange = {},
                        placeholder = "e.g. North Ridge Plot 12",
                        modifier = Modifier.testTag("f_idle"),
                    )
                    TextField(
                        value = "Grid Sector 4", onValueChange = {},
                        forceFocusedStyle = true,
                        modifier = Modifier.testTag("f_focus"),
                    )
                    TextField(
                        value = "142", onValueChange = {}, isError = true,
                        supportingText = "Value must be between 0% and 100%",
                        modifier = Modifier.testTag("f_error"),
                    )
                    TextField(
                        value = "PLOT-04-B", onValueChange = {}, isSuccess = true,
                        supportingText = "Plot identifier verified in registry",
                        modifier = Modifier.testTag("f_success"),
                    )
                    DecimalField(
                        value = "74.5", onValueChange = {},
                        modifier = Modifier.testTag("f_unit"),
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val scheme = capturedScheme!!
        val status = capturedStatus!!
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        savePng(name, bitmap)

        // Idle fill: surface-2; focused fill lifts to surface.
        assertPixel("idle fill ($name)", pixelIn(bitmap, "f_idle", 6f), scheme.surfaceVariant)
        assertPixel("focused fill ($name)", pixelIn(bitmap, "f_focus", 6f), scheme.surface)
        // Error fill: danger-soft at the mode alpha over the background.
        val expectedError = blend(scheme.errorContainer, status.errorFieldFillAlpha, scheme.background)
        assertPixel("error fill ($name)", pixelIn(bitmap, "f_error", 6f), expectedError, tolerance = 8)
        // Success border: sample the 1.5dp left border at mid-height.
        assertPixel("success border ($name)", pixelIn(bitmap, "f_success", 0.75f), status.success)
        // Idle field has no border: 0.75dp inside the left edge is the fill.
        assertPixel("idle no-border ($name)", pixelIn(bitmap, "f_idle", 0.75f), scheme.surfaceVariant)
    }

    // ------------------------------------------------------------------
    // Snackbars specimen
    // ------------------------------------------------------------------

    @Test
    fun snackbarsLight_parity() = snackbarsParity(dark = false, name = "snackbars-light")

    @Test
    fun snackbarsDark_parity() = snackbarsParity(dark = true, name = "snackbars-dark")

    private fun snackbarsParity(dark: Boolean, name: String) {
        composeRule.setContent {
            Theme(darkTheme = dark) {
                capturedScheme = Theme.colors
                capturedStatus = Theme.statusColors
                Column(
                    verticalArrangement = Arrangement.spacedBy(Theme.spacing.md),
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Theme.colors.background)
                        .padding(Theme.spacing.lg),
                ) {
                    Snackbar(
                        message = "Draft saved for Grid Sector 4",
                        actionLabel = "Undo", onAction = {},
                        modifier = Modifier.testTag("s_default"),
                    )
                    Snackbar(
                        message = "12 records synced to server",
                        showDismiss = true, onDismiss = {},
                        dismissContentDescription = "Dismiss",
                        severity = SnackbarSeverity.SUCCESS,
                        modifier = Modifier.testTag("s_success"),
                    )
                    Snackbar(
                        message = "Offline — 3 surveys queued",
                        actionLabel = "Retry", onAction = {},
                        severity = SnackbarSeverity.WARNING,
                        modifier = Modifier.testTag("s_warning"),
                    )
                    Snackbar(
                        message = "Upload failed — GPS lock lost",
                        actionLabel = "Retry", onAction = {},
                        severity = SnackbarSeverity.ERROR,
                        modifier = Modifier.testTag("s_error"),
                    )
                    Snackbar(
                        message = "Heads up — new guidance available",
                        actionLabel = "Details", onAction = {},
                        severity = SnackbarSeverity.INFO,
                        modifier = Modifier.testTag("s_info"),
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val scheme = capturedScheme!!
        val status = capturedStatus!!
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        savePng(name, bitmap)

        // Card fill is surface for every severity (sample inside the
        // 16dp padding start of the default card, away from text).
        assertPixel("default card ($name)", pixelIn(bitmap, "s_default", 6f), scheme.surface)
        assertPixel("error card ($name)", pixelIn(bitmap, "s_error", 6f), scheme.surface)
        // Soft tiles: 16dp padding + 4dp into the 32dp circle.
        assertPixel("success tile ($name)", pixelIn(bitmap, "s_success", 20f), status.successContainer)
        assertPixel("warning tile ($name)", pixelIn(bitmap, "s_warning", 20f), status.warningContainer)
        assertPixel("error tile ($name)", pixelIn(bitmap, "s_error", 20f), scheme.errorContainer)
        // Action pills (label centres carry glyphs — row search).
        assertRowContains(bitmap, "Undo", 0, scheme.primary)
        assertRowContains(bitmap, "Retry", 0, status.warningContainer)
        assertRowContains(bitmap, "Retry", 1, scheme.errorContainer)
        // INFO has no specimen example; extrapolated soft tile/pill.
        assertPixel("info tile ($name)", pixelIn(bitmap, "s_info", 20f), scheme.secondaryContainer)
        assertRowContains(bitmap, "Details", 0, scheme.secondaryContainer)
    }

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

    @Test
    fun fieldsExtendedA_parity() = fieldsExtendedA(dark = false, name = "fields-extended-a-light")

    @Test
    fun fieldsExtendedADark_parity() = fieldsExtendedA(dark = true, name = "fields-extended-a-dark")

    private fun fieldsExtendedA(dark: Boolean, name: String) {
        composeRule.setContent {
            Theme(darkTheme = dark) {
                capturedScheme = Theme.colors
                capturedStatus = Theme.statusColors
                Column(
                    verticalArrangement = Arrangement.spacedBy(Theme.spacing.md),
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Theme.colors.background)
                        .padding(Theme.spacing.lg),
                ) {
                    SearchField(
                        query = "canopy",
                        onQueryChange = {},
                        placeholder = "Search sector or plot ID...",
                        modifier = Modifier.testTag("x_search"),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(Theme.spacing.md)) {
                        DateField(
                            valueMillis = 1747228800000L,
                            onValueChange = {},
                            label = "Date",
                            placeholder = "Pick date",
                            formatValue = { "2025-05-14" },
                            confirmLabel = "OK",
                            modifier = Modifier
                                .weight(1f)
                                .testTag("x_date"),
                        )
                        TimeField(
                            hour = 14,
                            minute = 32,
                            onTimeChange = { _, _ -> },
                            label = "Time",
                            placeholder = "Pick time",
                            confirmLabel = "OK",
                            modifier = Modifier
                                .weight(1f)
                                .testTag("x_time"),
                        )
                    }
                    TextField(
                        value = "SYNC-2025-0514-04",
                        onValueChange = {},
                        label = "Read-Only",
                        readOnly = true,
                        trailingIcon = Icons.Lock,
                        modifier = Modifier.testTag("x_readonly"),
                    )
                    TextField(
                        value = "Offline cache unavailable",
                        onValueChange = {},
                        label = "Disabled",
                        enabled = false,
                        modifier = Modifier.testTag("x_disabled"),
                    )
                    ExposedDropdownMenu(
                        options = listOf("Deciduous Broadleaf Forest", "Coniferous Evergreen Stand"),
                        selectedIndex = 0,
                        onSelect = {},
                        label = "Select Dropdown",
                    )
                    TextAreaField(
                        value = "Dense understory observed near transect",
                        onValueChange = {},
                        maxLength = 280,
                        label = "Multiline Textarea",
                        placeholder = "Dense understory observed near transect marker B",
                        modifier = Modifier.testTag("x_textarea"),
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val scheme = capturedScheme!!
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        savePng(name, bitmap)
        // Search pill idle fill (surface-2) at its left inset.
        assertPixel("search pill idle", pixelIn(bitmap, "x_search", 6f), scheme.surfaceVariant)
        // Textarea idle fill (surface-2) near its top-left inside corner:
        // sample the shell via the bottom padding band (below text).
        assertPixel("textarea fill", pixelIn(bitmap, "x_textarea", 6f, yDpFromCenter = 30f), scheme.surfaceVariant)
    }

    @Test
    fun fieldsExtendedB_parity() {
        composeRule.setContent {
            Theme {
                capturedScheme = Theme.colors
                capturedStatus = Theme.statusColors
                Column(
                    verticalArrangement = Arrangement.spacedBy(Theme.spacing.md),
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Theme.colors.background)
                        .padding(Theme.spacing.lg),
                ) {
                    var otp by remember { mutableStateOf("4829") }
                    OtpField(
                        value = otp,
                        onValueChange = { otp = it },
                        label = "OTP / Verification Code",
                        modifier = Modifier.testTag("x_otp"),
                    )
                    var hex by remember { mutableStateOf("#F44C26") }
                    ColorField(
                        value = hex,
                        onValueChange = { hex = it },
                        label = "Color Marker Input",
                        suffixLabel = "HEX",
                        modifier = Modifier.testTag("x_color"),
                    )
                    var tags by remember { mutableStateOf(listOf("Oak Canopy", "Sector 4")) }
                    var tagText by remember { mutableStateOf("") }
                    TagInput(
                        tags = tags,
                        onTagsChange = { tags = it },
                        text = tagText,
                        onTextChange = { tagText = it },
                        label = "Multi-Select Tags",
                        placeholder = "Add tag...",
                        removeTagContentDescription = "Remove tag",
                        modifier = Modifier.testTag("x_tags"),
                    )
                    NumericStepper(
                        value = 12,
                        onValueChange = {},
                        decreaseContentDescription = "Decrease",
                        increaseContentDescription = "Increase",
                        modifier = Modifier.testTag("x_stepper"),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Theme.spacing.md),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = true, onClick = null)
                        Checkbox(checked = true, onCheckedChange = {})
                        Switch(checked = true, onCheckedChange = {})
                        Slider(value = 0.75f, onValueChange = {})
                    }
                }
            }
        }
        composeRule.waitForIdle()
        // Focus the first OTP box so the active-box treatment is captured.
        runCatching { composeRule.onNodeWithText("4").performClick() }
        composeRule.waitForIdle()
        val scheme = capturedScheme!!
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        savePng("fields-extended-b-light", bitmap)
        // Color swatch: 12dp horizontal padding + 12dp radius = centre at
        // +24dp from the field shell's left edge (testTag is on the
        // ColorField column: label sits above, shell below; sample at
        // the shell's vertical centre via node centre + label offset).
        assertPixel("color swatch", pixelIn(bitmap, "x_color", 24f, yDpFromCenter = 14f), Color(0xFFF44C26))
        assertTrue(scheme != null)
    }

    @Test
    fun fieldsExtendedC_parity() {
        composeRule.setContent {
            Theme {
                capturedScheme = Theme.colors
                capturedStatus = Theme.statusColors
                val bmp = remember {
                    android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888)
                        .apply { eraseColor(android.graphics.Color.rgb(44, 134, 208)) }
                }
                Column(
                    verticalArrangement = Arrangement.spacedBy(Theme.spacing.md),
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Theme.colors.background)
                        .padding(Theme.spacing.lg),
                ) {
                    ImageField(
                        model = null,
                        onImagePicked = {},
                        onRemove = {},
                        emptyTitle = "Attach site photo or document",
                        emptySubtitle = "JPEG, PNG, or PDF up to 25MB",
                        attachedTitle = "Photo attached",
                        attachedSubtitle = "Tap remove to clear",
                        takePhotoLabel = "Take Photo",
                        chooseFileLabel = "Choose File",
                        removeLabel = "Remove",
                    )
                    FileField(
                        fileName = "transect_notes.pdf",
                        onFilePicked = {},
                        onRemove = {},
                        emptyTitle = "No document attached",
                        emptySubtitle = "PDF up to 25MB",
                        attachedSubtitle = "Attached document",
                        chooseFileLabel = "Choose File",
                        removeLabel = "Remove",
                    )
                    OutlinedTextField(
                        value = "researcher@fieldsync.org",
                        onValueChange = {},
                        label = "Email Address (outlined)",
                        modifier = Modifier.testTag("x_outlined"),
                    )
                    OutlinedTextField(
                        value = "142",
                        onValueChange = {},
                        label = "Outlined error",
                        isError = true,
                        supportingText = "Value must be between 0% and 100%",
                    )
                    ImageField(
                        model = bmp,
                        onImagePicked = {},
                        onRemove = {},
                        emptyTitle = "Attach site photo or document",
                        emptySubtitle = "JPEG, PNG, or PDF up to 25MB",
                        attachedTitle = "Photo attached",
                        attachedSubtitle = "Tap remove to clear",
                        takePhotoLabel = "Take Photo",
                        chooseFileLabel = "Choose File",
                        removeLabel = "Remove",
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        savePng("fields-extended-c-light", bitmap)
        // No dashed dropzone border: no outline-coloured pixels along
        // the top edge of the first dropzone (title sits 12dp inside
        // it); the sample span starts past the header icon.
        val scheme = capturedScheme!!
        val titleTop = composeRule.onNodeWithText("Attach site photo or document")
            .fetchSemanticsNode().boundsInRoot.top
        val (sx, sy) = scaleOf(bitmap)
        val expectedArgb = scheme.outline.toArgb()
        var outlinePixels = 0
        val x0 = (40f * density * sx).toInt().coerceIn(0, bitmap.width - 1)
        val x1 = (bitmap.width - 40f * density * sx).toInt().coerceIn(0, bitmap.width - 1)
        for (dyDp in listOf(-14f, -13f, -12f, -11f, -10f)) {
            val y = ((titleTop + dyDp * density) * sy).toInt().coerceIn(0, bitmap.height - 1)
            for (x in x0..x1) {
                if (channelDiff(bitmap.getPixel(x, y), expectedArgb) <= 3) outlinePixels++
            }
        }
        assertTrue("expected no dashed border pixels on dropzone top edge, found $outlinePixels", outlinePixels == 0)
    }

    private fun assertRowContainsBitmap(bitmap: Bitmap, y: Int, expected: Color, label: String, tolerance: Int = 3) {
        val row = y.coerceIn(0, bitmap.height - 1)
        val expectedArgb = expected.toArgb()
        for (x in 0 until bitmap.width) {
            if (channelDiff(bitmap.getPixel(x, row), expectedArgb) <= tolerance) return
        }
        fail("$label: no pixel on row y=$row matched expected colour")
    }
}
