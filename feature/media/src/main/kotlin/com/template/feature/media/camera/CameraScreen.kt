package com.template.feature.media.camera

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.template.core.camera.CameraPreview
import com.template.core.notifications.LocalNotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.UiText
import com.template.domain.camera.model.CameraState
import com.template.domain.camera.model.FlashMode
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.feature.media.R
import com.template.uikit.component.Button
import com.template.uikit.component.ButtonVariant
import com.template.uikit.component.ErrorBanner
import com.template.uikit.component.LoadingState
import com.template.uikit.component.Scaffold
import com.template.uikit.component.Text
import com.template.uikit.component.TextColor
import com.template.uikit.component.TextRole
import com.template.uikit.theme.LocalSpacing
import kotlinx.coroutines.launch

/**
 * In-app CameraX screen.
 *
 * Permission UX (best practice, in order):
 * 1. Purpose/rationale first — the system dialog is never shown cold.
 * 2. Denied-with-rationale → explain + retry.
 * 3. Permanently denied → deep-link to system Settings.
 * Status always refreshes on resume (user may return from Settings).
 */
@Composable
fun CameraScreen(
    viewModel: CameraViewModel,
    onCaptured: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val spacing = LocalSpacing.current
    val notifier = LocalNotificationCenter.current

    val scope = rememberCoroutineScope()

    fun showGenericError() {
        notifier?.snackbar(
            UiText.Res(R.string.media_error_generic),
            severity = NotificationSeverity.ERROR,
        )
    }

    // Synchronous launch guards: a fast double-tap must not double-launch
    // the permission contract (IllegalStateException: already active) or
    // crash on a device without a Settings activity.
    var permissionLaunchInFlight by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        permissionLaunchInFlight = false
        viewModel.onPermissionDialogResult(granted)
    }

    fun requestCameraPermission() {
        if (permissionLaunchInFlight) return
        permissionLaunchInFlight = true
        try {
            permissionLauncher.launch(AppPermission.CAMERA.androidName)
        } catch (t: IllegalStateException) {
            permissionLaunchInFlight = false
            scope.launch { showGenericError() }
        }
    }

    /**
     * Rationale via the app-wide dialog queue (the permission launcher
     * only exists in this composition, so the confirm lives here, not in
     * the ViewModel). The scope is this screen's: leaving mid-dialog
     * cancels the wait and removes the pending dialog from the queue.
     */
    // In-flight guard (mirrors permissionLaunchInFlight): a double-tap on
    // the purpose screen must not queue a second, stale rationale dialog.
    var rationaleInFlight by remember { mutableStateOf(false) }

    fun showRationale() {
        if (rationaleInFlight) return
        val center = notifier ?: return
        rationaleInFlight = true
        scope.launch {
            try {
                val confirmed = center.confirmDialog(
                    title = UiText.Res(R.string.camera_rationale_title),
                    message = UiText.Res(R.string.camera_rationale_message),
                    confirmLabel = UiText.Res(R.string.camera_continue),
                    dismissLabel = UiText.Res(R.string.media_cancel),
                )
                if (confirmed) requestCameraPermission()
            } finally {
                rationaleInFlight = false
            }
        }
    }

    fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        )
        try {
            context.startActivity(intent)
        } catch (t: Exception) {
            // No Settings activity (managed/headless device): surface the
            // generic error instead of crashing.
            scope.launch { showGenericError() }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onResume()
    }

    // While a capture is in flight, system Back is swallowed: leaving now
    // would cancel the shot mid-write and silently lose the photo. The
    // toolbar back button is likewise disabled in this state. Keyed on the
    // VM's synchronous in-flight flag as well as the port state: during
    // bind, isCapturing still lags behind the tap.
    val captureBusy = state.isCapturing || state.isCaptureInFlight
    BackHandler(enabled = captureBusy) { }

    val capturedId = state.capturedMediaId
    LaunchedEffect(capturedId) {
        if (capturedId != null) {
            viewModel.onCapturedNavigated()
            onCaptured(capturedId)
        }
    }

    Scaffold(
        modifier = modifier,
        title = stringResource(R.string.camera_title),
        onBack = onBack,
        backContentDescription = stringResource(R.string.media_back),
        backEnabled = !captureBusy,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (!state.permissionResolved) {
                // Status not yet authoritatively known (or the last attempt
                // failed): loading, never the purpose screen.
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    LoadingState(
                        modifier = Modifier.weight(1f),
                        message = stringResource(R.string.camera_permission_checking),
                    )
                    if (state.permissionFailed) {
                        Button(
                            text = stringResource(R.string.camera_try_again),
                            onClick = viewModel::retryPermission,
                            variant = ButtonVariant.TEXT,
                        )
                    }
                }
            } else when (val permission = state.permission) {
                is PermissionState.Granted -> {
                    // Gate the preview bind on prefsLoaded: binding with the
                    // state default before the first persisted config arrives
                    // would briefly bind (and could capture with) the wrong
                    // lens/flash, then rebind. The empty Box surface shows
                    // only for the brief first-emission window.
                    if (state.prefsLoaded) {
                        CameraPreview(
                            controller = viewModel.cameraController,
                            config = state.config,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    if (state.camera is CameraState.Failed) {
                        // Error-toned scrim: raw text over the live preview
                        // has no contrast guarantee. Retry re-applies the
                        // current config (bind retry after clearBinding).
                        ErrorBanner(
                            message = stringResource(R.string.camera_unavailable),
                            retryLabel = stringResource(R.string.camera_try_again),
                            onRetry = viewModel::onRetryBindClicked,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(spacing.md),
                        )
                    }

                    // Labeled controls (material-icons-core has no camera/flash
                    // glyphs); text stays accessible to screen readers.
                    // FlowRow (not Row): at large font scales the three
                    // controls wrap instead of crushing "Switch camera"
                    // into a per-character column.
                    FlowRow(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(spacing.lg),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.Center,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Flash/lens are disabled mid-capture: reconfiguring
                        // would rebind (unbind) the in-flight ImageCapture.
                        Button(
                            text = stringResource(R.string.camera_flash, flashLabel(state.config.flashMode)),
                            onClick = viewModel::onCycleFlashClicked,
                            enabled = state.prefsLoaded && !captureBusy,
                            variant = ButtonVariant.TEXT,
                        )

                        // Disabled in Failed state, where a capture could only
                        // fail (flash/lens stay enabled there — flipping lens
                        // is the recovery path when e.g. the selected lens does
                        // not exist), and until prefs first emit: before that
                        // nothing is attached, so a tap could only produce a
                        // spurious NOT_BOUND (whose Retry then no-ops pre-load).
                        // While Unbound (binding in progress, prefs loaded) it
                        // stays enabled: capture() itself awaits the bind.
                        Button(
                            text = stringResource(R.string.camera_capture),
                            onClick = viewModel::onCaptureClicked,
                            enabled = state.prefsLoaded && !captureBusy &&
                                state.camera !is CameraState.Failed,
                            // Minimum size only: the label must be able to
                            // GROW at large font scales instead of clipping
                            // inside a fixed square.
                            modifier = Modifier.sizeIn(
                                minWidth = spacing.xl * 3,
                                minHeight = spacing.xl * 3,
                            ),
                        )

                        Button(
                            text = stringResource(R.string.camera_switch_lens),
                            onClick = viewModel::onFlipLensClicked,
                            enabled = state.prefsLoaded && !captureBusy,
                            variant = ButtonVariant.TEXT,
                        )
                    }
                }

                is PermissionState.Denied -> {
                    if (permission.canAskAgain) {
                        PermissionPurposeContent(
                            title = stringResource(R.string.camera_denied_title),
                            message = stringResource(R.string.camera_denied_message),
                            primaryLabel = stringResource(R.string.camera_try_again),
                            onPrimary = { showRationale() },
                        )
                    } else {
                        PermissionPurposeContent(
                            title = stringResource(R.string.camera_permanent_title),
                            message = stringResource(R.string.camera_permanent_message),
                            primaryLabel = stringResource(R.string.camera_open_settings),
                            onPrimary = { openAppSettings() },
                        )
                    }
                }

                is PermissionState.NotDetermined -> {
                    PermissionPurposeContent(
                        title = stringResource(R.string.camera_rationale_title),
                        message = stringResource(R.string.camera_rationale_message),
                        primaryLabel = stringResource(R.string.camera_continue),
                        onPrimary = { showRationale() },
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionPurposeContent(
    title: String,
    message: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
) {
    val spacing = LocalSpacing.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(spacing.lg),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = title, role = TextRole.TITLE_LARGE)
        Text(
            text = message,
            color = TextColor.ON_SURFACE_VARIANT,
            modifier = Modifier.padding(top = spacing.sm),
        )
        Button(
            text = primaryLabel,
            onClick = onPrimary,
            modifier = Modifier.padding(top = spacing.lg),
        )
    }
}

@Composable
private fun flashLabel(mode: FlashMode): String = stringResource(
    when (mode) {
        FlashMode.OFF -> R.string.camera_flash_off
        FlashMode.ON -> R.string.camera_flash_on
        FlashMode.AUTO -> R.string.camera_flash_auto
    },
)
