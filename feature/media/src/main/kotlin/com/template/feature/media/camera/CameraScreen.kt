package com.template.feature.media.camera

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.template.core.camera.CameraPreview
import com.template.domain.camera.model.CameraState
import com.template.domain.camera.model.FlashMode
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.feature.media.R
import com.template.feature.media.common.messageKeyToRes
import com.template.uikit.component.AppPermissionRationaleDialog
import com.template.uikit.theme.LocalAppSpacing

/**
 * In-app CameraX screen.
 *
 * Permission UX (best practice, in order):
 * 1. Purpose/rationale first — the system dialog is never shown cold.
 * 2. Denied-with-rationale → explain + retry.
 * 3. Permanently denied → deep-link to system Settings.
 * Status always refreshes on resume (user may return from Settings).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraScreen(
    viewModel: CameraViewModel,
    onCaptured: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val spacing = LocalAppSpacing.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showRationale by rememberSaveable { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.onPermissionDialogResult(granted)
    }

    fun requestCameraPermission() {
        permissionLauncher.launch(AppPermission.CAMERA.androidName)
    }

    fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        )
        context.startActivity(intent)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onResume()
    }

    val errorText = state.errorKey?.let { stringResource(messageKeyToRes(it)) }
    LaunchedEffect(errorText) {
        if (errorText != null) {
            snackbarHostState.showSnackbar(errorText)
            viewModel.onErrorShown()
        }
    }

    val capturedId = state.capturedMediaId
    LaunchedEffect(capturedId) {
        if (capturedId != null) {
            viewModel.onCapturedNavigated()
            onCaptured(capturedId)
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.camera_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.media_back),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (val permission = state.permission) {
                is PermissionState.Granted -> {
                    CameraPreview(
                        controller = viewModel.cameraController,
                        config = state.config,
                        modifier = Modifier.fillMaxSize(),
                    )

                    if (state.camera is CameraState.Failed) {
                        Text(
                            text = stringResource(R.string.camera_unavailable),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(spacing.md),
                        )
                    }

                    // Labeled controls (material-icons-core has no camera/flash
                    // glyphs); text stays accessible to screen readers.
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(spacing.lg),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Flash/lens are disabled mid-capture: reconfiguring
                        // would rebind (unbind) the in-flight ImageCapture.
                        TextButton(
                            onClick = viewModel::onCycleFlashClicked,
                            enabled = !state.isCapturing,
                        ) {
                            Text(stringResource(R.string.camera_flash, flashLabel(state.config.flashMode)))
                        }

                        // Disabled only in Failed state, where a capture could
                        // only fail (flash/lens stay enabled there — flipping
                        // lens is the recovery path when e.g. the selected lens
                        // does not exist). While Unbound (binding in progress)
                        // it stays enabled: capture() itself awaits the bind
                        // via updateConfig, so an early tap still works.
                        Button(
                            onClick = viewModel::onCaptureClicked,
                            enabled = !state.isCapturing && state.camera !is CameraState.Failed,
                            modifier = Modifier.size(spacing.xl * 3),
                        ) {
                            Text(stringResource(R.string.camera_capture))
                        }

                        TextButton(
                            onClick = viewModel::onFlipLensClicked,
                            enabled = !state.isCapturing,
                        ) {
                            Text(stringResource(R.string.camera_switch_lens))
                        }
                    }
                }

                is PermissionState.Denied -> {
                    if (permission.canAskAgain) {
                        PermissionPurposeContent(
                            title = stringResource(R.string.camera_denied_title),
                            message = stringResource(R.string.camera_denied_message),
                            primaryLabel = stringResource(R.string.camera_try_again),
                            onPrimary = { showRationale = true },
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
                        onPrimary = { showRationale = true },
                    )
                }
            }
        }
    }

    if (showRationale) {
        AppPermissionRationaleDialog(
            title = stringResource(R.string.camera_rationale_title),
            message = stringResource(R.string.camera_rationale_message),
            confirmLabel = stringResource(R.string.camera_continue),
            dismissLabel = stringResource(R.string.media_cancel),
            onConfirm = {
                showRationale = false
                requestCameraPermission()
            },
            onDismiss = { showRationale = false },
        )
    }
}

@Composable
private fun PermissionPurposeContent(
    title: String,
    message: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(spacing.lg),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = spacing.sm),
        )
        Button(
            onClick = onPrimary,
            modifier = Modifier.padding(top = spacing.lg),
        ) { Text(primaryLabel) }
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
