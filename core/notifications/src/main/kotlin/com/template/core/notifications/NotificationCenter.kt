package com.template.core.notifications

import com.template.core.foundation.error.typeDisplayName
import com.template.core.foundation.log.Logger
import com.template.core.foundation.log.NoOpLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque

/**
 * App-wide notification queue: the single entry point features (usually
 * ViewModels) use to show a toast, snackbar or dialog — each with
 * configurable actions and callbacks — on any screen.
 *
 * One instance is bound as a Koin singleton in `:app`; `:app`'s
 * `NotificationHost` is the only collector/renderer. Semantics are built
 * for the failure modes that plagued the old per-screen `errorSeq` pattern:
 *
 * - **No replay:** items live outside any screen/ViewModel, so rotation or
 *   navigation neither re-shows nor loses them; identical consecutive
 *   messages still show twice (no de-duplication).
 * - **Never blocks the caller:** enqueueing is a short locked list append.
 *   Suspend APIs ([showSnackbar], [showDialog], [confirmDialog]) park on a
 *   deferred that the host (or [cancel]/[clear]) always completes —
 *   including when the caller coroutine is cancelled, which removes its
 *   pending item. Fire-and-forget variants ([snackbar], [dialog]) instead
 *   deliver via the action callbacks.
 * - **Callbacks fire exactly once:** the queue is the single remover; only
 *   the caller that removes an item (host completion) runs its callbacks,
 *   outside the lock and guarded — a throwing callback is logged, never
 *   wedges the queue. [cancel]/[clear] run no callbacks (programmatic
 *   removal is not a user choice).
 * - **Bounded:** each queue has a hard cap; overflow drops the *incoming*
 *   item and completes its deferred with the dismiss/default result, so a
 *   runaway producer (e.g. a restarting collector loop) can neither grow
 *   memory nor wedge a caller forever.
 * - **Ordered per kind, concurrent across kinds:** snackbars and dialogs
 *   render strictly head-first (one at a time); toasts are fire-and-forget.
 *   A showing dialog never delays a toast behind it.
 * - **Thread-safe:** all queue mutation is under one intrinsic lock with
 *   immutable `StateFlow` snapshots; callbacks/completions run outside it.
 *
 * Not persisted: process death drops pending items (with default results).
 */
interface NotificationCenter {

    /** FIFO snapshot of snackbars awaiting/showing in the host. */
    val snackbars: StateFlow<List<PendingSnackbar>>

    /** FIFO snapshot of dialogs awaiting/showing in the host. */
    val dialogs: StateFlow<List<PendingDialog>>

    /** FIFO snapshot of toasts awaiting display in the host. */
    val toasts: StateFlow<List<PendingToast>>

    /**
     * True while a `NotificationHost` is composed. Enqueueing with no host
     * attached is loud (error log): items buffer and render if/when a host
     * appears, but a screen used without a host ancestor would otherwise
     * fail silently — the log names that wiring mistake.
     */
    val hasActiveHost: StateFlow<Boolean>

    /** Host lifecycle hook — only `NotificationHost` calls these. */
    fun attachHost()

    /** Host lifecycle hook — pairs with [attachHost]. */
    fun detachHost()

    /** Fire-and-forget platform toast. Safe from any thread/coroutine. */
    fun toast(
        message: UiText,
        duration: ToastDuration = ToastDuration.SHORT,
        severity: NotificationSeverity = NotificationSeverity.DEFAULT,
    )

    /**
     * Queue a snackbar without observing its outcome; returns its id, or
     * "" when dropped (queue full). Outcomes arrive via
     * [SnackbarAction.onClick] / [onDismiss].
     */
    fun snackbar(
        message: UiText,
        action: SnackbarAction? = null,
        duration: SnackbarDuration = SnackbarDuration.SHORT,
        severity: NotificationSeverity = NotificationSeverity.DEFAULT,
        onDismiss: (() -> Unit)? = null,
    ): String

    /**
     * Queue a snackbar and suspend until it is dismissed or its action is
     * tapped. Returns true iff the action was tapped (its callback also
     * fires). Cancellation removes the pending item and rethrows.
     */
    suspend fun showSnackbar(
        message: UiText,
        action: SnackbarAction? = null,
        duration: SnackbarDuration = SnackbarDuration.SHORT,
        severity: NotificationSeverity = NotificationSeverity.DEFAULT,
        onDismiss: (() -> Unit)? = null,
    ): Boolean

    /**
     * Queue a dialog with a fully configurable [actions] button list and
     * suspend until one is tapped. Returns the tapped action's id, or
     * null on back-press/scrim dismissal, cancel or drop. The tapped
     * action's callback fires exactly once.
     */
    suspend fun showDialog(
        title: UiText,
        message: UiText,
        actions: List<PendingDialogAction>,
        severity: NotificationSeverity = NotificationSeverity.DEFAULT,
        dismissible: Boolean = true,
        onDismiss: (() -> Unit)? = null,
    ): String?

    /**
     * Queue a dialog without suspending; returns the dialog id, or ""
     * when dropped (invalid actions or queue full). Outcomes arrive via
     * the actions' callbacks / [onDismiss].
     */
    fun dialog(
        title: UiText,
        message: UiText,
        actions: List<PendingDialogAction>,
        severity: NotificationSeverity = NotificationSeverity.DEFAULT,
        dismissible: Boolean = true,
        onDismiss: (() -> Unit)? = null,
    ): String

    /**
     * Convenience confirm/cancel dialog: suspends until the user decides.
     * Returns true iff the confirm (or destructive) button was tapped.
     * [extraActions] are additional neutral buttons rendered alongside;
     * [onConfirm]/[onDismiss] are their respective button callbacks.
     */
    suspend fun confirmDialog(
        title: UiText,
        message: UiText,
        confirmLabel: UiText,
        dismissLabel: UiText? = null,
        destructive: Boolean = false,
        severity: NotificationSeverity = NotificationSeverity.DEFAULT,
        dismissible: Boolean = true,
        extraActions: List<PendingDialogAction> = emptyList(),
        onConfirm: (() -> Unit)? = null,
        onDismiss: (() -> Unit)? = null,
    ): Boolean

    /** Queue a single-button informational dialog; suspends until dismissed. */
    suspend fun alertDialog(
        title: UiText,
        message: UiText,
        confirmLabel: UiText,
        severity: NotificationSeverity = NotificationSeverity.DEFAULT,
        onConfirm: (() -> Unit)? = null,
    )

    /** Removes the pending item with [id] (any kind) and completes its waiter with the default result. No callbacks fire. No-op if already gone. */
    fun cancel(id: String)

    /** Drops every queued item (e.g. on sign-out) and releases all waiters. No callbacks fire. */
    fun clear()

    /** Dismisses the currently showing snackbar (its onDismiss fires), if any. */
    fun dismissCurrentSnackbar()

    /** Dismisses the currently showing dialog as dismissed (onDismiss fires), if any. */
    fun dismissCurrentDialog()

    // --- Host-only completion (called by :app's NotificationHost) ---

    /**
     * Head snackbar finished rendering: fires the action callback (once)
     * if tapped, else [PendingSnackbar.onDismiss]; completes the waiter
     * and advances the queue. Idempotent.
     */
    fun completeSnackbar(id: String, actionPerformed: Boolean)

    /**
     * Head dialog was decided with [actionId] (null = dismissed without
     * picking an action): fires that action's callback (or the dialog's
     * onDismiss when null), completes the waiter, advances the queue.
     * Idempotent.
     */
    fun completeDialog(id: String, actionId: String?)

    /** Toast was handed to the platform presenter: removes it from the queue. Idempotent. */
    fun completeToast(id: String)
}

/** Default [NotificationCenter]: bounded FIFO deques + StateFlow snapshots. */
class DefaultNotificationCenter(
    private val logger: Logger = NoOpLogger,
) : NotificationCenter {

    private val lock = Any()
    private val snackbarQueue = ArrayDeque<PendingSnackbar>()
    private val dialogQueue = ArrayDeque<PendingDialog>()
    private val toastQueue = ArrayDeque<PendingToast>()

    private val _snackbars = MutableStateFlow<List<PendingSnackbar>>(emptyList())
    private val _dialogs = MutableStateFlow<List<PendingDialog>>(emptyList())
    private val _toasts = MutableStateFlow<List<PendingToast>>(emptyList())
    private val _hasActiveHost = MutableStateFlow(false)

    /** Count of composed hosts (normally 1; guarded by [lock]). */
    private var attachedHosts = 0

    override val snackbars: StateFlow<List<PendingSnackbar>> = _snackbars.asStateFlow()
    override val dialogs: StateFlow<List<PendingDialog>> = _dialogs.asStateFlow()
    override val toasts: StateFlow<List<PendingToast>> = _toasts.asStateFlow()
    override val hasActiveHost: StateFlow<Boolean> = _hasActiveHost.asStateFlow()

    override fun attachHost() {
        synchronized(lock) {
            attachedHosts++
            _hasActiveHost.value = true
        }
    }

    override fun detachHost() {
        synchronized(lock) {
            if (attachedHosts > 0) attachedHosts--
            _hasActiveHost.value = attachedHosts > 0
        }
    }

    /**
     * Loud signal for the wiring mistake of enqueueing before/without any
     * NotificationHost (e.g. a screen embedded standalone): the item is
     * still queued and will render if a host appears, but in a host-less
     * embedding it would otherwise vanish silently. Message text is never
     * logged (may contain user data).
     */
    private fun warnIfNoHost(kind: String) {
        if (!_hasActiveHost.value) {
            logger.error(
                TAG,
                "Notification enqueued with no NotificationHost attached (kind=$kind); " +
                    "it renders only once a host is composed",
            )
        }
    }

    override fun toast(
        message: UiText,
        duration: ToastDuration,
        severity: NotificationSeverity,
    ) {
        val pending = PendingToast(message = message, duration = duration, severity = severity)
        val accepted = synchronized(lock) {
            if (toastQueue.size >= MAX_TOASTS) {
                false
            } else {
                toastQueue.addLast(pending)
                publishToastsLocked()
                true
            }
        }
        if (!accepted) {
            logger.warn(TAG, "Toast dropped (queue full): severity=$severity")
        } else {
            warnIfNoHost("toast")
        }
    }

    override fun snackbar(
        message: UiText,
        action: SnackbarAction?,
        duration: SnackbarDuration,
        severity: NotificationSeverity,
        onDismiss: (() -> Unit)?,
    ): String {
        val pending = PendingSnackbar(
            message = message,
            action = action,
            duration = duration,
            severity = severity,
            onDismiss = onDismiss,
        )
        // "" when dropped (queue full): never hand out a live-looking id
        // for an item that is not queued (mirrors dialog()'s contract).
        return if (enqueueSnackbar(pending)) pending.id else ""
    }

    override suspend fun showSnackbar(
        message: UiText,
        action: SnackbarAction?,
        duration: SnackbarDuration,
        severity: NotificationSeverity,
        onDismiss: (() -> Unit)?,
    ): Boolean {
        val pending = PendingSnackbar(
            message = message,
            action = action,
            duration = duration,
            severity = severity,
            onDismiss = onDismiss,
        )
        if (!enqueueSnackbar(pending)) return false
        return try {
            pending.result.await()
        } catch (t: CancellationException) {
            cancel(pending.id)
            throw t
        }
    }

    override suspend fun showDialog(
        title: UiText,
        message: UiText,
        actions: List<PendingDialogAction>,
        severity: NotificationSeverity,
        dismissible: Boolean,
        onDismiss: (() -> Unit)?,
    ): String? {
        // Model validation (e.g. duplicate action ids) must not escape
        // into the caller's coroutine: suspend APIs always complete, so
        // an invalid dialog is logged and dropped with the default result.
        val pending = try {
            PendingDialog(
                title = title,
                message = message,
                actions = actions,
                severity = severity,
                dismissible = dismissible,
                onDismiss = onDismiss,
            )
        } catch (t: IllegalArgumentException) {
            logger.error(TAG, "Dialog dropped (invalid actions): ${t.typeDisplayName()}", t)
            return null
        }
        if (!enqueueDialog(pending)) return null
        return try {
            pending.result.await()
        } catch (t: CancellationException) {
            cancel(pending.id)
            throw t
        }
    }

    override fun dialog(
        title: UiText,
        message: UiText,
        actions: List<PendingDialogAction>,
        severity: NotificationSeverity,
        dismissible: Boolean,
        onDismiss: (() -> Unit)?,
    ): String {
        val pending = try {
            PendingDialog(
                title = title,
                message = message,
                actions = actions,
                severity = severity,
                dismissible = dismissible,
                onDismiss = onDismiss,
            )
        } catch (t: IllegalArgumentException) {
            logger.error(TAG, "Dialog dropped (invalid actions): ${t.typeDisplayName()}", t)
            return ""
        }
        // "" when dropped (queue full), same contract as the invalid path.
        return if (enqueueDialog(pending)) pending.id else ""
    }

    override suspend fun confirmDialog(
        title: UiText,
        message: UiText,
        confirmLabel: UiText,
        dismissLabel: UiText?,
        destructive: Boolean,
        severity: NotificationSeverity,
        dismissible: Boolean,
        extraActions: List<PendingDialogAction>,
        onConfirm: (() -> Unit)?,
        onDismiss: (() -> Unit)?,
    ): Boolean {
        val confirmAction = PendingDialogAction(
            label = confirmLabel,
            role = if (destructive) DialogActionRole.DESTRUCTIVE else DialogActionRole.CONFIRM,
            onClick = onConfirm,
        )
        val dismissAction = dismissLabel?.let { label ->
            // onDismiss is delivered through PendingDialog.onDismiss when the
            // DISMISS action is completed; keeping onClick null avoids firing
            // the same callback twice in completeDialog().
            PendingDialogAction(label = label, role = DialogActionRole.DISMISS)
        }
        // Extra actions are documented as neutral buttons. Normalize any
        // non-neutral role so an extra cannot hijack PendingDialog's
        // confirm/dismiss getters (which select by role, not by position).
        val normalizedExtras = extraActions.map { extra ->
            if (extra.role == DialogActionRole.NEUTRAL) {
                extra
            } else {
                PendingDialogAction(
                    id = extra.id,
                    label = extra.label,
                    role = DialogActionRole.NEUTRAL,
                    onClick = extra.onClick,
                )
            }
        }
        val tapped = showDialog(
            title = title,
            message = message,
            actions = listOfNotNull(dismissAction) + normalizedExtras + confirmAction,
            severity = severity,
            dismissible = dismissible,
            onDismiss = onDismiss,
        )
        return tapped == confirmAction.id
    }

    override suspend fun alertDialog(
        title: UiText,
        message: UiText,
        confirmLabel: UiText,
        severity: NotificationSeverity,
        onConfirm: (() -> Unit)?,
    ) {
        confirmDialog(
            title = title,
            message = message,
            confirmLabel = confirmLabel,
            severity = severity,
            onConfirm = onConfirm,
        )
    }

    override fun cancel(id: String) {
        val snackbar = synchronized(lock) { removeSnackbarLocked(id) }
        val dialog = synchronized(lock) { removeDialogLocked(id) }
        val toast = synchronized(lock) { removeToastLocked(id) }
        // Complete outside the lock: waiters may enqueue follow-ups inline.
        snackbar?.result?.complete(false)
        dialog?.result?.complete(null)
        if (snackbar != null || dialog != null || toast != null) {
            logger.debug(TAG, "Notification cancelled: id=$id")
        }
    }

    override fun clear() {
        val pendingSnackbars: List<PendingSnackbar>
        val pendingDialogs: List<PendingDialog>
        synchronized(lock) {
            pendingSnackbars = snackbarQueue.toList()
            pendingDialogs = dialogQueue.toList()
            snackbarQueue.clear()
            dialogQueue.clear()
            toastQueue.clear()
            publishAllLocked()
        }
        pendingSnackbars.forEach { it.result.complete(false) }
        pendingDialogs.forEach { it.result.complete(null) }
        if (pendingSnackbars.isNotEmpty() || pendingDialogs.isNotEmpty()) {
            logger.debug(
                TAG,
                "Notification queues cleared (snackbars=${pendingSnackbars.size}, dialogs=${pendingDialogs.size})",
            )
        }
    }

    override fun dismissCurrentSnackbar() {
        val head = synchronized(lock) { snackbarQueue.firstOrNull() } ?: return
        completeSnackbar(head.id, actionPerformed = false)
    }

    override fun dismissCurrentDialog() {
        val head = synchronized(lock) { dialogQueue.firstOrNull() } ?: return
        completeDialog(head.id, actionId = null)
    }

    override fun completeSnackbar(id: String, actionPerformed: Boolean) {
        val pending = synchronized(lock) { removeSnackbarLocked(id) } ?: return
        // Only the remover reaches here: callbacks fire exactly once.
        if (actionPerformed) {
            runCallback(id, "snackbar action") { pending.action?.onClick?.invoke() }
        } else {
            runCallback(id, "snackbar onDismiss") { pending.onDismiss?.invoke() }
        }
        pending.result.complete(actionPerformed)
    }

    override fun completeDialog(id: String, actionId: String?) {
        val pending = synchronized(lock) { removeDialogLocked(id) } ?: return
        val action = actionId?.let { tapped -> pending.actions.firstOrNull { it.id == tapped } }
        if (action != null) {
            runCallback(id, "dialog action") { action.onClick?.invoke() }
        }
        // A DISMISS-role button is also a dismissal: both its own onClick (if
        // supplied) and the dialog-level onDismiss fire once.
        if (action == null || action.role == DialogActionRole.DISMISS) {
            runCallback(id, "dialog onDismiss") { pending.onDismiss?.invoke() }
        }
        pending.result.complete(action?.id)
    }

    override fun completeToast(id: String) {
        synchronized(lock) { removeToastLocked(id) }
    }

    /**
     * Runs a notification callback outside the lock. Any escape — Exception
     * or Error alike (a callback throwing AssertionError/NimplementedError
     * must not crash the host click path or strand the waiter whose
     * `result.complete` sits after this call) — is logged and swallowed:
     * the queue has already advanced past this item.
     */
    private inline fun runCallback(id: String, what: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            logger.warn(TAG, "$what callback failed: id=$id", t)
        }
    }

    // --- internals (all *Locked helpers run under `lock`) ---

    // Overflow handling (log + deferred completion) runs AFTER the lock is
    // released: completing a deferred can resume its waiter inline
    // (Main.immediate/Unconfined), and that code must never run under `lock`.
    private fun enqueueSnackbar(pending: PendingSnackbar): Boolean {
        val accepted = synchronized(lock) {
            if (snackbarQueue.size >= MAX_SNACKBARS) {
                false
            } else {
                snackbarQueue.addLast(pending)
                publishSnackbarsLocked()
                true
            }
        }
        if (!accepted) {
            logger.warn(TAG, "Snackbar dropped (queue full): severity=${pending.severity}")
            pending.result.complete(false)
        } else {
            warnIfNoHost("snackbar")
        }
        return accepted
    }

    private fun enqueueDialog(pending: PendingDialog): Boolean {
        val accepted = synchronized(lock) {
            if (dialogQueue.size >= MAX_DIALOGS) {
                false
            } else {
                dialogQueue.addLast(pending)
                publishDialogsLocked()
                true
            }
        }
        if (!accepted) {
            logger.warn(
                TAG,
                "Dialog dropped (queue full): severity=${pending.severity}, actions=${pending.actions.size}",
            )
            pending.result.complete(null)
        } else {
            warnIfNoHost("dialog")
        }
        return accepted
    }

    private fun removeSnackbarLocked(id: String): PendingSnackbar? {
        val found = snackbarQueue.firstOrNull { it.id == id } ?: return null
        snackbarQueue.remove(found)
        publishSnackbarsLocked()
        return found
    }

    private fun removeDialogLocked(id: String): PendingDialog? {
        val found = dialogQueue.firstOrNull { it.id == id } ?: return null
        dialogQueue.remove(found)
        publishDialogsLocked()
        return found
    }

    private fun removeToastLocked(id: String): PendingToast? {
        val found = toastQueue.firstOrNull { it.id == id } ?: return null
        toastQueue.remove(found)
        publishToastsLocked()
        return found
    }

    private fun publishSnackbarsLocked() {
        _snackbars.value = snackbarQueue.toList()
    }

    private fun publishDialogsLocked() {
        _dialogs.value = dialogQueue.toList()
    }

    private fun publishToastsLocked() {
        _toasts.value = toastQueue.toList()
    }

    private fun publishAllLocked() {
        publishSnackbarsLocked()
        publishDialogsLocked()
        publishToastsLocked()
    }

    companion object {
        private const val TAG = "Notifications"

        /** Hard caps: overflow drops the incoming item (see class docs). */
        const val MAX_SNACKBARS: Int = 32
        const val MAX_DIALOGS: Int = 8
        const val MAX_TOASTS: Int = 16
    }
}
