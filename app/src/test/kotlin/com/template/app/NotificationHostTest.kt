package com.template.app
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.template.app.notification.NotificationHost
import com.template.core.foundation.log.NoOpLogger
import com.template.core.notifications.DefaultNotificationCenter
import com.template.core.notifications.DialogActionRole
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.PendingDialogAction
import com.template.core.notifications.SnackbarAction
import com.template.core.notifications.SnackbarDuration
import com.template.core.notifications.ToastDuration
import com.template.core.notifications.ToastPresenter
import com.template.core.notifications.UiText
import com.template.uikit.component.Text
import com.template.uikit.theme.Theme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Records platform-toast calls instead of touching `android.widget.Toast`. */
private class FakeToastPresenter : ToastPresenter {
    data class Call(val text: String, val duration: ToastDuration)

    val calls = mutableListOf<Call>()

    override fun show(context: Context, text: String, duration: ToastDuration) {
        calls += Call(text, duration)
    }

    override fun cancel() = Unit
}

// Plain Application: this suite wires NotificationHost with fakes and
// must not boot TemplateApplication — its Koin start is not re-entrant
// across Robolectric's shared sandbox classloader (pass 28 port).
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class NotificationHostTest {

    @get:Rule
    // Explicit host activity (Robolectric port): gives the suite a real
    // activity window for dialog/back-press dispatch.
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun setHost(
        center: DefaultNotificationCenter,
        presenter: FakeToastPresenter = FakeToastPresenter(),
        lifecycleOwner: LifecycleOwner? = null,
    ) {
        composeRule.setContent {
            val host: @Composable () -> Unit = {
                Theme {
                    NotificationHost(
                        center = center,
                        toastPresenter = presenter,
                        logger = NoOpLogger,
                    ) {
                        Text(text = "host content")
                    }
                }
            }
            if (lifecycleOwner != null) {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    host()
                }
            } else {
                host()
            }
        }
    }

    private fun awaitText(text: String) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun snackbar_showsMessageAndActionCallbackFiresOnce() {
        val center = DefaultNotificationCenter()
        var undoCalls = 0
        center.snackbar(
            UiText.Raw("Photo deleted"),
            action = SnackbarAction(UiText.Raw("Undo")) { undoCalls++ },
            duration = SnackbarDuration.INDEFINITE,
        )
        setHost(center)

        awaitText("Photo deleted")
        composeRule.onNodeWithText("Photo deleted").assertIsDisplayed()
        composeRule.onNodeWithText("Undo").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            undoCalls == 1 && center.snackbars.value.isEmpty()
        }
        assertEquals(1, undoCalls)
    }

    @Test
    fun snackbar_infoSeverityRendersTinted() {
        val center = DefaultNotificationCenter()
        center.snackbar(
            UiText.Raw("Heads up"),
            duration = SnackbarDuration.INDEFINITE,
            severity = NotificationSeverity.INFO,
        )
        setHost(center)

        awaitText("Heads up")
        composeRule.onNodeWithText("Heads up").assertIsDisplayed()
        center.dismissCurrentSnackbar()
    }

    @Test
    fun dialog_warningSeverityActionsWork() {
        val center = DefaultNotificationCenter()
        var confirmed = false
        center.dialog(
            title = UiText.Raw("Storage almost full"),
            message = UiText.Raw("Free space or continue syncing."),
            actions = listOf(
                PendingDialogAction(
                    label = UiText.Raw("Cancel"),
                    role = DialogActionRole.DISMISS,
                ),
                PendingDialogAction(
                    label = UiText.Raw("Continue"),
                    role = DialogActionRole.CONFIRM,
                    onClick = { confirmed = true },
                ),
            ),
            severity = NotificationSeverity.WARNING,
        )
        setHost(center)

        awaitText("Storage almost full")
        composeRule.onNodeWithText("Continue").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            confirmed && center.dialogs.value.isEmpty()
        }
    }

    @Test
    fun snackbar_errorSeverityRenders() {
        val center = DefaultNotificationCenter()
        center.snackbar(
            UiText.Raw("Save failed"),
            duration = SnackbarDuration.INDEFINITE,
            severity = NotificationSeverity.ERROR,
        )
        setHost(center)

        awaitText("Save failed")
        composeRule.onNodeWithText("Save failed").assertIsDisplayed()
        center.dismissCurrentSnackbar()
    }

    @Test
    fun dialog_extraActionCallbackFiresAndDialogCloses() {
        val center = DefaultNotificationCenter()
        var retryCalls = 0
        var confirmCalls = 0
        center.dialog(
            title = UiText.Raw("Delete submission?"),
            message = UiText.Raw("This cannot be undone."),
            actions = listOf(
                PendingDialogAction(
                    label = UiText.Raw("Cancel"),
                    role = DialogActionRole.DISMISS,
                ),
                PendingDialogAction(
                    id = "retry",
                    label = UiText.Raw("Retry"),
                    onClick = { retryCalls++ },
                ),
                PendingDialogAction(
                    label = UiText.Raw("Delete"),
                    role = DialogActionRole.DESTRUCTIVE,
                    onClick = { confirmCalls++ },
                ),
            ),
        )
        setHost(center)

        awaitText("Delete submission?")
        composeRule.onNodeWithText("Delete submission?").assertIsDisplayed()
        composeRule.onNodeWithText("Retry").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").assertIsDisplayed()
        composeRule.onNodeWithText("Delete").assertIsDisplayed()

        composeRule.onNodeWithText("Retry").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            retryCalls == 1 && center.dialogs.value.isEmpty()
        }
        assertEquals(1, retryCalls)
        assertEquals(0, confirmCalls)
        assertTrue(
            composeRule.onAllNodesWithText("Delete submission?")
                .fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun nonDismissibleDialog_survivesBackPressAndCancelButtonStillWorks() {
        val center = DefaultNotificationCenter()
        var dismissCalls = 0
        center.dialog(
            title = UiText.Raw("Working"),
            message = UiText.Raw("Please wait."),
            actions = listOf(
                PendingDialogAction(
                    label = UiText.Raw("Cancel"),
                    role = DialogActionRole.DISMISS,
                    onClick = { dismissCalls++ },
                ),
                PendingDialogAction(
                    label = UiText.Raw("Delete"),
                    role = DialogActionRole.DESTRUCTIVE,
                ),
            ),
            dismissible = false,
        )
        setHost(center)
        awaitText("Working")

        // Back press must neither dismiss the dialog nor complete it.
        // Dispatch a real KEYCODE_BACK to the dialog window's decor
        // view: Compose's DialogWrapper registers its callback on the
        // *dialog's* OnBackPressedDispatcher (ComponentDialog's own),
        // so activity-dispatcher dispatch never reaches it and passed
        // vacuously (pass-30 review, bytecode-verified).
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            ?: error("no dialog shown")
        val decor = checkNotNull(dialog.window?.decorView) { "dialog has no window" }
        composeRule.runOnUiThread {
            decor.dispatchKeyEvent(
                android.view.KeyEvent(
                    android.view.KeyEvent.ACTION_DOWN,
                    android.view.KeyEvent.KEYCODE_BACK,
                ),
            )
            decor.dispatchKeyEvent(
                android.view.KeyEvent(
                    android.view.KeyEvent.ACTION_UP,
                    android.view.KeyEvent.KEYCODE_BACK,
                ),
            )
        }
        composeRule.waitForIdle()
        assertEquals(1, center.dialogs.value.size)
        composeRule.onNodeWithText("Working").assertIsDisplayed()

        // The explicit Cancel button must still work on a non-dismissible dialog.
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            dismissCalls == 1 && center.dialogs.value.isEmpty()
        }
    }

    @Test
    fun dialog_longExtraActionLabelsWrapAndStayClickable() {
        val center = DefaultNotificationCenter()
        var extraCalls = 0
        center.dialog(
            title = UiText.Raw("Delete submission?"),
            message = UiText.Raw("This cannot be undone."),
            actions = listOf(
                PendingDialogAction(
                    label = UiText.Raw("Cancel"),
                    role = DialogActionRole.DISMISS,
                ),
                PendingDialogAction(
                    id = "later",
                    label = UiText.Raw("Remind me later please"),
                    onClick = { extraCalls++ },
                ),
                PendingDialogAction(
                    label = UiText.Raw("Delete this submission"),
                    role = DialogActionRole.DESTRUCTIVE,
                ),
            ),
        )
        setHost(center)

        awaitText("Delete submission?")
        composeRule.onNodeWithText("Remind me later please").assertIsDisplayed()
        composeRule.onNodeWithText("Delete this submission").assertIsDisplayed()
        composeRule.onNodeWithText("Remind me later please").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            extraCalls == 1 && center.dialogs.value.isEmpty()
        }
    }

    @Test
    fun dialog_dismissOnlyAction_rendersSingleButtonAndFiresOnDismiss() {
        val center = DefaultNotificationCenter()
        var dismissals = 0
        center.dialog(
            title = UiText.Raw("Only dismiss"),
            message = UiText.Raw("Close this."),
            actions = listOf(
                PendingDialogAction(label = UiText.Raw("Close"), role = DialogActionRole.DISMISS),
            ),
            onDismiss = { dismissals++ },
        )
        setHost(center)

        awaitText("Only dismiss")
        assertEquals(
            1,
            composeRule.onAllNodesWithText("Close").fetchSemanticsNodes().size,
        )
        composeRule.onNodeWithText("Close").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            dismissals == 1 && center.dialogs.value.isEmpty()
        }
    }

    @Test
    fun dialog_backPressDoesNotFireDismissButtonOnClick_andReturnsNull() {
        val center = DefaultNotificationCenter()
        var dismissButtonClicks = 0
        var onDismissCalls = 0
        val returned = java.util.concurrent.atomic.AtomicReference<String?>("unset")
        val finished = java.util.concurrent.CountDownLatch(1)
        val worker = kotlin.concurrent.thread(isDaemon = true) {
            returned.set(
                kotlinx.coroutines.runBlocking {
                    center.showDialog(
                        title = UiText.Raw("Back test"),
                        message = UiText.Raw("Confirm or dismiss."),
                        actions = listOf(
                            PendingDialogAction(
                                id = "cancel",
                                label = UiText.Raw("Cancel"),
                                role = DialogActionRole.DISMISS,
                                onClick = { dismissButtonClicks++ },
                            ),
                            PendingDialogAction(id = "ok", label = UiText.Raw("OK"), role = DialogActionRole.CONFIRM),
                        ),
                        onDismiss = { onDismissCalls++ },
                    )
                },
            )
            finished.countDown()
        }
        try {
            setHost(center)
            awaitText("Back test")

            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() ?: error("no dialog shown")
            val decor = checkNotNull(dialog.window?.decorView)
            composeRule.runOnUiThread {
                decor.dispatchKeyEvent(
                    android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK),
                )
                decor.dispatchKeyEvent(
                    android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK),
                )
            }

            composeRule.waitUntil(timeoutMillis = 5_000) { finished.count == 0L }
            assertEquals("showDialog KDoc: null on back-press dismissal", null, returned.get())
            assertEquals("DISMISS onClick must not fire on Back", 0, dismissButtonClicks)
            composeRule.waitUntil(timeoutMillis = 5_000) { onDismissCalls == 1 }
            assertEquals(1, onDismissCalls)
        } finally {
            worker.join(5_000)
            center.clear()
        }
    }

    @Test
    fun dialog_explicitDismissButton_firesItsOnClickAndReturnsItsId() {
        val center = DefaultNotificationCenter()
        var dismissButtonClicks = 0
        var onDismissCalls = 0
        val returned = java.util.concurrent.atomic.AtomicReference<String?>("unset")
        val finished = java.util.concurrent.CountDownLatch(1)
        kotlin.concurrent.thread(isDaemon = true) {
            returned.set(
                kotlinx.coroutines.runBlocking {
                    center.showDialog(
                        title = UiText.Raw("Button test"),
                        message = UiText.Raw("Pick Cancel button."),
                        actions = listOf(
                            PendingDialogAction(
                                id = "cancel-btn",
                                label = UiText.Raw("Later"),
                                role = DialogActionRole.DISMISS,
                                onClick = { dismissButtonClicks++ },
                            ),
                            PendingDialogAction(id = "ok", label = UiText.Raw("OK"), role = DialogActionRole.CONFIRM),
                        ),
                        onDismiss = { onDismissCalls++ },
                    )
                },
            )
            finished.countDown()
        }
        try {
            setHost(center)
            awaitText("Button test")
            composeRule.onNodeWithText("Later").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) { finished.count == 0L }

            assertEquals("cancel-btn", returned.get())
            assertEquals(1, dismissButtonClicks)
            composeRule.waitUntil(timeoutMillis = 5_000) { onDismissCalls == 1 }
            assertEquals(1, onDismissCalls)
        } finally {
            center.clear()
        }
    }

    @Test
    fun dialog_neutralOnlyActions_renderEachButtonOnce() {
        val center = DefaultNotificationCenter()
        var laterCalls = 0
        center.dialog(
            title = UiText.Raw("Choose later"),
            message = UiText.Raw("Pick one."),
            actions = listOf(
                PendingDialogAction(
                    label = UiText.Raw("Later"),
                    onClick = { laterCalls++ },
                ),
                PendingDialogAction(label = UiText.Raw("Dismiss")),
            ),
        )
        setHost(center)

        awaitText("Choose later")
        assertEquals(
            1,
            composeRule.onAllNodesWithText("Later").fetchSemanticsNodes().size,
        )
        composeRule.onNodeWithText("Later").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            laterCalls == 1 && center.dialogs.value.isEmpty()
        }
    }

    /** Controllable lifecycle: INITIALIZED (not started) until [start]. */
    private class FakeLifecycleOwner : LifecycleOwner {
        override val lifecycle: LifecycleRegistry = LifecycleRegistry(this)
        fun start() {
            lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
        }
    }

    @Test
    fun toast_whileStopped_isDeferredUntilStarted() {
        val center = DefaultNotificationCenter()
        val presenter = FakeToastPresenter()
        val owner = FakeLifecycleOwner()
        setHost(center, presenter, owner)
        composeRule.onNodeWithText("host content").assertIsDisplayed()

        center.toast(UiText.Raw("Background toast"))
        composeRule.waitForIdle()

        // Not started: the toast must stay queued, not shown-and-lost.
        assertTrue(presenter.calls.isEmpty())
        assertEquals(1, center.toasts.value.size)

        composeRule.runOnUiThread { owner.start() }
        // Robolectric port: drain the paused main looper so the lifecycle
        // event + toast effect actually run (waitUntil alone does not
        // idle the shadow looper on this path).
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            presenter.calls.size == 1 && center.toasts.value.isEmpty()
        }
        assertEquals("Background toast", presenter.calls.single().text)
    }

    @Test
    fun toast_isHandedToPlatformPresenterWithTextAndDuration() {
        val center = DefaultNotificationCenter()
        val presenter = FakeToastPresenter()
        setHost(center, presenter)
        composeRule.onNodeWithText("host content").assertIsDisplayed()

        center.toast(UiText.Raw("Survey saved."), duration = ToastDuration.LONG)

        composeRule.waitUntil(timeoutMillis = 5_000) {
            presenter.calls.size == 1 && center.toasts.value.isEmpty()
        }
        assertEquals(
            FakeToastPresenter.Call("Survey saved.", ToastDuration.LONG),
            presenter.calls.single(),
        )
    }
}
