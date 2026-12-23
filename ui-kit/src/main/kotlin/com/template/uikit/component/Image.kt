package com.template.uikit.component

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.compose.foundation.Image as FoundationImage
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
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
 * Finite ceiling substituted for an infinite `ZoomableImage` max scale:
 * large enough to read as "unlimited" for photos, small enough that
 * layer matrices stay finite.
 */
private const val MAX_FINITE_ZOOM_SCALE: Float = 100f

/**
 * Applies a square decode-size cap without turning an existing request into
 * nested request data. Coil's [ImageRequest.newBuilder] copies the original
 * data, listeners, cache policies, extras, scale/precision and other options;
 * only the size resolver is replaced. Non-positive caps retain the original
 * model, matching Coil's layout-driven sizing behavior.
 */
internal fun imageModelWithSizeCap(
    context: Context,
    model: Any?,
    maxDimensionPx: Int?,
): Any? {
    if (maxDimensionPx == null || maxDimensionPx <= 0) return model
    return if (model is ImageRequest) {
        model.newBuilder()
            .size(maxDimensionPx, maxDimensionPx)
            .build()
    } else {
        ImageRequest.Builder(context)
            .data(model)
            .size(maxDimensionPx, maxDimensionPx)
            .crossfade(false)
            .build()
    }
}

/**
 * Design-system image (Coil-backed).
 * Accepts display models only (`File`, path `String`, `Uri`, `Drawable`,
 * `@DrawableRes Int`, `Bitmap`, `ImageBitmap`, `ImageRequest`) — never domain
 * entities.
 * `Bitmap`/`ImageBitmap` render directly via foundation `Image` (Coil 3
 * rejects `ImageBitmap` models and crashed composition — found by device
 * test). Drawable resource IDs route to Coil, which maps them natively
 * (`coil3.map.ResourceIntMapper` → `android.resource://` URI, verified
 * against coil-core 3.7.0's default registry). Null or unsupported models
 * render the placeholder box instead of crashing: this wrapper must never
 * take composition down. Errors/placeholders render as an empty-toned box
 * so grids stay stable while thumbnails load or fail.
 *
 * [maxDimensionPx], when set, bounds the decode size via an explicit
 * [ImageRequest] (grid thumbnails pass a small cap so a huge-dimension file
 * can never be decoded at full resolution into a thumbnail cell). An existing
 * request is copied with its options intact rather than nested as data. `null`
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
        // Coil rejects size <= 0 during composition: the helper treats a
        // non-positive cap as "no cap" (e.g. derived from an unmeasured
        // layout pass) instead of crashing the screen.
        imageModelWithSizeCap(context, model, maxDimensionPx)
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

            is String, is Uri, is File, is Drawable, is Int, is ImageRequest -> AsyncImage(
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
 * Clamps a zoom/pan translation to the scaled *box* bounds. With
 * letterboxing content scales (Fit) the drawn picture is smaller than
 * the box, so this bounds pan relative to the box rather than guaranteeing
 * the picture itself can never leave the screen. Internal for JVM tests.
 */
internal fun clampZoomOffset(
    offset: Offset,
    scale: Float,
    width: Float,
    height: Float,
): Offset {
    // NaN scale/offset would make coerceIn throw (min > max after NaN math);
    // non-finite values would pass Inf bounds straight through coerceIn.
    if (!scale.isFinite() || !offset.x.isFinite() || !offset.y.isFinite() ||
        !width.isFinite() || !height.isFinite()
    ) {
        return Offset.Zero
    }
    if (scale <= 1f || width <= 0f || height <= 0f) return Offset.Zero
    val maxX = ((scale - 1f) * width / 2f).coerceAtLeast(0f)
    val maxY = ((scale - 1f) * height / 2f).coerceAtLeast(0f)
    return Offset(
        x = offset.x.coerceIn(-maxX, maxX),
        y = offset.y.coerceIn(-maxY, maxY),
    )
}

/** Keep fresh [ImageBitmap] wrappers around the same platform bitmap on one identity. */
private fun zoomableModelIdentity(model: Any?): Any? = when (model) {
    is ImageBitmap -> try {
        model.asAndroidBitmap()
    } catch (_: UnsupportedOperationException) {
        // Custom ImageBitmap implementations need not have an Android bitmap.
        model
    }
    else -> model
}

/**
 * Pinch-to-zoom / pan image for detail screens. Double-tap toggles between
 * fit and [doubleTapScale]; pinch clamps to 1f..[maxScale] and resets pan
 * when back at fit. Same display-model contract as [Image].
 *
 * [identity] scopes saved scale/pan to an image or record and defaults to
 * [model] (fresh [ImageBitmap] wrappers use their underlying platform bitmap).
 * Supply a stable ID when model equality is transient or different records
 * share a model. It must have stable equality/hash code across recreation and
 * must change when the displayed image changes.
 */
@Composable
fun ZoomableImage(
    model: Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    maxScale: Float = 5f,
    doubleTapScale: Float = 2.5f,
    identity: Any? = null,
) {
    val stateIdentity = identity ?: zoomableModelIdentity(model)
    // As with ExpandableText, saveable inputs alone do not validate the
    // identity during restoration. Keyed groups scope the positional saved
    // state to this model/record; primitive floats still restore for the
    // same identity after rotation/fold/process recreation.
    var scale by key(stateIdentity) {
        androidx.compose.runtime.saveable.rememberSaveable { mutableFloatStateOf(1f) }
    }
    var offsetX by key(stateIdentity) {
        androidx.compose.runtime.saveable.rememberSaveable { mutableFloatStateOf(0f) }
    }
    var offsetY by key(stateIdentity) {
        androidx.compose.runtime.saveable.rememberSaveable { mutableFloatStateOf(0f) }
    }
    // coerceIn(1f, maxScale) throws when maxScale < 1 (or NaN): sanitize
    // at entry so a bad caller value degrades to non-zoomable, not a crash.
    // +Infinity passes the NaN/<1 checks but would put a non-finite scale
    // into graphicsLayer (layer vanishes, pinch products stay Inf): cap
    // it at a finite, effectively-unlimited ceiling instead.
    val safeMaxScale = when {
        maxScale.isNaN() || maxScale < 1f -> 1f
        maxScale.isInfinite() -> MAX_FINITE_ZOOM_SCALE
        else -> maxScale
    }
    val safeDoubleTapScale =
        if (doubleTapScale.isNaN()) 1f else doubleTapScale.coerceIn(1f, safeMaxScale)
    // Reconcile a stale zoom when the caller lowers the cap mid-session.
    // Clamping scale alone would leave a pan offset that the new scale
    // cannot justify (image shifted partly off-screen): reset it too —
    // the same reset double-tap uses.
    LaunchedEffect(stateIdentity, safeMaxScale) {
        if (scale.isNaN() || scale < 1f) scale = 1f
        if (scale > safeMaxScale) {
            scale = safeMaxScale
            offsetX = 0f
            offsetY = 0f
        }
    }
    Box(
        modifier = modifier
            .background(com.template.uikit.theme.Theme.colors.surfaceVariant)
            .testTag("zoomable_image")
            .pointerInput(stateIdentity, safeMaxScale, safeDoubleTapScale) {
                detectTransformGestures { _, pan, zoom, _ ->
                    if (zoom.isNaN()) return@detectTransformGestures
                    val newScale = (scale * zoom).coerceIn(1f, safeMaxScale)
                    scale = newScale
                    val clamped = clampZoomOffset(
                        offset = Offset(offsetX, offsetY) + pan,
                        scale = newScale,
                        width = size.width.toFloat(),
                        height = size.height.toFloat(),
                    )
                    offsetX = clamped.x
                    offsetY = clamped.y
                }
            }
            .pointerInput(stateIdentity, safeMaxScale, safeDoubleTapScale) {
                detectTapGestures(onDoubleTap = {
                    if (scale > 1f) {
                        scale = 1f
                    } else {
                        scale = safeDoubleTapScale
                    }
                    offsetX = 0f
                    offsetY = 0f
                })
            },
    ) {
        val zoomModifier = Modifier
            .matchParentSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offsetX
                translationY = offsetY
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

            is String, is Uri, is File, is Drawable, is Int, is ImageRequest -> AsyncImage(
                model = model,
                contentDescription = contentDescription,
                contentScale = contentScale,
                modifier = zoomModifier,
            )

            else -> Unit // null/unsupported: placeholder box only, never crash.
        }
    }
}
