package com.template.app.notification

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.template.core.foundation.log.Logger
import com.template.core.notifications.LocalNotificationCenter
import com.template.core.notifications.DialogActionRole
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.PendingDialog
import com.template.core.notifications.SnackbarDuration
import com.template.core.notifications.ToastPresenter
import com.template.uikit.component.ConfirmDialog
import com.template.uikit.component.DialogButtonAction
import com.template.uikit.component.Scaffold
import com.template.uikit.component.SnackbarResult
import com.template.uikit.component.rememberSnackbarHostState
import kotlinx.coroutines.CancellationException

private const val TAG = "NotificationHost"

/**
 * App-wide notification renderer — the only place toasts, snackbars and
 * dialogs are actually drawn.
 *
 * Sits above the navigation host (see `MainActivity`), so a message raised
 * by any screen's ViewModel renders regardless of navigation, and one
 * enqueued just before navigating away (e.g. a success toast after a save
 * that pops back) still shows on the destination screen.
 *
 * - Snackbar: head-of-queue driver. `LaunchedEffect` is keyed by pending
 *   id, so completing/removing the head automatically runs the next item;
 *   a cancelled effect (host recreated) leaves the item queued for the
 *   next host instead of losing or duplicating it.
 * - Dialog: head-of-queue rendered with ui-kit's `ConfirmDialog`; the
 *   button/back-press decisions complete the pending item in the center.
 * - Toast: head item is handed to the platform [ToastPresenter] and then
 *   removed (fire-and-forget); the presenter cancels any previous toast.
 * - Lifecycle-gated: below STARTED nothing renders (items stay queued), so
 *   a message raised while the app is backgrounded is shown on return
 *   instead of expiring unseen in a stopped window.
 *
 * Runner failures are contained: a throwing render completes the item
 * with its default result and logs, instead of wedging the queue head
 * forever. Cancellation always propagates (structured concurrency).
 */
@Composable
fun NotificationHost(
    center: NotificationCenter,
    toastPresenter: ToastPresenter,
    logger: Logger,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current

    // Lifecycle gating: below STARTED the activity is not visible, so
    // rendering must pause — a snackbar/toast shown into a stopped window
    // would expire unseen and be lost. Items stay queued and render on
    // the next START; a dialog showing across a stop simply reappears.
    val lifecycleOwner = LocalLifecycleOwner.current
    var isStarted by remember(lifecycleOwner) {
        mutableStateOf(
            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),
        )
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> isStarted = true
                Lifecycle.Event.ON_STOP -> isStarted = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Presence tracking: enqueueing while no host is composed (e.g. a
    // screen embedded without this ancestor) logs an error at the center,
    // instead of silently dropping messages screen-locally as before.
    DisposableEffect(center) {
        center.attachHost()
        onDispose { center.detachHost() }
    }

    val snackbarHostState = rememberSnackbarHostState()
    val snackbars by center.snackbars.collectAsState()
    val dialogs by center.dialogs.collectAsState()
    val toasts by center.toasts.collectAsState()

    val pendingSnackbar = snackbars.firstOrNull()
    val pendingDialog = dialogs.firstOrNull()
    val pendingToast = toasts.firstOrNull()

    LaunchedEffect(pendingSnackbar?.id, isStarted) {
        if (!isStarted) return@LaunchedEffect
        val pending = pendingSnackbar ?: return@LaunchedEffect
        try {
            val result = snackbarHostState.show(
                message = pending.message.resolve(context),
                actionLabel = pending.action?.label?.resolve(context),
                duration = pending.duration.toUiKit(),
                severity = pending.severity.toUiKit(),
            )
            center.completeSnackbar(
                pending.id,
                actionPerformed = result == SnackbarResult.ACTION_PERFORMED,
            )
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            logger.warn(TAG, "Snackbar render failed; dropping item", t)
            center.completeSnackbar(pending.id, actionPerformed = false)
        }
    }

    LaunchedEffect(pendingToast?.id, isStarted) {
        if (!isStarted) return@LaunchedEffect
        val pending = pendingToast ?: return@LaunchedEffect
        try {
            toastPresenter.show(
                context = context,
                text = pending.message.resolve(context),
                duration = pending.duration,
            )
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            logger.warn(TAG, "Toast render failed; dropping item", t)
        } finally {
            // Removed even on failure so one bad toast cannot block the queue.
            // (On cancellation this still runs — correct: the item was
            // already handed off or the host is going away with it.)
            center.completeToast(pending.id)
        }
    }

    CompositionLocalProvider(LocalNotificationCenter provides center) {
        Scaffold(
            modifier = modifier,
            snackbarHostState = snackbarHostState,
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                content()
            }
        }
    }

    if (isStarted) pendingDialog?.let { dialog ->
        // Configurable actions: primary (CONFIRM/DESTRUCTIVE role) fills
        // the confirm slot, DISMISS fills the dismiss slot, every other
        // action renders as an extra button with its own callback. Each
        // button tap completes the pending item with that action's id and
        // fires that action's onClick once. Back-press / scrim dismissal
        // resolves to `null` and fires only the dialog's onDismiss callback
        // (matching NotificationCenter.showDialog / PendingDialog KDocs:
        // DISMISS button onClick fires only on tap). Back/scrim are gated
        // by DialogProperties (dismissible). A dialog whose only action is
        // DISMISS renders a single button in the confirm slot rather than
        // duplicating the dismiss action.
        val confirmAction = dialog.confirmAction
            ?: dialog.actions.firstOrNull { it.role != DialogActionRole.DISMISS }
            ?: dialog.actions.first()
        val dismissAction = dialog.dismissAction?.takeIf { it !== confirmAction }
        val extraActions = dialog.actions.filter { it !== confirmAction && it !== dismissAction }
        ConfirmDialog(
            title = dialog.title.resolve(context),
            message = dialog.message.resolve(context),
            confirmLabel = confirmAction.label.resolve(context),
            onConfirm = { center.completeDialog(dialog.id, actionId = confirmAction.id) },
            onDismiss = {
                center.completeDialog(dialog.id, actionId = null)
            },
            onDismissButtonClick = {
                center.completeDialog(dialog.id, actionId = dismissAction?.id)
            },
            dismissOnBackPress = dialog.dismissible,
            dismissOnClickOutside = dialog.dismissible,
            dismissLabel = dismissAction?.label?.resolve(context),
            variant = dialog.effectiveVariant(),
            extraActions = extraActions.map { extra ->
                DialogButtonAction(
                    label = extra.label.resolve(context),
                    onClick = { center.completeDialog(dialog.id, actionId = extra.id) },
                    destructive = extra.role == DialogActionRole.DESTRUCTIVE,
                )
            },
        )
    }
}

private fun SnackbarDuration.toUiKit(): com.template.uikit.component.SnackbarDuration = when (this) {
    SnackbarDuration.SHORT -> com.template.uikit.component.SnackbarDuration.SHORT
    SnackbarDuration.LONG -> com.template.uikit.component.SnackbarDuration.LONG
    SnackbarDuration.INDEFINITE -> com.template.uikit.component.SnackbarDuration.INDEFINITE
}

private fun NotificationSeverity.toUiKit(): com.template.uikit.component.SnackbarSeverity = when (this) {
    NotificationSeverity.DEFAULT -> com.template.uikit.component.SnackbarSeverity.DEFAULT
    NotificationSeverity.INFO -> com.template.uikit.component.SnackbarSeverity.INFO
    NotificationSeverity.SUCCESS -> com.template.uikit.component.SnackbarSeverity.SUCCESS
    NotificationSeverity.WARNING -> com.template.uikit.component.SnackbarSeverity.WARNING
    NotificationSeverity.ERROR -> com.template.uikit.component.SnackbarSeverity.ERROR
}

private fun NotificationSeverity.toDialogVariant(): com.template.uikit.component.DialogVariant = when (this) {
    NotificationSeverity.DEFAULT -> com.template.uikit.component.DialogVariant.DEFAULT
    NotificationSeverity.INFO -> com.template.uikit.component.DialogVariant.INFO
    NotificationSeverity.SUCCESS -> com.template.uikit.component.DialogVariant.SUCCESS
    NotificationSeverity.WARNING -> com.template.uikit.component.DialogVariant.WARNING
    NotificationSeverity.ERROR -> com.template.uikit.component.DialogVariant.ERROR
}

/**
 * Effective dialog variant: a destructive primary action always renders
 * as the ERROR variant (error glyph + destructive-red confirm), otherwise
 * the dialog's declared severity drives glyph/tint.
 */
private fun PendingDialog.effectiveVariant(): com.template.uikit.component.DialogVariant =
    if (destructive) {
        com.template.uikit.component.DialogVariant.ERROR
    } else {
        severity.toDialogVariant()
    }
