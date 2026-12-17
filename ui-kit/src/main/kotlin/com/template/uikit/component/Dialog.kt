package com.template.uikit.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet as MaterialModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog as MaterialDialog
import androidx.compose.ui.window.DialogProperties
import com.template.uikit.theme.Icons
import com.template.uikit.theme.ShapeToken
import com.template.uikit.theme.Theme
import com.template.uikit.theme.resolve
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.launch

/**
 * One extra (neutral) button on a [ConfirmDialog], with its own callback.
 * Rendered alongside the confirm button; typically 0–2 per dialog.
 */
data class DialogButtonAction(
    val label: String,
    val onClick: () -> Unit,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
)

/**
 * Semantic variant of a confirmation dialog, mirroring
 * [SnackbarSeverity] naming so variants read the same across
 * notifications: [DEFAULT] plain (no hero), [INFO]/[SUCCESS]/[WARNING]
 * hero glyph in the variant colour, [ERROR] hero glyph + filled
 * destructive-red confirm.
 */
enum class DialogVariant { DEFAULT, INFO, SUCCESS, WARNING, ERROR }

internal fun DialogVariant.toIconOrNull(): Icons? = when (this) {
    DialogVariant.DEFAULT -> null
    DialogVariant.INFO -> Icons.Info
    DialogVariant.SUCCESS -> Icons.CheckCircle
    DialogVariant.WARNING -> Icons.Warning
    DialogVariant.ERROR -> Icons.Error
}

internal fun DialogVariant.toTint(): IconTint = when (this) {
    DialogVariant.DEFAULT -> IconTint.DEFAULT
    DialogVariant.INFO -> IconTint.SECONDARY
    DialogVariant.SUCCESS -> IconTint.SUCCESS
    DialogVariant.WARNING -> IconTint.WARNING
    DialogVariant.ERROR -> IconTint.ERROR
}

/** Solid hero-disc colour per variant (Breeze tokens, never the Stitch
 *  specimen's off-palette illustration hexes). */
@Composable
private fun DialogVariant.heroColor(): Color = when (this) {
    DialogVariant.DEFAULT -> Theme.colors.primary
    DialogVariant.INFO -> Theme.colors.secondary
    DialogVariant.SUCCESS -> Theme.statusColors.success
    DialogVariant.WARNING -> Theme.statusColors.warning
    DialogVariant.ERROR -> Theme.colors.error
}

/**
 * Confirmation dialog (delete confirms, permission rationale, …). Owns
 * only presentation — all copy is caller-supplied, as before. [variant]
 * drives the hero glyph/colour and confirm emphasis ([DialogVariant.ERROR]
 * is a filled destructive confirm, absorbing the old `destructive` flag);
 * an explicit [icon] overrides the variant glyph (tint still follows
 * the variant). Layout follows the Stitch Alert Dialogs specimen:
 * centred surface card, hero band for glyph variants, and dismiss +
 * confirm as equal filled pills in a two-column row (confirm alone
 * spans the row when there is no dismiss label).
 * [extraActions] are additional configurable buttons (each with its own
 * callback), rendered as text buttons above the primary row.
 * Render conditionally (`if (show) ConfirmDialog(...)`) as with the
 * Material original so exit animations run on dismissal.
 */
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dismissLabel: String? = null,
    variant: DialogVariant = DialogVariant.DEFAULT,
    icon: Icons? = null,
    // For async confirms the caller keeps the dialog up and disables the
    // buttons while in flight instead of racing a close-then-call.
    confirmEnabled: Boolean = true,
    dismissEnabled: Boolean = true,
    extraActions: List<DialogButtonAction> = emptyList(),
    // False makes the dialog non-dismissible by back press / scrim tap
    // (in-flight work); the explicit buttons keep working either way.
    dismissOnBackPress: Boolean = true,
    dismissOnClickOutside: Boolean = true,
) {
    // Stitch Alert Dialogs specimen: centred surface card (24dp radius,
    // line-2 hairline, shadow) with a 128dp hero band for glyph variants
    // and a two-column filled-pill button row. Built on the generic
    // window Dialog (not Material AlertDialog) to own that layout; the
    // public contract (dismiss gating, button callbacks) is unchanged.
    MaterialDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = dismissOnBackPress,
            dismissOnClickOutside = dismissOnClickOutside,
        ),
    ) {
        Surface(
            modifier = modifier.widthIn(max = Theme.spacing.dialogMaxWidth),
            color = SurfaceColor.SURFACE,
            shape = ShapeToken.EXTRA_LARGE,
            bordered = true,
            shadowElevation = 6.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                val glyph = icon ?: variant.toIconOrNull()
                if (glyph != null) {
                    DialogHero(variant = variant, glyph = glyph, customIcon = icon != null)
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Theme.spacing.md),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(Theme.spacing.xl),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Theme.spacing.xs),
                    ) {
                        Text(
                            text = title,
                            role = TextRole.TITLE_LARGE,
                            color = TextColor.ON_SURFACE,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Text(
                            text = message,
                            role = TextRole.BODY_MEDIUM,
                            color = TextColor.ON_SURFACE_VARIANT,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                    if (extraActions.isNotEmpty()) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(
                                Theme.spacing.sm,
                                Alignment.End,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            extraActions.forEach { extra ->
                                if (extra.destructive) {
                                    Button(
                                        onClick = extra.onClick,
                                        variant = ButtonVariant.TEXT,
                                        enabled = extra.enabled,
                                    ) {
                                        Text(text = extra.label, role = TextRole.LABEL_LARGE, color = TextColor.ERROR)
                                    }
                                } else {
                                    Button(
                                        text = extra.label,
                                        onClick = extra.onClick,
                                        variant = ButtonVariant.TEXT,
                                        enabled = extra.enabled,
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Theme.spacing.sm),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = Theme.spacing.xs),
                    ) {
                        if (dismissLabel != null) {
                            Button(
                                text = dismissLabel,
                                onClick = onDismiss,
                                variant = ButtonVariant.SURFACE,
                                enabled = dismissEnabled,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Button(
                            text = confirmLabel,
                            onClick = onConfirm,
                            variant = if (variant == DialogVariant.ERROR) {
                                ButtonVariant.DESTRUCTIVE
                            } else {
                                ButtonVariant.PRIMARY
                            },
                            enabled = confirmEnabled,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Hero illustration drawable per variant + mode: the original image
 * resources from the Stitch specimen screens, bundled verbatim (no
 * resizing or re-encoding). Dark is picked
 * from the resolved background luminance so a forced-dark [Theme]
 * gets the dark artwork regardless of the system setting.
 */
@Composable
private fun DialogVariant.heroImageRes(): Int? {
    val bg = Theme.colors.background
    val dark = (0.299f * bg.red + 0.587f * bg.green + 0.114f * bg.blue) < 0.5f
    return when (this) {
        DialogVariant.DEFAULT -> null
        DialogVariant.INFO -> if (dark) {
            com.template.uikit.R.drawable.generic_info_dark
        } else {
            com.template.uikit.R.drawable.generic_info_light
        }
        DialogVariant.SUCCESS -> if (dark) {
            com.template.uikit.R.drawable.generic_success_dark
        } else {
            com.template.uikit.R.drawable.generic_success_light
        }
        DialogVariant.WARNING -> if (dark) {
            com.template.uikit.R.drawable.generic_warning_dark
        } else {
            com.template.uikit.R.drawable.generic_warning_light
        }
        DialogVariant.ERROR -> if (dark) {
            com.template.uikit.R.drawable.generic_error_dark
        } else {
            com.template.uikit.R.drawable.generic_error_light
        }
    }
}

/**
 * 128dp hero band: the specimen illustration photograph filling the
 * band (object-cover, top corners clipped to the card radius), with
 * the variant glyph drawn as white strokes on a solid token disc
 * (warning: filled triangle) and short radiating ticks overlaid —
 * matching the specimen's image + SVG composition. Disc colours are
 * Breeze tokens (the specimen SVG hexes are off-palette); dark discs
 * come from the dark tokens. An explicit caller [glyph] renders as a
 * material icon centred on the disc.
 */
@Composable
private fun DialogHero(variant: DialogVariant, glyph: Icons, customIcon: Boolean) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .height(Theme.spacing.dialogHeroHeight)
            .clip(ShapeToken.EXTRA_LARGE_TOP.resolve()),
    ) {
        variant.heroImageRes()?.let { res ->
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(res),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            )
        }
        val hero = variant.heroColor()
        Canvas(modifier = Modifier.size(width = 96.dp, height = 80.dp)) {
            // Specimen viewBox is 96x80 units; scale every coordinate by
            // the canvas width so strokes/disc stay proportional.
            val u = size.width / 96f
            fun p(x: Float, y: Float) = Offset(x * u, y * u)
            val center = p(48f, 40f)
            // Radiating ticks around the disc (upper hemisphere).
            listOf(195f, 220f, 250f, 290f, 320f, 345f).forEach { degrees ->
                val rad = Math.toRadians(degrees.toDouble())
                val inner = Offset(
                    center.x + (cos(rad) * 33f * u).toFloat(),
                    center.y + (sin(rad) * 33f * u).toFloat(),
                )
                val outer = Offset(
                    center.x + (cos(rad) * 41f * u).toFloat(),
                    center.y + (sin(rad) * 41f * u).toFloat(),
                )
                drawLine(
                    color = hero,
                    start = inner,
                    end = outer,
                    strokeWidth = 3.5f * u,
                    cap = StrokeCap.Round,
                )
            }
            if (!customIcon) {
                val glyphStroke = 5f * u
                if (variant == DialogVariant.WARNING) {
                    val triangle = Path().apply {
                        moveTo(44.2f * u, 16.5f * u)
                        lineTo(51.8f * u, 16.5f * u)
                        lineTo(73.6f * u, 54.5f * u)
                        lineTo(69.8f * u, 61.2f * u)
                        lineTo(26.2f * u, 61.2f * u)
                        lineTo(22.4f * u, 54.5f * u)
                        close()
                    }
                    drawPath(triangle, hero)
                    drawLine(Color.White, p(48f, 31f), p(48f, 44f), 4.5f * u, StrokeCap.Round)
                    drawCircle(Color.White, radius = 2.6f * u, center = p(48f, 52f))
                } else {
                    drawCircle(hero, radius = 26f * u, center = center)
                    when (variant) {
                        DialogVariant.INFO -> {
                            drawCircle(Color.White, radius = 2.8f * u, center = p(48f, 28f))
                            drawLine(Color.White, p(48f, 37f), p(48f, 52f), glyphStroke, StrokeCap.Round)
                        }
                        DialogVariant.SUCCESS -> {
                            val check = Path().apply {
                                moveTo(37f * u, 40.5f * u)
                                lineTo(44.5f * u, 48f * u)
                                lineTo(59.5f * u, 32.5f * u)
                            }
                            drawPath(
                                check,
                                Color.White,
                                style = Stroke(width = glyphStroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }
                        DialogVariant.ERROR -> {
                            drawLine(Color.White, p(39f, 31f), p(57f, 49f), glyphStroke, StrokeCap.Round)
                            drawLine(Color.White, p(57f, 31f), p(39f, 49f), glyphStroke, StrokeCap.Round)
                        }
                        else -> {
                            drawCircle(Color.White, radius = 3f * u, center = center)
                        }
                    }
                }
            }
        }
        if (customIcon) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(Theme.spacing.dialogHeroDisc)
                    .clip(CircleShape)
                    .background(hero),
            ) {
                Icon(
                    icon = glyph,
                    contentDescription = null,
                    tint = IconTint.ON_PRIMARY,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
    }
}

/**
 * Generic centred dialog with a design-system surface. Caller owns the
 * inner layout; use [ConfirmDialog] for title/message/confirm flows.
 */
@Composable
fun Dialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    // Set either false for a non-dismissible (in-flight) dialog: back /
    // scrim taps then do nothing instead of cancelling the operation.
    dismissOnBackPress: Boolean = true,
    dismissOnClickOutside: Boolean = true,
    content: @Composable () -> Unit,
) {
    MaterialDialog(
        onDismissRequest = onDismissRequest,
        properties = androidx.compose.ui.window.DialogProperties(
            dismissOnBackPress = dismissOnBackPress,
            dismissOnClickOutside = dismissOnClickOutside,
        ),
    ) {
        Surface(
            modifier = modifier,
            color = SurfaceColor.SURFACE_CONTAINER_HIGH,
            shape = ShapeToken.EXTRA_LARGE,
            content = content,
        )
    }
}

/**
 * Ui-kit-owned modal bottom-sheet state (wraps Material `SheetState`).
 * Render the sheet conditionally while [isVisible] holds, then call
 * [hide] before flipping your state — the standard Material pattern,
 * without leaking the type.
 */
@OptIn(ExperimentalMaterial3Api::class)
class BottomSheetState internal constructor(
    internal val delegate: SheetState,
    private val scope: kotlinx.coroutines.CoroutineScope,
) {
    val isVisible: Boolean get() = delegate.isVisible

    suspend fun show() = delegate.show()

    suspend fun hide() = delegate.hide()

    /** Fire-and-forget hide for click handlers (no caller coroutine). */
    fun hideAsync() {
        scope.launch { delegate.hide() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberBottomSheetState(): BottomSheetState {
    val scope = rememberCoroutineScope()
    // State-based sheet state starting Hidden with PartiallyExpanded
    // disabled (the old skipPartiallyExpanded modal flavour, now on the
    // non-deprecated API): the pre-migration standard state crashed with
    // Hidden ("initial value must be one of the enabled values") when the
    // alerts sheet first opened on device.
    val delegate = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    return remember(delegate, scope) { BottomSheetState(delegate, scope) }
}

/**
 * Modal bottom sheet. Only call while `state.isVisible` (or your own show
 * flag) is true, and wire [onDismissRequest] to hide + clear the flag.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModalBottomSheet(
    state: BottomSheetState,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    // False locks the sheet against swipe-to-dismiss (programmatic
    // hide/dismiss still work) — for sheets hosting an in-flight action.
    gesturesEnabled: Boolean = true,
    showDragHandle: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    MaterialModalBottomSheet(
        shape = ShapeToken.EXTRA_LARGE_TOP.resolve(),
        containerColor = Theme.colors.surfaceContainerHigh,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = state.delegate,
        sheetGesturesEnabled = gesturesEnabled,
        dragHandle = if (showDragHandle) {
            { BottomSheetDefaults.DragHandle() }
        } else {
            null
        },
        content = content,
    )
}

@Preview(showBackground = true)
@Composable
private fun DialogPreview() {
    Theme {
        Surface(
            color = SurfaceColor.SURFACE_CONTAINER_HIGH,
            shape = ShapeToken.EXTRA_LARGE,
            modifier = Modifier.padding(Theme.spacing.md),
        ) {
            Text(
                text = "MaterialDialog surface preview",
                modifier = Modifier.padding(Theme.spacing.lg),
                role = TextRole.TITLE_MEDIUM,
            )
        }
    }
}
