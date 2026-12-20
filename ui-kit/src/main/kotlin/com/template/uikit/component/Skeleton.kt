package com.template.uikit.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.ShapeToken
import com.template.uikit.theme.Theme
import com.template.uikit.theme.resolve

/**
 * Shimmer placeholder block for loading content (list/grid/card skeletons).
 *
 * A highlight band sweeps left-to-right across the base container colour on
 * a 1.4s linear loop: the gradient window is exactly one box-width wide and
 * travels from fully off the left edge to fully off the right edge
 * (`base -> highlight -> base`), so the highlight visibly crosses the block
 * instead of merely pulsing its alpha. The highlight is derived by lerping
 * the base toward the on-surface colour — the Breeze container ramp
 * (`surfaceContainerHigh`/`Highest`) collapses to one step, so a raw token
 * pair would shimmer invisibly.
 *
 * Decorative by contract: it publishes no semantics — the surrounding
 * loading state owns the accessibility announcement, exactly like the
 * decorative dots in `CarouselDots`. Pass [shimmerEnabled] = false for a
 * static block (reduced-motion contexts, deterministic screenshot tests).
 * Colours are pinned to the theme pair derived below — no raw colour
 * overrides at call sites.
 */
@Composable
fun SkeletonBox(
    modifier: Modifier = Modifier,
    shape: ShapeToken = ShapeToken.MEDIUM,
    shimmerEnabled: Boolean = true,
) {
    val base: Color = Theme.colors.surfaceContainerHigh
    val highlight: Color = lerp(base, Theme.colors.onSurface, fraction = 0.28f)
    BoxWithConstraints(
        modifier = modifier
            .clip(shape.resolve())
            .clearAndSetSemantics { },
    ) {
        val widthPx = constraints.maxWidth.toFloat()
        // Finite-width guard: in an unbounded parent (horizontal lazy list)
        // maxWidth is Constraints.Infinity (Int.MAX_VALUE) — whose Float
        // conversion is finite (2.1474836E9f), so the sentinel must be
        // checked in Int space or the guard never fires and the highlight
        // sweeps across ~2 billion px (flat colour, animation wasted).
        // The infinite transition is created ONLY on the shimmer path —
        // creating it unconditionally kept a frame-clock animation
        // running even for static (shimmerEnabled=false) skeletons.
        if (shimmerEnabled && constraints.maxWidth != Constraints.Infinity &&
            widthPx.isFinite() && widthPx > 0f
        ) {
            val transition = rememberInfiniteTransition(label = "SkeletonShimmer")
            val sweep by transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = SHIMMER_DURATION_MS, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "SkeletonShimmerSweep",
            )
            // Gradient window one box-width wide, swept edge-to-edge.
            // The sweep is read inside drawBehind (draw phase only):
            // reading it in composition recomposed every SkeletonBox on
            // every frame (80+ boxes in a skeleton list); draw-phase
            // reads invalidate only this box's draw.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawBehind {
                        val startX = -widthPx + 2f * widthPx * sweep
                        drawRect(
                            brush = Brush.linearGradient(
                                colors = listOf(base, highlight, base),
                                start = androidx.compose.ui.geometry.Offset(startX, 0f),
                                end = androidx.compose.ui.geometry.Offset(startX + widthPx, 0f),
                            ),
                        )
                    },
            )
        } else {
            Box(modifier = Modifier.matchParentSize().background(base))
        }
    }
}

/** Shimmer sweep period for [SkeletonBox]. */
private const val SHIMMER_DURATION_MS = 1400

/** Upper bound on eagerly composed [SkeletonList] rows (see clamp there). */
private const val MAX_SKELETON_ROWS = 100

/**
 * One skeleton list row: avatar disc + two text bars + trailing block,
 * mirroring the standard `ListItem` geometry so layout does not jump when
 * real content replaces it.
 */
@Composable
fun SkeletonListItem(
    modifier: Modifier = Modifier,
    shimmerEnabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Theme.spacing.md, vertical = Theme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Theme.spacing.md),
    ) {
        SkeletonBox(
            shape = ShapeToken.FULL,
            shimmerEnabled = shimmerEnabled,
            modifier = Modifier.size(40.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Theme.spacing.sm),
        ) {
            SkeletonBox(
                shimmerEnabled = shimmerEnabled,
                modifier = Modifier.fillMaxWidth(0.6f).size(height = 14.dp, width = 120.dp),
            )
            SkeletonBox(
                shimmerEnabled = shimmerEnabled,
                modifier = Modifier.fillMaxWidth(0.85f).size(height = 12.dp, width = 180.dp),
            )
        }
        SkeletonBox(
            shape = ShapeToken.SMALL,
            shimmerEnabled = shimmerEnabled,
            modifier = Modifier.size(width = 44.dp, height = 20.dp),
        )
    }
}

/** Skeleton list of [itemCount] rows — drop in wherever a `LazyColumn` would load. */
@Composable
fun SkeletonList(
    itemCount: Int = 5,
    modifier: Modifier = Modifier,
    showDividers: Boolean = true,
    shimmerEnabled: Boolean = true,
) {
    // The rows are composed eagerly in a Column (not lazy): an absurd
    // count (e.g. a server total passed by mistake) would hang/OOM the
    // main thread. Placeholder rows past a few dozen are visually
    // indistinguishable anyway — clamp the eager composition.
    val safeCount = itemCount.coerceIn(0, MAX_SKELETON_ROWS)
    Column(modifier = modifier.fillMaxWidth()) {
        repeat(safeCount) { index ->
            SkeletonListItem(shimmerEnabled = shimmerEnabled)
            if (showDividers && index < safeCount - 1) {
                Divider(modifier = Modifier.padding(horizontal = Theme.spacing.md))
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SkeletonPreview() {
    Theme {
        Column(modifier = Modifier.padding(Theme.spacing.md)) {
            SkeletonBox(modifier = Modifier.fillMaxWidth().size(height = 120.dp, width = 320.dp))
            SkeletonList(itemCount = 3)
        }
    }
}
