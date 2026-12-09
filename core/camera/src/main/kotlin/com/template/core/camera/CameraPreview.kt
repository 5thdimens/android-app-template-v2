package com.template.core.camera

import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import com.template.domain.camera.model.CameraConfig

/**
 * Live CameraX preview surface.
 *
 * Binds [controller] to the current lifecycle owner + [config] while composed
 * and releases it on dispose. Capture itself is triggered by the feature
 * through its ViewModel/use case (`CameraPort.capture`), never from here.
 *
 * Attach/detach pass a generation token: if this preview is disposed and
 * the same [PreviewView] re-attaches under a new owner, the queued detach
 * for the old generation is ignored by the controller. The config effect
 * re-runs on every resume, so a transient bind failure is retried instead
 * of leaving a dead preview until the config happens to change (the
 * controller identity-guards redundant rebinds, so this is cheap).
 */
@Composable
fun CameraPreview(
    controller: PreviewController,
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
        val generation = controller.attach(previewView, lifecycleOwner)
        onDispose { controller.detach(previewView, generation) }
    }

    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { isResumed = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { isResumed = false }

    LaunchedEffect(config, controller, isResumed) {
        if (isResumed) {
            controller.updateConfig(config)
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier,
    )
}
