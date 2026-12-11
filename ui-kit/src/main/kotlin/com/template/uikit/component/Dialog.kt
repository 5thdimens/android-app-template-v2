package com.template.uikit.component

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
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
import com.template.uikit.theme.Icons
import com.template.uikit.theme.ShapeToken
import com.template.uikit.theme.Theme
import com.template.uikit.theme.resolve
import kotlinx.coroutines.launch

/**
 * Confirmation dialog (delete confirms, permission rationale, …). Owns
 * only presentation — all copy is caller-supplied, as before. Confirm
 * action is a text button by default, destructive-red when [destructive].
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
    destructive: Boolean = false,
    icon: Icons? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        icon = icon?.let { glyph -> { Icon(icon = glyph, contentDescription = null) } },
        title = { Text(text = title, role = null) },
        text = { Text(text = message, role = null) },
        confirmButton = {
            if (destructive) {
                // Stitch delete-confirm spec: a text button in the error
                // colour, not a filled destructive pill.
                Button(onClick = onConfirm, variant = ButtonVariant.TEXT) {
                    Text(text = confirmLabel, role = TextRole.LABEL_LARGE, color = TextColor.ERROR)
                }
            } else {
                Button(
                    text = confirmLabel,
                    onClick = onConfirm,
                    variant = ButtonVariant.TEXT,
                )
            }
        },
        dismissButton = dismissLabel?.let { label ->
            {
                Button(
                    text = label,
                    onClick = onDismiss,
                    variant = ButtonVariant.TEXT,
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
    content: @Composable () -> Unit,
) {
    MaterialDialog(onDismissRequest = onDismissRequest) {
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
    content: @Composable ColumnScope.() -> Unit,
) {
    MaterialModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = state.delegate,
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
