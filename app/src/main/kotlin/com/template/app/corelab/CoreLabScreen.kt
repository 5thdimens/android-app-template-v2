package com.template.app.corelab

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.template.app.R
import com.template.core.notifications.LocalNotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.UiText
import com.template.domain.network.model.NetworkState
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.uikit.component.Button
import com.template.uikit.component.ButtonVariant
import com.template.uikit.component.Card
import com.template.uikit.component.CardVariant
import com.template.uikit.component.MaxWidthContainer
import com.template.uikit.component.Scaffold
import com.template.uikit.component.SectionHeader
import com.template.uikit.component.Text
import com.template.uikit.component.TextColor
import com.template.uikit.component.TextRole
import com.template.uikit.theme.Theme
import kotlinx.coroutines.launch

/**
 * Debug-only probe screen for the platform core ports. Each control drives
 * the same use case or port production code uses and shows its result, so
 * the connected suite can assert real adapter behaviour. Release builds
 * never register the route.
 */
@Composable
fun CoreLabScreen(
    viewModel: CoreLabViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val spacing = Theme.spacing
    val notifier = LocalNotificationCenter.current
    val scope = rememberCoroutineScope()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
    }

    // Synchronous guard: a fast double-tap must not double-launch the
    // permission contract (IllegalStateException: already active).
    var permissionLaunchInFlight by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        permissionLaunchInFlight = false
        // FINE must be requested together with COARSE on Android 12+ (FINE-only
        // requests are ignored on some Android 12 builds and approximate-only
        // choices return false for FINE alone in the result map).
        val granted = results[AppPermission.LOCATION_FINE.androidName] == true ||
            results[AppPermission.LOCATION_COARSE.androidName] == true
        viewModel.onLocationPermissionResult(granted)
    }

    Scaffold(
        modifier = modifier,
        title = stringResource(R.string.corelab_title),
        onBack = onBack,
        backContentDescription = stringResource(R.string.corelab_back),
    ) { innerPadding ->
        MaxWidthContainer(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.md),
                verticalArrangement = Arrangement.spacedBy(spacing.lg),
            ) {
                SectionHeader(title = stringResource(R.string.corelab_network_title))
                Card(variant = CardVariant.OUTLINED, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(spacing.md),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    ) {
                        Text(
                            text = networkSummary(state.network),
                            role = TextRole.BODY_MEDIUM,
                            modifier = Modifier.testTag("corelab_network_status"),
                        )
                        Button(
                            text = stringResource(R.string.corelab_network_settings),
                            onClick = viewModel::onOpenNetworkSettingsClicked,
                            variant = ButtonVariant.OUTLINED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("corelab_network_settings_button"),
                        )
                    }
                }

                SectionHeader(
                    title = stringResource(R.string.corelab_location_title),
                    supportingText = stringResource(R.string.corelab_location_supporting),
                )
                Card(variant = CardVariant.OUTLINED, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(spacing.md),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    ) {
                        Text(
                            text = permissionSummary(state.locationPermission),
                            role = TextRole.BODY_MEDIUM,
                            modifier = Modifier.testTag("corelab_location_permission"),
                        )
                        Text(
                            text = providerSummary(state.providerEnabled),
                            role = TextRole.BODY_MEDIUM,
                            modifier = Modifier.testTag("corelab_location_provider"),
                        )
                        Button(
                            text = stringResource(R.string.corelab_location_request_permission),
                            onClick = {
                                if (!permissionLaunchInFlight) {
                                    permissionLaunchInFlight = true
                                    try {
                                        permissionLauncher.launch(
                                            arrayOf(
                                                AppPermission.LOCATION_FINE.androidName,
                                                AppPermission.LOCATION_COARSE.androidName,
                                            ),
                                        )
                                    } catch (t: Exception) {
                                        // Already-active launcher or a device without a
                                        // permission-request activity: fail gracefully
                                        // instead of crashing the screen (mirrors
                                        // CameraScreen.requestCameraPermission).
                                        permissionLaunchInFlight = false
                                        scope.launch {
                                            notifier?.snackbar(
                                                UiText.Res(R.string.corelab_permission_launch_failed),
                                                severity = NotificationSeverity.ERROR,
                                            )
                                        }
                                    }
                                }
                            },
                            variant = ButtonVariant.OUTLINED,
                            enabled = !state.locationPermission.isGranted,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("corelab_permission_button"),
                        )
                        Button(
                            text = stringResource(R.string.corelab_location_get_fix),
                            onClick = viewModel::onGetFixClicked,
                            enabled = !state.isLocating,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("corelab_get_fix_button"),
                        )
                        if (state.isLocating) {
                            Text(
                                text = stringResource(R.string.corelab_location_locating),
                                role = TextRole.BODY_SMALL,
                                color = TextColor.ON_SURFACE_VARIANT,
                                modifier = Modifier.testTag("corelab_location_locating"),
                            )
                        }
                        state.lastFix?.let { fix ->
                            Text(
                                text = stringResource(
                                    R.string.corelab_location_fix,
                                    fix.latitude,
                                    fix.longitude,
                                    fix.accuracyMeters?.toString() ?: "?",
                                ),
                                role = TextRole.BODY_SMALL,
                                modifier = Modifier.testTag("corelab_location_fix"),
                            )
                        }
                        state.locationErrorCode?.let { code ->
                            Text(
                                text = stringResource(R.string.corelab_error_format, code),
                                role = TextRole.BODY_SMALL,
                                color = TextColor.ERROR,
                                modifier = Modifier.testTag("corelab_location_error"),
                            )
                        }
                        Button(
                            text = if (state.liveUpdates) {
                                stringResource(R.string.corelab_live_stop)
                            } else {
                                stringResource(R.string.corelab_live_start)
                            },
                            onClick = viewModel::onToggleLiveUpdatesClicked,
                            variant = ButtonVariant.OUTLINED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("corelab_live_toggle"),
                        )
                        state.liveFix?.let { fix ->
                            Text(
                                text = stringResource(
                                    R.string.corelab_location_fix,
                                    fix.latitude,
                                    fix.longitude,
                                    fix.accuracyMeters?.toString() ?: "?",
                                ),
                                role = TextRole.BODY_SMALL,
                                modifier = Modifier.testTag("corelab_live_fix"),
                            )
                        }
                    }
                }

                SectionHeader(title = stringResource(R.string.corelab_clipboard_title))
                Card(variant = CardVariant.OUTLINED, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(spacing.md),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    ) {
                        Text(
                            text = stringResource(
                                R.string.corelab_clipboard_has_text,
                                yesNo(state.clipboardHasText),
                            ),
                            role = TextRole.BODY_MEDIUM,
                            modifier = Modifier.testTag("corelab_clipboard_state"),
                        )
                        state.clipboardText?.let { text ->
                            Text(
                                text = stringResource(R.string.corelab_clipboard_read_result, text),
                                role = TextRole.BODY_MEDIUM,
                                modifier = Modifier.testTag("corelab_clipboard_text"),
                            )
                        }
                        Button(
                            text = stringResource(R.string.corelab_clipboard_copy),
                            onClick = viewModel::onCopySampleClicked,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("corelab_copy_button"),
                        )
                        Button(
                            text = stringResource(R.string.corelab_clipboard_read),
                            onClick = viewModel::onReadClipboardClicked,
                            variant = ButtonVariant.OUTLINED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("corelab_read_button"),
                        )
                        Button(
                            text = stringResource(R.string.corelab_clipboard_clear),
                            onClick = viewModel::onClearClipboardClicked,
                            variant = ButtonVariant.SURFACE,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("corelab_clear_button"),
                        )
                    }
                }

                SectionHeader(
                    title = stringResource(R.string.corelab_notifications_title),
                    supportingText = stringResource(R.string.corelab_notifications_supporting),
                )
                Card(variant = CardVariant.OUTLINED, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(spacing.md),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    ) {
                        Button(
                            text = stringResource(R.string.corelab_notify_toast),
                            onClick = viewModel::onShowToastClicked,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("corelab_toast_button"),
                        )
                        Button(
                            text = stringResource(R.string.corelab_notify_snackbar_info),
                            onClick = { viewModel.onShowSnackbarClicked(NotificationSeverity.INFO) },
                            variant = ButtonVariant.OUTLINED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("corelab_snackbar_button"),
                        )
                        Button(
                            text = stringResource(R.string.corelab_notify_snackbar_error),
                            onClick = { viewModel.onShowSnackbarClicked(NotificationSeverity.ERROR) },
                            variant = ButtonVariant.OUTLINED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("corelab_snackbar_error_button"),
                        )
                        Button(
                            text = stringResource(R.string.corelab_notify_action_snackbar),
                            onClick = viewModel::onShowActionSnackbarClicked,
                            variant = ButtonVariant.OUTLINED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("corelab_action_snackbar_button"),
                        )
                        state.lastSnackbarActionTapped?.let { tapped ->
                            Text(
                                text = stringResource(
                                    if (tapped) {
                                        R.string.corelab_result_action_tapped
                                    } else {
                                        R.string.corelab_result_dismissed
                                    },
                                ),
                                role = TextRole.BODY_SMALL,
                                modifier = Modifier.testTag("corelab_action_result"),
                            )
                        }
                        Button(
                            text = stringResource(R.string.corelab_notify_dialog),
                            onClick = viewModel::onShowDialogClicked,
                            variant = ButtonVariant.OUTLINED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("corelab_dialog_button"),
                        )
                        state.lastDialogConfirmed?.let { confirmed ->
                            Text(
                                text = stringResource(
                                    if (confirmed) {
                                        R.string.corelab_result_confirmed
                                    } else {
                                        R.string.corelab_result_dismissed
                                    },
                                ),
                                role = TextRole.BODY_SMALL,
                                modifier = Modifier.testTag("corelab_dialog_result"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun networkSummary(network: NetworkState?): String {
    if (network == null) return stringResource(R.string.corelab_network_checking)
    return stringResource(
        R.string.corelab_network_format,
        yesNo(network.isConnected),
        yesNo(network.hasInternet),
        yesNo(network.isMetered),
        network.transport?.name ?: stringResource(R.string.corelab_none),
    )
}

@Composable
private fun permissionSummary(permission: PermissionState): String = stringResource(
    R.string.corelab_permission_format,
    when (permission) {
        PermissionState.Granted -> stringResource(R.string.corelab_permission_granted)
        is PermissionState.Denied -> if (permission.canAskAgain) {
            stringResource(R.string.corelab_permission_denied_again)
        } else {
            stringResource(R.string.corelab_permission_denied_final)
        }
        PermissionState.NotDetermined -> stringResource(R.string.corelab_permission_not_requested)
    },
)

@Composable
private fun providerSummary(enabled: Boolean?): String = when (enabled) {
    null -> stringResource(R.string.corelab_network_checking)
    true -> stringResource(R.string.corelab_provider_on)
    false -> stringResource(R.string.corelab_provider_off)
}

@Composable
private fun yesNo(value: Boolean): String = stringResource(
    if (value) R.string.corelab_yes else R.string.corelab_no,
)
