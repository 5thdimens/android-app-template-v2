package com.template.uikit.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade

/**
 * Design-system image (Coil-backed).
 * Accepts display models only (`File`, path `String`, `Uri`) — never domain
 * entities. Errors/placeholders render as an empty-toned box so grids stay
 * stable while thumbnails load or fail.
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
        AsyncImage(
            model = requestModel,
            contentDescription = contentDescription,
            contentScale = contentScale,
            alignment = alignment,
            modifier = Modifier.matchParentSize(),
        )
    }
}
