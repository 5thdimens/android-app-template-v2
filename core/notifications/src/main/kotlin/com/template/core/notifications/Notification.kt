package com.template.core.notifications

import kotlinx.coroutines.CompletableDeferred
import java.util.UUID

/**
 * Semantic variant of a notification.
 *
 * - [DEFAULT] — the plain stock treatment (snackbar: inverse surface, no
 *   icon; dialog: no glyph, normal confirm). The default everywhere.
 * - [INFO] — informational emphasis (secondary-container tint + info glyph).
 * - [SUCCESS] — confirmation of a completed action (success tint/glyph).
 * - [WARNING] — caution ahead of a consequential choice (warning tint/glyph).
 * - [ERROR] — failure/danger (error tint/glyph; dialog confirm destructive-red).
 *
 * Drives host rendering and logging; a platform Toast cannot be styled,
 * so for toasts this is metadata only.
 */
enum class NotificationSeverity { DEFAULT, INFO, SUCCESS, WARNING, ERROR }

/** Snackbar lifetime. Mirrors Material's Short/Long/Indefinite. */
enum class SnackbarDuration { SHORT, LONG, INDEFINITE }

/** Platform-toast lifetime (`Toast.LENGTH_SHORT` / `LENGTH_LONG`). */
enum class ToastDuration { SHORT, LONG }

/**
 * The single configurable action button of a snackbar (Material snackbars
 * carry at most one action). [onClick] fires exactly once, when the user
 * taps it; a throwing callback is logged and contained by the center.
 */
class SnackbarAction(
    val label: UiText,
    val onClick: () -> Unit,
)

/** Button role inside a dialog: drives placement/styling in the host. */
enum class DialogActionRole { CONFIRM, DESTRUCTIVE, DISMISS, NEUTRAL }

/**
 * One configurable button of a dialog, with its own callback.
 *
 * [id] is the stable handle a suspending `showDialog` caller gets back
 * when this button is tapped — supply your own ids (`"retry"`, `"delete"`,
 * …) to branch on outcomes without depending on generated ids. [onClick]
 * fires exactly once on tap (never on cancel/clear).
 */
class PendingDialogAction(
    val id: String = newNotificationId(),
    val label: UiText,
    val role: DialogActionRole = DialogActionRole.NEUTRAL,
    val onClick: (() -> Unit)? = null,
)

/**
 * A snackbar waiting to be rendered by the host. Items are shown strictly
 * head-first; [result] completes exactly once (action tapped, dismissed,
 * cancelled, or dropped) so a `showSnackbar` caller never suspends forever.
 *
 * Callbacks: [action]'s `onClick` fires once when tapped; [onDismiss]
 * fires once when the shown snackbar leaves without the action (timeout,
 * swipe, `dismissCurrentSnackbar`). Programmatic [NotificationCenter.cancel]
 * / `clear()` invoke neither — removal is not a user dismissal.
 */
class PendingSnackbar(
    val id: String = newNotificationId(),
    val message: UiText,
    val action: SnackbarAction? = null,
    val duration: SnackbarDuration = SnackbarDuration.SHORT,
    val severity: NotificationSeverity = NotificationSeverity.DEFAULT,
    val onDismiss: (() -> Unit)? = null,
) {
    internal val result = CompletableDeferred<Boolean>()
}

/**
 * A dialog waiting to be rendered by the host, with a configurable
 * [actions] button list (confirm/destructive, dismiss, and any neutral
 * extras). [result] completes with the tapped action's id, or `null` for
 * back-press/scrim dismissal, cancellation or drop.
 *
 * Callbacks: the tapped action's `onClick` fires once; [onDismiss] fires
 * once when the user dismisses without picking an action (including a
 * DISMISS-role button, which is also reported as its action id).
 */
class PendingDialog(
    val id: String = newNotificationId(),
    val title: UiText,
    val message: UiText,
    val actions: List<PendingDialogAction>,
    val severity: NotificationSeverity = NotificationSeverity.DEFAULT,
    /** False = back press / scrim tap cannot dismiss (in-flight work). */
    val dismissible: Boolean = true,
    val onDismiss: (() -> Unit)? = null,
) {
    init {
        require(actions.isNotEmpty()) { "Dialog needs at least one action" }
        require(actions.map { it.id }.distinct().size == actions.size) {
            "Dialog action ids must be unique"
        }
    }

    internal val result = CompletableDeferred<String?>()

    /** Primary action (CONFIRM or DESTRUCTIVE role), if declared. */
    val confirmAction: PendingDialogAction?
        get() = actions.firstOrNull {
            it.role == DialogActionRole.CONFIRM || it.role == DialogActionRole.DESTRUCTIVE
        }

    /** Dismiss-role action, if declared. */
    val dismissAction: PendingDialogAction?
        get() = actions.firstOrNull { it.role == DialogActionRole.DISMISS }

    /** All actions other than the confirm/dismiss pair (neutral extras). */
    val extraActions: List<PendingDialogAction>
        get() = actions.filter { it !== confirmAction && it !== dismissAction }

    /** True when the primary action is destructive-styled. */
    val destructive: Boolean
        get() = confirmAction?.role == DialogActionRole.DESTRUCTIVE
}

/** A toast waiting to be shown by the host (fire-and-forget, no result). */
class PendingToast(
    val id: String = newNotificationId(),
    val message: UiText,
    val duration: ToastDuration = ToastDuration.SHORT,
    val severity: NotificationSeverity = NotificationSeverity.DEFAULT,
)

internal fun newNotificationId(): String = UUID.randomUUID().toString()
