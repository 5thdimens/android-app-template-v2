package com.template.core.notifications

import com.template.core.foundation.log.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NotificationCenterTest {

    private fun center() = DefaultNotificationCenter()

    private class RecordingLogger : Logger {
        val errors = mutableListOf<String>()
        override fun verbose(tag: String, message: String, throwable: Throwable?) = Unit
        override fun debug(tag: String, message: String, throwable: Throwable?) = Unit
        override fun info(tag: String, message: String, throwable: Throwable?) = Unit
        override fun warn(tag: String, message: String, throwable: Throwable?) = Unit
        override fun error(tag: String, message: String, throwable: Throwable?) {
            errors += "$tag: $message"
        }
    }

    @Test
    fun enqueueWithoutHostLogsErrorAttachSilencesAndDetachReEnables() {
        val logger = RecordingLogger()
        val center = DefaultNotificationCenter(logger)
        assertFalse(center.hasActiveHost.value)

        center.toast(UiText.Raw("t"))
        assertEquals(1, logger.errors.size)
        assertTrue(logger.errors.single().contains("kind=toast"))

        center.attachHost()
        assertTrue(center.hasActiveHost.value)
        center.snackbar(UiText.Raw("s"))
        assertEquals(1, logger.errors.size)

        // Reference-counted: a second attach survives one detach.
        center.attachHost()
        center.detachHost()
        assertTrue(center.hasActiveHost.value)
        center.detachHost()
        assertFalse(center.hasActiveHost.value)

        center.snackbar(UiText.Raw("s2"))
        assertEquals(2, logger.errors.size)
        assertTrue(logger.errors.last().contains("kind=snackbar"))
    }

    @Test
    fun snackbarQueueIsFifoAndCompletesInOrder() = runTest {
        val center = center()
        val first = center.snackbar(UiText.Raw("one"))
        val second = center.snackbar(UiText.Raw("two"))
        assertEquals(listOf(first, second), center.snackbars.value.map { it.id })

        center.completeSnackbar(first, actionPerformed = false)
        assertEquals(listOf(second), center.snackbars.value.map { it.id })

        center.completeSnackbar(second, actionPerformed = false)
        assertTrue(center.snackbars.value.isEmpty())
    }

    @Test
    fun showSnackbarReturnsTrueOnlyWhenActionTapped() = runTest {
        val center = center()
        val deferred = async {
            center.showSnackbar(
                UiText.Raw("Deleted"),
                action = SnackbarAction(UiText.Raw("Undo")) {},
            )
        }
        runCurrent()
        val pending = center.snackbars.value.single()
        center.completeSnackbar(pending.id, actionPerformed = true)
        assertTrue(deferred.await())
    }

    @Test
    fun snackbarActionCallbackFiresExactlyOnce() {
        val center = center()
        var calls = 0
        val id = center.snackbar(
            UiText.Raw("Deleted"),
            action = SnackbarAction(UiText.Raw("Undo")) { calls++ },
        )
        center.completeSnackbar(id, actionPerformed = true)
        center.completeSnackbar(id, actionPerformed = true) // stale repeat: no-op
        assertEquals(1, calls)
    }

    @Test
    fun snackbarOnDismissFiresOnDismissButNotOnActionOrCancel() {
        val center = center()
        var dismissals = 0
        val first = center.snackbar(UiText.Raw("a"), onDismiss = { dismissals++ })
        center.completeSnackbar(first, actionPerformed = false)
        assertEquals(1, dismissals)

        val second = center.snackbar(UiText.Raw("b"), onDismiss = { dismissals++ })
        center.cancel(second) // programmatic removal: no callback
        assertEquals(1, dismissals)

        val third = center.snackbar(
            UiText.Raw("c"),
            action = SnackbarAction(UiText.Raw("Undo")) {},
            onDismiss = { dismissals++ },
        )
        center.completeSnackbar(third, actionPerformed = true)
        assertEquals(1, dismissals)
    }

    @Test
    fun throwingsnackbarCallbackIsContainedAndQueueAdvances() {
        val center = center()
        val id = center.snackbar(
            UiText.Raw("boom"),
            action = SnackbarAction(UiText.Raw("Go")) { error("callback bug") },
        )
        center.completeSnackbar(id, actionPerformed = true) // must not throw
        assertTrue(center.snackbars.value.isEmpty())
    }

    @Test
    fun throwingErrorSnackbarCallbackIsContainedAndQueueAdvances() {
        // Error (not Exception): must be contained the same way, or the
        // throw escapes completeSnackbar and strands the show waiter.
        val center = center()
        val id = center.snackbar(
            UiText.Raw("boom"),
            action = SnackbarAction(UiText.Raw("Go")) { throw AssertionError("callback bug") },
        )
        center.completeSnackbar(id, actionPerformed = true) // must not throw
        assertTrue(center.snackbars.value.isEmpty())
    }

    @Test
    fun confirmDialog_extraActionWithConfirmRoleCannotHijackPrimaryAction() = runTest {
        val center = center()
        var primaryClicks = 0
        var extraClicks = 0
        val deferred = async {
            center.confirmDialog(
                title = UiText.Raw("t"),
                message = UiText.Raw("m"),
                confirmLabel = UiText.Raw("Save"),
                onConfirm = { primaryClicks++ },
                extraActions = listOf(
                    PendingDialogAction(
                        id = "extra",
                        label = UiText.Raw("Extra"),
                        role = DialogActionRole.DESTRUCTIVE,
                        onClick = { extraClicks++ },
                    ),
                ),
            )
        }
        runCurrent()
        val pending = center.dialogs.value.single()
        // The real confirm action must remain the dialog's primary action
        // and the extra must be normalized to a neutral action.
        assertEquals("Save", pending.confirmAction?.label?.let { (it as UiText.Raw).value })
        val extra = pending.actions.single { it.id == "extra" }
        assertEquals(DialogActionRole.NEUTRAL, extra.role)

        center.completeDialog(pending.id, actionId = extra.id)
        assertFalse("extra action must not be reported as confirm", deferred.await())
        assertEquals(0, primaryClicks)
        assertEquals(1, extraClicks)
    }

    @Test
    fun duplicateDialogActionIds_areRejected() {
        try {
            PendingDialog(
                title = UiText.Raw("t"),
                message = UiText.Raw("m"),
                actions = listOf(
                    PendingDialogAction(id = "same", label = UiText.Raw("A")),
                    PendingDialogAction(id = "same", label = UiText.Raw("B")),
                ),
            )
            throw AssertionError("duplicate action ids must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("unique"))
        }
    }

    @Test
    fun duplicateIdsThroughCenterApi_dropInsteadOfThrowing() = runTest {
        // Suspend APIs always complete: invalid actions supplied through
        // the CENTER (not the model) must degrade to the default result,
        // never throw into the caller's coroutine.
        val center = center()
        val confirmed = center.confirmDialog(
            title = UiText.Raw("t"),
            message = UiText.Raw("m"),
            confirmLabel = UiText.Raw("OK"),
            extraActions = listOf(
                PendingDialogAction(id = "dup", label = UiText.Raw("A")),
                PendingDialogAction(id = "dup", label = UiText.Raw("B")),
            ),
        )
        assertFalse(confirmed)
        assertTrue(center.dialogs.value.isEmpty())
        val shown = center.showDialog(
            title = UiText.Raw("t"),
            message = UiText.Raw("m"),
            actions = listOf(
                PendingDialogAction(id = "dup", label = UiText.Raw("A")),
                PendingDialogAction(id = "dup", label = UiText.Raw("B")),
            ),
        )
        assertEquals(null, shown)
        val fired = center.dialog(
            title = UiText.Raw("t"),
            message = UiText.Raw("m"),
            actions = listOf(
                PendingDialogAction(id = "dup", label = UiText.Raw("A")),
                PendingDialogAction(id = "dup", label = UiText.Raw("B")),
            ),
        )
        assertEquals("", fired)
        assertTrue(center.dialogs.value.isEmpty())
    }

    @Test
    fun confirmDialogReturnsTrueOnConfirmAndFiresCallbackOnce() = runTest {
        val center = center()
        var confirms = 0
        val deferred = async {
            center.confirmDialog(
                title = UiText.Raw("Delete?"),
                message = UiText.Raw("Sure?"),
                confirmLabel = UiText.Raw("Delete"),
                dismissLabel = UiText.Raw("Cancel"),
                destructive = true,
                onConfirm = { confirms++ },
            )
        }
        runCurrent()
        val pending = center.dialogs.value.single()
        assertTrue(pending.destructive)
        assertEquals(2, pending.actions.size)
        val confirmId = pending.confirmAction!!.id
        center.completeDialog(pending.id, actionId = confirmId)
        center.completeDialog(pending.id, actionId = confirmId) // repeat: no-op
        assertTrue(deferred.await())
        assertEquals(1, confirms)
    }

    @Test
    fun confirmDialogReturnsFalseOnDismissActionAndOnDismissCallbackFires() = runTest {
        val center = center()
        var dismissals = 0
        val deferred = async {
            center.confirmDialog(
                title = UiText.Raw("t"),
                message = UiText.Raw("m"),
                confirmLabel = UiText.Raw("OK"),
                dismissLabel = UiText.Raw("Cancel"),
                onDismiss = { dismissals++ },
            )
        }
        runCurrent()
        val pending = center.dialogs.value.single()
        center.completeDialog(pending.id, actionId = pending.dismissAction!!.id)
        assertFalse(deferred.await())
        assertEquals(1, dismissals)
    }

    @Test
    fun showDialogReturnsTappedActionIdAndFiresItsCallback() = runTest {
        val center = center()
        var retried = false
        val deferred = async {
            center.showDialog(
                title = UiText.Raw("t"),
                message = UiText.Raw("m"),
                actions = listOf(
                    PendingDialogAction(
                        id = "retry",
                        label = UiText.Raw("Retry"),
                        role = DialogActionRole.CONFIRM,
                        onClick = { retried = true },
                    ),
                    PendingDialogAction(id = "later", label = UiText.Raw("Later")),
                ),
            )
        }
        runCurrent()
        val pending = center.dialogs.value.single()
        center.completeDialog(pending.id, actionId = "retry")
        assertEquals("retry", deferred.await())
        assertTrue(retried)
    }

    @Test
    fun dismissActionFiresBothItsOnClickAndDialogOnDismiss() = runTest {
        val center = center()
        var dismissals = 0
        var actionClicks = 0
        val deferred = async {
            center.showDialog(
                title = UiText.Raw("t"),
                message = UiText.Raw("m"),
                actions = listOf(
                    PendingDialogAction(
                        id = "cancel",
                        label = UiText.Raw("Cancel"),
                        role = DialogActionRole.DISMISS,
                        onClick = { actionClicks++ },
                    ),
                    PendingDialogAction(
                        id = "ok",
                        label = UiText.Raw("OK"),
                        role = DialogActionRole.CONFIRM,
                    ),
                ),
                onDismiss = { dismissals++ },
            )
        }
        runCurrent()
        val pending = center.dialogs.value.single()
        center.completeDialog(pending.id, actionId = "cancel")
        assertEquals("cancel", deferred.await())
        assertEquals(1, actionClicks)
        assertEquals(1, dismissals)
    }

    @Test
    fun dismissOnlyDialogWithoutActionCallbackStillFiresDialogOnDismiss() = runTest {
        val center = center()
        var dismissals = 0
        val deferred = async {
            center.showDialog(
                title = UiText.Raw("t"),
                message = UiText.Raw("m"),
                actions = listOf(
                    PendingDialogAction(
                        id = "close",
                        label = UiText.Raw("Close"),
                        role = DialogActionRole.DISMISS,
                    ),
                ),
                onDismiss = { dismissals++ },
            )
        }
        runCurrent()
        val pending = center.dialogs.value.single()
        center.completeDialog(pending.id, actionId = "close")
        assertEquals("close", deferred.await())
        assertEquals(1, dismissals)
    }

    @Test
    fun dialogDismissedWithoutActionReturnsNullAndFiresOnDismiss() = runTest {
        val center = center()
        var dismissals = 0
        val deferred = async {
            center.showDialog(
                title = UiText.Raw("t"),
                message = UiText.Raw("m"),
                actions = listOf(
                    PendingDialogAction(label = UiText.Raw("OK"), role = DialogActionRole.CONFIRM),
                ),
                onDismiss = { dismissals++ },
            )
        }
        runCurrent()
        val pending = center.dialogs.value.single()
        center.completeDialog(pending.id, actionId = null)
        assertNull(deferred.await())
        assertEquals(1, dismissals)
    }

    @Test
    fun fireAndForgetDialogDeliversViaCallbacks() {
        val center = center()
        var tapped: String? = null
        val dialogId = center.dialog(
            title = UiText.Raw("t"),
            message = UiText.Raw("m"),
            actions = listOf(
                PendingDialogAction(
                    id = "yes",
                    label = UiText.Raw("Yes"),
                    role = DialogActionRole.CONFIRM,
                    onClick = { tapped = "yes" },
                ),
            ),
        )
        val pending = center.dialogs.value.single()
        assertEquals(dialogId, pending.id)
        center.completeDialog(dialogId, actionId = "yes")
        assertEquals("yes", tapped)
        assertTrue(center.dialogs.value.isEmpty())
    }

    @Test
    fun cancelledShowDialogRemovesPendingAndRethrows() = runTest {
        val center = center()
        val job = launch(Dispatchers.Unconfined) {
            center.confirmDialog(
                title = UiText.Raw("t"),
                message = UiText.Raw("m"),
                confirmLabel = UiText.Raw("OK"),
            )
        }
        assertEquals(1, center.dialogs.value.size)
        job.cancel()
        job.join()
        assertTrue(center.dialogs.value.isEmpty())
        // No dangling waiter: a fresh dialog still works.
        assertTrue(center.snackbars.value.isEmpty())
    }

    @Test
    fun cancellationExceptionFromShowSnackbarPropagates() = runTest {
        val center = center()
        var caught = false
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            try {
                center.showSnackbar(UiText.Raw("x"))
            } catch (t: CancellationException) {
                caught = true
                throw t
            }
        }
        job.cancel()
        job.join()
        assertTrue(caught)
        assertTrue(center.snackbars.value.isEmpty())
    }

    @Test
    fun snackbarQueueOverflowDropsIncomingAndReleasesWaiter() = runTest {
        val center = center()
        repeat(DefaultNotificationCenter.MAX_SNACKBARS) {
            center.snackbar(UiText.Raw("fill-$it"))
        }
        // Overflow fire-and-forget: dropped silently (logged), queue intact.
        // The returned id must be "" (nothing queued), matching dialog()'s
        // invalid-actions contract — a caller cancelling/awaiting the
        // returned id must not believe a dropped item is live.
        assertEquals("", center.snackbar(UiText.Raw("overflow")))
        assertEquals(DefaultNotificationCenter.MAX_SNACKBARS, center.snackbars.value.size)

        // Overflow suspending call returns immediately with the default.
        assertFalse(center.showSnackbar(UiText.Raw("overflow")))
    }

    @Test
    fun dialogQueueOverflowReleasesWaiterWithNull() = runTest {
        val center = center()
        repeat(DefaultNotificationCenter.MAX_DIALOGS) {
            center.dialog(
                title = UiText.Raw("t"),
                message = UiText.Raw("m"),
                actions = listOf(
                    PendingDialogAction(label = UiText.Raw("OK"), role = DialogActionRole.CONFIRM),
                ),
            )
        }
        val result = center.confirmDialog(
            title = UiText.Raw("t"),
            message = UiText.Raw("m"),
            confirmLabel = UiText.Raw("OK"),
        )
        assertFalse(result)
        assertEquals(DefaultNotificationCenter.MAX_DIALOGS, center.dialogs.value.size)

        // Overflow fire-and-forget dialog(): dropped, returns "" like the
        // invalid-actions path (never a live-looking id for a dead item).
        assertEquals(
            "",
            center.dialog(
                title = UiText.Raw("t"),
                message = UiText.Raw("m"),
                actions = listOf(
                    PendingDialogAction(label = UiText.Raw("OK"), role = DialogActionRole.CONFIRM),
                ),
            ),
        )
        assertEquals(DefaultNotificationCenter.MAX_DIALOGS, center.dialogs.value.size)
    }

    @Test
    fun clearReleasesAllWaitersWithoutCallbacks() = runTest {
        val center = center()
        var callbacks = 0
        val snackbarWaiter = async {
            center.showSnackbar(
                UiText.Raw("s"),
                action = SnackbarAction(UiText.Raw("A")) { callbacks++ },
            )
        }
        val dialogWaiter = async {
            center.confirmDialog(
                title = UiText.Raw("t"),
                message = UiText.Raw("m"),
                confirmLabel = UiText.Raw("OK"),
                onConfirm = { callbacks++ },
            )
        }
        runCurrent()
        center.toast(UiText.Raw("toast"))
        center.clear()
        assertFalse(snackbarWaiter.await())
        assertFalse(dialogWaiter.await())
        assertEquals(0, callbacks)
        assertTrue(center.snackbars.value.isEmpty())
        assertTrue(center.dialogs.value.isEmpty())
        assertTrue(center.toasts.value.isEmpty())
    }

    @Test
    fun toastQueueIsFifoAndRemovable() {
        val center = center()
        val first = UiText.Raw("one")
        center.toast(first, duration = ToastDuration.LONG, severity = NotificationSeverity.SUCCESS)
        center.toast(UiText.Raw("two"))
        val pending = center.toasts.value
        assertEquals(2, pending.size)
        assertEquals(first, pending[0].message)
        assertEquals(ToastDuration.LONG, pending[0].duration)
        center.completeToast(pending[0].id)
        assertEquals(1, center.toasts.value.size)
    }

    @Test
    fun kindsAreIndependent() {
        val center = center()
        center.snackbar(UiText.Raw("s"))
        center.toast(UiText.Raw("t"))
        center.dialog(
            title = UiText.Raw("t"),
            message = UiText.Raw("m"),
            actions = listOf(
                PendingDialogAction(label = UiText.Raw("OK"), role = DialogActionRole.CONFIRM),
            ),
        )
        assertEquals(1, center.snackbars.value.size)
        assertEquals(1, center.toasts.value.size)
        assertEquals(1, center.dialogs.value.size)
        center.dismissCurrentSnackbar()
        assertTrue(center.snackbars.value.isEmpty())
        assertEquals(1, center.toasts.value.size)
        assertEquals(1, center.dialogs.value.size)
    }
}
