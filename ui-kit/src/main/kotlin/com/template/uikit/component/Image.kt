package com.template.uikit.component

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.compose.foundation.Image as FoundationImage
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import java.io.File

/**
 * Design-system image (Coil-backed).
 * Accepts display models only (`File`, path `String`, `Uri`, `Drawable`,
 * `Bitmap`, `ImageBitmap`) — never domain entities. `Bitmap`/`ImageBitmap`
 * render directly via foundation `Image` (Coil 3 rejects `ImageBitmap`
 * models and crashed composition — found by device test). Null or
 * unsupported models render the placeholder box instead of crashing:
 * this wrapper must never take composition down. Errors/placeholders
 * render as an empty-toned box so grids stay stable while thumbnails
 * load or fail.
 *
 * [maxDimensionPx], when set, bounds the decode size via an explicit
 * [ImageRequest] (grid thumbnails pass a small cap so a huge-dimension file
 * can never be decoded at full resolution into a thumbnail cell). `null`
 * keeps Coil's layout-driven sizing (detail view).
 */
@Composable
fun Image(
    model: Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    maxDimensionPx: Int? = null,
    alignment: Alignment = Alignment.Center,
) {
    val context = LocalContext.current
    val requestModel: Any? = remember(model, maxDimensionPx, context) {
        if (maxDimensionPx != null) {
            ImageRequest.Builder(context)
                .data(model)
                .size(maxDimensionPx, maxDimensionPx)
                .crossfade(false)
                .build()
        } else {
            model
        }
    }
    Box(modifier.background(com.template.uikit.theme.Theme.colors.surfaceVariant)) {
        when (model) {
            is ImageBitmap -> FoundationImage(
                bitmap = model,
                contentDescription = contentDescription,
                contentScale = contentScale,
                alignment = alignment,
                modifier = Modifier.matchParentSize(),
            )

            is Bitmap -> {
                val bitmap = remember(model) { model.asImageBitmap() }
                FoundationImage(
                    bitmap = bitmap,
                    contentDescription = contentDescription,
                    contentScale = contentScale,
                    alignment = alignment,
                    modifier = Modifier.matchParentSize(),
                )
            }

            is String, is Uri, is File, is Drawable, is ImageRequest -> AsyncImage(
                model = requestModel,
                contentDescription = contentDescription,
                contentScale = contentScale,
                alignment = alignment,
                modifier = Modifier.matchParentSize(),
            )

            else -> Unit // null/unsupported: placeholder box only, never crash.
        }
    }
}

/**
 * Pinch-to-zoom / pan image for detail screens. Double-tap toggles between
 * fit and [doubleTapScale]; pinch clamps to 1f..[maxScale] and resets pan
 * when back at fit. Same display-model contract as [Image].
 */
@Composable
fun ZoomableImage(
    model: Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    maxScale: Float = 5f,
    doubleTapScale: Float = 2.5f,
) {
    // Keyed to model: zooming one photo must not leak into the next
    // (e.g. pages of a HorizontalPager reusing this composable).
    var scale by remember(model) { mutableFloatStateOf(1f) }
    var offset by remember(model) { mutableStateOf(Offset.Zero) }
    Box(
        modifier = modifier
            .background(com.template.uikit.theme.Theme.colors.surfaceVariant)
            .testTag("zoomable_image")
            .pointerInput(model, maxScale, doubleTapScale) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, maxScale)
                    offset = if (scale <= 1f) {
                        Offset.Zero
                    } else {
                        offset + pan
                    }
                }
            }
            .pointerInput(model, doubleTapScale) {
                detectTapGestures(onDoubleTap = {
                    if (scale > 1f) {
                        scale = 1f
                        offset = Offset.Zero
                    } else {
                        scale = doubleTapScale
                    }
                })
            },
    ) {
        val zoomModifier = Modifier
            .matchParentSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            }
        when (model) {
            is ImageBitmap -> FoundationImage(
                bitmap = model,
                contentDescription = contentDescription,
                contentScale = contentScale,
                modifier = zoomModifier,
            )

            is Bitmap -> {
                val bitmap = remember(model) { model.asImageBitmap() }
                FoundationImage(
                    bitmap = bitmap,
                    contentDescription = contentDescription,
                    contentScale = contentScale,
                    modifier = zoomModifier,
                )
            }

            is String, is Uri, is File, is Drawable, is ImageRequest -> AsyncImage(
                model = model,
                contentDescription = contentDescription,
                contentScale = contentScale,
                modifier = zoomModifier,
            )

            else -> Unit // null/unsupported: placeholder box only, never crash.
        }
    }
}
