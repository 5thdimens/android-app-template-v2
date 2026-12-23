package com.template.uikit.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
 * Semantic variant of a snackbar. Per the Stitch Snackbars specimen
 * every variant is the same surface card (surface fill, line-2 border,
 * shadow); severity shows only in the soft icon tile and the filled
 * action pill (see `Theme.statusColors`, never raw hex). [DEFAULT] has
 * no tile. Mirrors core's `NotificationSeverity` and [DialogVariant]
 * naming so variants read the same across notifications.
 */
enum class SnackbarSeverity { DEFAULT, INFO, SUCCESS, WARNING, ERROR }

internal fun SnackbarSeverity.toIcon(): Icons = when (this) {
    SnackbarSeverity.DEFAULT -> Icons.Info
    SnackbarSeverity.INFO -> Icons.Info
    SnackbarSeverity.SUCCESS -> Icons.CheckCircle
    SnackbarSeverity.WARNING -> Icons.Warning
    SnackbarSeverity.ERROR -> Icons.Error
}

/** Soft tile fill behind the severity glyph (unused for DEFAULT: no tile). */
@Composable
internal fun SnackbarSeverity.tileColor(): Color = when (this) {
    SnackbarSeverity.DEFAULT -> Theme.colors.surface
    SnackbarSeverity.INFO -> Theme.colors.secondaryContainer
    SnackbarSeverity.SUCCESS -> Theme.statusColors.successContainer
    SnackbarSeverity.WARNING -> Theme.statusColors.warningContainer
    SnackbarSeverity.ERROR -> Theme.colors.errorContainer
}

/**
 * Glyph tint on the soft tile. Uses the on-*container* colours: in dark
 * mode they carry the Stitch bright foreground (`#60CB7C`/`#F5B34C`)
 * that the solid-fill on-colours deliberately avoid (see Theme docs).
 */
internal fun SnackbarSeverity.tileTint(): IconTint = when (this) {
    SnackbarSeverity.DEFAULT -> IconTint.ON_SURFACE
    SnackbarSeverity.INFO -> IconTint.ON_SECONDARY_CONTAINER
    SnackbarSeverity.SUCCESS -> IconTint.ON_SUCCESS_CONTAINER
    SnackbarSeverity.WARNING -> IconTint.ON_WARNING_CONTAINER
    SnackbarSeverity.ERROR -> IconTint.ON_ERROR_CONTAINER
}

/** Filled action-pill surface token per severity. */
internal fun SnackbarSeverity.pillSurface(): SurfaceColor = when (this) {
    SnackbarSeverity.DEFAULT -> SurfaceColor.PRIMARY
    SnackbarSeverity.INFO -> SurfaceColor.SECONDARY_CONTAINER
    SnackbarSeverity.SUCCESS -> SurfaceColor.SUCCESS_CONTAINER
    SnackbarSeverity.WARNING -> SurfaceColor.WARNING_CONTAINER
    SnackbarSeverity.ERROR -> SurfaceColor.ERROR_CONTAINER
}

/** Action-pill label colour per severity (soft-container foregrounds). */
internal fun SnackbarSeverity.pillTextColor(): TextColor = when (this) {
    SnackbarSeverity.DEFAULT -> TextColor.ON_PRIMARY
    SnackbarSeverity.INFO -> TextColor.ON_SECONDARY_CONTAINER
    SnackbarSeverity.SUCCESS -> TextColor.ON_SUCCESS_CONTAINER
    SnackbarSeverity.WARNING -> TextColor.ON_WARNING_CONTAINER
    SnackbarSeverity.ERROR -> TextColor.ERROR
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
 *
 * Pending shows are BOUNDED ([MAX_PENDING_SHOWS], counting the showing
 * item): a burst producer can no longer suspend unbounded coroutines on
 * the mutex and replay stale messages one by one long afterwards.
 * Overflow [show] calls return [SnackbarResult.DISMISSED] immediately
 * (dropped, never queued); admitted calls keep strict FIFO order.
 */
class SnackbarHostState internal constructor(
    internal val delegate: MaterialSnackbarHostState,
) {
    private val showMutex = Mutex()

    // Admission counter for the bound (guarded by pendingLock): incremented
    // synchronously at show() entry, decremented when the call completes
    // or is cancelled, so overflow is decided without suspending.
    private val pendingLock = Any()
    private var pendingShows = 0

    /** Severity of the item currently being shown ([SnackbarSeverity.DEFAULT] when idle). */
    var currentSeverity: SnackbarSeverity by mutableStateOf(SnackbarSeverity.DEFAULT)
        internal set

    /**
     * Shows a snackbar and suspends until it is dismissed or its action runs.
     * [withDismissAction] is `null` by default: indefinite snackbars without
     * an action automatically get a dismiss control, while explicit true/false
     * always wins. The host labels that control with `uikit_dismiss`.
     */
    suspend fun show(
        message: String,
        actionLabel: String? = null,
        duration: SnackbarDuration = SnackbarDuration.SHORT,
        severity: SnackbarSeverity = SnackbarSeverity.DEFAULT,
        withDismissAction: Boolean? = null,
    ): SnackbarResult {
        synchronized(pendingLock) {
            if (pendingShows >= MAX_PENDING_SHOWS) return SnackbarResult.DISMISSED
            pendingShows++
        }
        try {
            return showMutex.withLock {
                currentSeverity = severity
                try {
                    delegate.showSnackbar(
                        message = message,
                        actionLabel = actionLabel,
                        withDismissAction = withDismissAction
                            ?: (duration == SnackbarDuration.INDEFINITE && actionLabel == null),
                        duration = duration.toMaterial(),
                    ).toApp()
                } finally {
                    currentSeverity = SnackbarSeverity.DEFAULT
                }
            }
        } finally {
            synchronized(pendingLock) { pendingShows-- }
        }
    }

    /** Dismisses the currently shown snackbar, if any. */
    fun dismissCurrent() = delegate.currentSnackbarData?.dismiss()

    val hasCurrentSnackbar: Boolean get() = delegate.currentSnackbarData != null

    companion object {
        /**
         * Max simultaneously pending [show] calls (showing + waiting on
         * the serialization mutex). Mirrors `:core:notifications`'
         * `MAX_SNACKBARS` queue depth feeding this host in production.
         */
        const val MAX_PENDING_SHOWS: Int = 32
    }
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
    // Every severity renders through the visual-only [Snackbar] card
    // (Material's SnackbarData overload has no content slot), wiring
    // action/dismiss back to the live SnackbarData. The host keeps
    // Material's queue animation/placement; a gutter inset floats the
    // card off the screen edges and bottom bar like the specimen.
    val hostModifier = modifier.padding(
        horizontal = Theme.spacing.md,
        vertical = Theme.spacing.sm,
    )
    MaterialSnackbarHost(hostState = state.delegate, modifier = hostModifier) { data ->
        Snackbar(
            message = data.visuals.message,
            actionLabel = data.visuals.actionLabel,
            onAction = { data.performAction() },
            showDismiss = data.visuals.withDismissAction,
            onDismiss = { data.dismiss() },
            severity = state.currentSeverity,
        )
    }
}

/**
 * Visual-only snackbar card (for previews/custom hosts). Queue behaviour
 * lives in [SnackbarHostState.show]; prefer it in real screens.
 *
 * Stitch specimen chrome: surface fill, line-2 hairline, `shadow-lg`,
 * 18dp radius, body-md ink message. Severities other than DEFAULT lead
 * with a 32dp soft circle tile (18dp glyph); the action is a small
 * filled pill coloured per severity, the dismiss a plain close glyph —
 * both at the specimen's compact visual sizes (24dp pill, 32dp dismiss).
 * Each sits inside a 48dp clickable wrapper; that wrapper reserves real
 * layout space and owns the entire pointer hit region.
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
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = SurfaceColor.SURFACE,
        shape = com.template.uikit.theme.ShapeToken.LARGE,
        bordered = true,
        shadowElevation = Theme.spacing.floatingShadowElevation,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Theme.spacing.md),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Theme.spacing.lg, vertical = Theme.spacing.md),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Theme.spacing.sm),
                modifier = Modifier.weight(1f),
            ) {
                if (severity != SnackbarSeverity.DEFAULT) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(Theme.spacing.snackbarTile)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(severity.tileColor()),
                    ) {
                        Icon(
                            icon = severity.toIcon(),
                            contentDescription = null,
                            tint = severity.tileTint(),
                            modifier = Modifier.size(Theme.spacing.iconSm),
                        )
                    }
                }
                Text(
                    text = message,
                    role = TextRole.BODY_MEDIUM,
                    color = TextColor.ON_SURFACE,
                )
            }
            if (actionLabel != null && onAction != null) {
                SnackbarActionPill(
                    label = actionLabel,
                    onClick = onAction,
                    enabled = enabled,
                    severity = severity,
                )
            }
            if (showDismiss && onDismiss != null) {
                // The outer 48dp wrapper owns the hit region; the inner box
                // preserves the specimen's 32dp visual geometry.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(Theme.spacing.fieldHeight)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .clickable(enabled = enabled, role = Role.Button) { onDismiss() },
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(Theme.spacing.snackbarTile)
                            .clip(androidx.compose.foundation.shape.CircleShape),
                    ) {
                        Icon(
                            icon = Icons.Close,
                            contentDescription = dismissContentDescription
                                ?: stringResource(com.template.uikit.R.string.uikit_dismiss),
                            tint = IconTint.ON_SURFACE_VARIANT,
                            modifier = Modifier.size(Theme.spacing.iconSm),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Filled severity pill (Undo/Retry): the specimen's compact action —
 * 24dp tall (label-md + 4dp vertical padding), 12dp horizontal padding.
 * `clickable` owns the merged button semantics (label merges into it).
 * The outer wrapper reserves at least 48dp in both dimensions and owns
 * the hit region; the drawn pill keeps its specimen geometry.
 */
@Composable
private fun SnackbarActionPill(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean,
    severity: SnackbarSeverity,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .defaultMinSize(
                minWidth = Theme.spacing.fieldHeight,
                minHeight = Theme.spacing.fieldHeight,
            )
            .clip(androidx.compose.foundation.shape.CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Surface(
            color = severity.pillSurface(),
            shape = com.template.uikit.theme.ShapeToken.FULL,
            modifier = Modifier
                .height(Theme.spacing.snackbarPillHeight)
                .alpha(if (enabled) 1f else 0.55f),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = Theme.spacing.md),
            ) {
                Text(
                    text = label,
                    role = TextRole.LABEL_MEDIUM,
                    color = severity.pillTextColor(),
                    maxLines = 1,
                )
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
        Column(verticalArrangement = Arrangement.spacedBy(Theme.spacing.sm)) {
            Snackbar(message = "Heads up", severity = SnackbarSeverity.INFO)
            Snackbar(message = "Saved", severity = SnackbarSeverity.SUCCESS)
            Snackbar(message = "Check the GPS fix", severity = SnackbarSeverity.WARNING)
            Snackbar(message = "Save failed", severity = SnackbarSeverity.ERROR)
        }
    }
}
