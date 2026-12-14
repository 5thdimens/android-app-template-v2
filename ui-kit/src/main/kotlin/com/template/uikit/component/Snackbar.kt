package com.template.uikit.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Snackbar as MaterialSnackbar
import androidx.compose.material3.SnackbarDuration as MaterialSnackbarDuration
import androidx.compose.material3.SnackbarHost as MaterialSnackbarHost
import androidx.compose.material3.SnackbarHostState as MaterialSnackbarHostState
import androidx.compose.material3.SnackbarResult as MaterialSnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
 * Semantic variant of a snackbar. [DEFAULT] keeps the stock Material look
 * (inverse surface, no glyph); the others add a leading glyph +
 * container colours from the theme tokens (see `Theme.statusColors`,
 * never raw hex). Mirrors core's `NotificationSeverity` and
 * [DialogVariant] naming so variants read the same across notifications.
 */
enum class SnackbarSeverity { DEFAULT, INFO, SUCCESS, WARNING, ERROR }

internal fun SnackbarSeverity.toIcon(): Icons = when (this) {
    SnackbarSeverity.DEFAULT -> Icons.Info
    SnackbarSeverity.INFO -> Icons.Info
    SnackbarSeverity.SUCCESS -> Icons.CheckCircle
    SnackbarSeverity.WARNING -> Icons.Warning
    SnackbarSeverity.ERROR -> Icons.Error
}

@Composable
internal fun SnackbarSeverity.containerColor(): Color = when (this) {
    SnackbarSeverity.DEFAULT -> Theme.colors.inverseSurface
    SnackbarSeverity.INFO -> Theme.colors.secondaryContainer
    SnackbarSeverity.SUCCESS -> Theme.statusColors.successContainer
    SnackbarSeverity.WARNING -> Theme.statusColors.warningContainer
    SnackbarSeverity.ERROR -> Theme.colors.errorContainer
}

@Composable
internal fun SnackbarSeverity.contentColor(): Color = when (this) {
    SnackbarSeverity.DEFAULT -> Theme.colors.inverseOnSurface
    SnackbarSeverity.INFO -> Theme.colors.onSecondaryContainer
    SnackbarSeverity.SUCCESS -> Theme.statusColors.onSuccessContainer
    SnackbarSeverity.WARNING -> Theme.statusColors.onWarningContainer
    SnackbarSeverity.ERROR -> Theme.colors.onErrorContainer
}

/**
 * Ui-kit-owned snackbar queue state. Wraps Material's `MaterialSnackbarHostState`
 * so features call idiomatic [show] and never import a Material3 type.
 *
 * [show] calls are serialised on a mutex: Material already queues, but the
 * mutex also pins [currentSeverity] to the item actually on screen, so
 * concurrent callers can never render each other's severity. One-shot
 * semantics (what to show, when) stay the caller's responsibility — the
 * app-wide queue that drives this in production is `:core:notifications`.
 */
class SnackbarHostState internal constructor(
    internal val delegate: MaterialSnackbarHostState,
) {
    private val showMutex = Mutex()

    /** Severity of the item currently being shown ([SnackbarSeverity.DEFAULT] when idle). */
    var currentSeverity: SnackbarSeverity by mutableStateOf(SnackbarSeverity.DEFAULT)
        internal set

    suspend fun show(
        message: String,
        actionLabel: String? = null,
        duration: SnackbarDuration = SnackbarDuration.SHORT,
        severity: SnackbarSeverity = SnackbarSeverity.DEFAULT,
    ): SnackbarResult = showMutex.withLock {
        currentSeverity = severity
        try {
            delegate.showSnackbar(
                message = message,
                actionLabel = actionLabel,
                duration = duration.toMaterial(),
            ).toApp()
        } finally {
            currentSeverity = SnackbarSeverity.DEFAULT
        }
    }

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
        val severity = state.currentSeverity
        if (severity == SnackbarSeverity.DEFAULT) {
            MaterialSnackbar(snackbarData = data)
        } else {
            // Material's SnackbarData overload has no content slot, so the
            // severity variant renders through the visual-only Snackbar
            // (tinted container + leading glyph), wiring action/dismiss
            // back to the live SnackbarData.
            Snackbar(
                message = data.visuals.message,
                actionLabel = data.visuals.actionLabel,
                onAction = { data.performAction() },
                showDismiss = data.visuals.withDismissAction,
                onDismiss = { data.dismiss() },
                severity = severity,
            )
        }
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
    enabled: Boolean = true,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    showDismiss: Boolean = false,
    onDismiss: (() -> Unit)? = null,
    dismissContentDescription: String? = null,
    severity: SnackbarSeverity = SnackbarSeverity.DEFAULT,
) {
    MaterialSnackbar(
        modifier = modifier,
        containerColor = severity.containerColor(),
        contentColor = severity.contentColor(),
        action = if (actionLabel != null && onAction != null) {
            {
                Button(
                    text = actionLabel,
                    onClick = onAction,
                    variant = ButtonVariant.TEXT,
                    enabled = enabled,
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
                    enabled = enabled,
                )
            }
        } else {
            null
        },
    ) {
        if (severity == SnackbarSeverity.DEFAULT) {
            Text(text = message, role = null)
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Theme.spacing.sm),
            ) {
                Icon(icon = severity.toIcon(), contentDescription = null)
                Text(text = message, role = null)
            }
        }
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

@Preview(showBackground = true)
@Composable
private fun SnackbarSeverityPreview() {
    Theme {
        Row(horizontalArrangement = Arrangement.spacedBy(Theme.spacing.sm)) {
            Snackbar(message = "Heads up", severity = SnackbarSeverity.INFO)
            Snackbar(message = "Saved", severity = SnackbarSeverity.SUCCESS)
            Snackbar(message = "Check the GPS fix", severity = SnackbarSeverity.WARNING)
            Snackbar(message = "Save failed", severity = SnackbarSeverity.ERROR)
        }
    }
}
