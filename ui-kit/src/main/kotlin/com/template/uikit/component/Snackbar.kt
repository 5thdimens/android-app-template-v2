package com.template.uikit.component

import androidx.compose.material3.Snackbar as MaterialSnackbar
import androidx.compose.material3.SnackbarDuration as MaterialSnackbarDuration
import androidx.compose.material3.SnackbarHost as MaterialSnackbarHost
import androidx.compose.material3.SnackbarHostState as MaterialSnackbarHostState
import androidx.compose.material3.SnackbarResult as MaterialSnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme

enum class SnackbarDuration { SHORT, LONG, INDEFINITE }

internal fun SnackbarDuration.toMaterial(): MaterialSnackbarDuration = when (this) {
    SnackbarDuration.SHORT -> MaterialSnackbarDuration.Short
    SnackbarDuration.LONG -> MaterialSnackbarDuration.Long
    SnackbarDuration.INDEFINITE -> MaterialSnackbarDuration.Indefinite
}

enum class SnackbarResult { DISMISSED, ACTION_PERFORMED }

internal fun MaterialSnackbarResult.toApp(): SnackbarResult = when (this) {
    MaterialSnackbarResult.ActionPerformed -> SnackbarResult.ACTION_PERFORMED
    MaterialSnackbarResult.Dismissed -> SnackbarResult.DISMISSED
}

/**
 * Ui-kit-owned snackbar queue state. Wraps Material's `MaterialSnackbarHostState`
 * so features call idiomatic [show] and never import a Material3 type.
 * One-shot semantics (clear-before-show, sequence keying) stay the
 * caller's responsibility, as before — this class only owns presentation.
 */
class SnackbarHostState internal constructor(
    internal val delegate: MaterialSnackbarHostState,
) {
    suspend fun show(
        message: String,
        actionLabel: String? = null,
        duration: SnackbarDuration = SnackbarDuration.SHORT,
    ): SnackbarResult = delegate.showSnackbar(
        message = message,
        actionLabel = actionLabel,
        duration = duration.toMaterial(),
    ).toApp()

    /** Dismisses the currently shown snackbar, if any. */
    fun dismissCurrent() = delegate.currentSnackbarData?.dismiss()

    val hasCurrentSnackbar: Boolean get() = delegate.currentSnackbarData != null
}

@Composable
fun rememberSnackbarHostState(): SnackbarHostState =
    remember { SnackbarHostState(MaterialSnackbarHostState()) }

/** Host rendered by `Scaffold` (or standalone in a `Box`/`Scaffold` slot). */
@Composable
fun SnackbarHost(
    state: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    MaterialSnackbarHost(hostState = state.delegate, modifier = modifier) { data ->
        MaterialSnackbar(snackbarData = data)
    }
}

/**
 * Visual-only snackbar (for previews/custom hosts). Queue behaviour lives
 * in [SnackbarHostState.show]; prefer it in real screens.
 */
@Composable
fun Snackbar(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    showDismiss: Boolean = false,
    onDismiss: (() -> Unit)? = null,
    dismissContentDescription: String? = null,
) {
    MaterialSnackbar(
        modifier = modifier,
        action = if (actionLabel != null && onAction != null) {
            {
                Button(
                    text = actionLabel,
                    onClick = onAction,
                    variant = ButtonVariant.TEXT,
                )
            }
        } else {
            null
        },
        dismissAction = if (showDismiss && onDismiss != null) {
            {
                IconButton(
                    onClick = onDismiss,
                    icon = Icons.Close,
                    contentDescription = dismissContentDescription ?: "",
                )
            }
        } else {
            null
        },
    ) {
        Text(text = message, role = null)
    }
}

@Preview(showBackground = true)
@Composable
private fun SnackbarPreview() {
    Theme {
        Snackbar(
            message = "Photo saved",
            actionLabel = "Undo",
            onAction = {},
            showDismiss = true,
            onDismiss = {},
            dismissContentDescription = "Dismiss",
        )
    }
}
