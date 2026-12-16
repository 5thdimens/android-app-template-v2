package com.template.uikit.component

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet as MaterialModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.window.Dialog as MaterialDialog
import androidx.compose.ui.window.DialogProperties
import com.template.uikit.theme.Icons
import com.template.uikit.theme.ShapeToken
import com.template.uikit.theme.Theme
import com.template.uikit.theme.resolve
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
 * notifications: [DEFAULT] plain, [INFO]/[SUCCESS]/[WARNING] tinted
 * glyph, [ERROR] error glyph + destructive-red confirm.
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

/**
 * Confirmation dialog (delete confirms, permission rationale, …). Owns
 * only presentation — all copy is caller-supplied, as before. [variant]
 * drives the header glyph/tint and confirm emphasis ([DialogVariant.ERROR]
 * is destructive-red, absorbing the old `destructive` flag); an explicit
 * [icon] overrides the variant glyph (tint still follows the variant).
 * [extraActions] are additional configurable buttons (each with its own
 * callback), rendered before the confirm button.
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
    AlertDialog(
        shape = ShapeToken.EXTRA_LARGE.resolve(),
        containerColor = Theme.colors.surfaceContainerHigh,
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = dismissOnBackPress,
            dismissOnClickOutside = dismissOnClickOutside,
        ),
        modifier = modifier,
        icon = (icon ?: variant.toIconOrNull())?.let { glyph ->
            { Icon(icon = glyph, contentDescription = null, tint = variant.toTint()) }
        },
        title = { Text(text = title, role = null) },
        text = { Text(text = message, role = null) },
        confirmButton = {
            // FlowRow (not Row): extra actions + confirm wrap onto a second
            // line instead of overflowing the dialog on narrow screens.
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow {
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
            if (variant == DialogVariant.ERROR) {
                // Stitch delete-confirm spec: a text button in the error
                // colour, not a filled destructive pill.
                Button(
                    onClick = onConfirm,
                    variant = ButtonVariant.TEXT,
                    enabled = confirmEnabled,
                ) {
                    Text(text = confirmLabel, role = TextRole.LABEL_LARGE, color = TextColor.ERROR)
                }
            } else {
                Button(
                    text = confirmLabel,
                    onClick = onConfirm,
                    variant = ButtonVariant.TEXT,
                    enabled = confirmEnabled,
                )
            }
            }
        },
        dismissButton = dismissLabel?.let { label ->
            {
                Button(
                    text = label,
                    onClick = onDismiss,
                    variant = ButtonVariant.TEXT,
                    enabled = dismissEnabled,
                )
            }
        },
    )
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
