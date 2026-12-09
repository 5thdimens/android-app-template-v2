package com.template.core.camera

import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.template.domain.camera.model.CameraConfig

/**
 * Live CameraX preview surface.
 *
 * Binds [controller] to the current lifecycle owner + [config] while composed
 * and releases it on dispose. Capture itself is triggered by the feature
 * through its ViewModel/use case (`CameraPort.capture`), never from here.
 */
@Composable
fun CameraPreview(
    controller: AndroidCameraController,
    config: CameraConfig,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    DisposableEffect(previewView, lifecycleOwner, controller) {
        controller.attach(previewView, lifecycleOwner)
        onDispose { controller.detach(previewView) }
    }

    LaunchedEffect(config, controller) {
        controller.updateConfig(config)
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier,
    )
}
