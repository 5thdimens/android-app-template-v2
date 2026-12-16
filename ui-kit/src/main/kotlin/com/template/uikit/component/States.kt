package com.template.uikit.component

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Theme

/** Full-screen loading state shared by features (UDF: Loading). */
@Composable
fun LoadingState(modifier: Modifier = Modifier, message: String? = null) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(Theme.spacing.lg)
            // Announce loading to accessibility services when the caller
            // provides a localised message (ui-kit hardcodes no copy).
            .then(
                if (message != null) {
                    Modifier.semantics { contentDescription = message }
                } else {
                    Modifier
                },
            ),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        if (message != null) {
            Text(
                text = message,
                modifier = Modifier.padding(top = Theme.spacing.md),
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Blocking loading overlay over live content (Stitch "Syncing Loading",
 * FieldSync project 9404398787114819956): translucent background scrim
 * with a centred surface card — 44dp spinner ring (primary arc on the
 * primary-soft track), `title-lg` heading and optional `body-sm`
 * message. Unlike [LoadingState] it does not replace the content:
 * the content is the [content] slot, drawn blurred beneath the
 * scrim while [visible] holds (the card stays centred on screen).
 *
 * [visible] is the single visibility switch: when false the overlay
 * leaves the semantics tree, stops consuming touches, and the
 * content's semantics and sharpness return. Enter/exit are plain
 * fades plus an animated blur radius on the Breeze motion tokens
 * (`surfaceEnter` 220ms / `surfaceExit` 150ms); input stays blocked
 * during the exit fade. Copy is caller-supplied and localised, as
 * with every ui-kit state component.
 *
 * The Stitch backdrop blurs the content beneath (`backdrop-blur-sm`,
 * 4px). Compose can only blur a composable's own rendering — never
 * siblings drawn behind it — so [content] lives inside this
 * component and takes the blur. `Modifier.blur` needs API 31+
 * (minSdk 26); below that the overlay degrades to the 35% scrim
 * alone. While visible — and until the exit fade completes — [content]
 * is also removed from the accessibility tree (Stitch `aria-hidden` on
 * the background), matching the touch block that also outlives [visible]
 * by the exit duration. Back presses are *not* consumed: callers that
 * must trap Back while loading add their own `BackHandler`.
 */
@Composable
fun LoadingOverlay(
    visible: Boolean,
    title: String,
    message: String? = null,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val spacing = Theme.spacing
    val motion = Theme.motion
    // Stitch `backdrop-blur-sm` (4px): animate the radius with the
    // same enter/exit durations as the card fade so blur and scrim
    // arrive/depart together instead of snapping.
    val animatedBlurRadius by animateDpAsState(
        targetValue = if (visible) 4.dp else 0.dp,
        animationSpec = tween(
            durationMillis = if (visible) motion.surfaceEnterMs else motion.surfaceExitMs,
            easing = FastOutSlowInEasing,
        ),
        label = "LoadingOverlayBlur",
    )
    // Content leaves the a11y tree synchronously on show, but only
    // returns after the exit fade completes — the same window during
    // which touches stay blocked, so semantics and input never disagree.
    // Rapid re-show cancels the pending restore (LaunchedEffect restart).
    // Measured on the frame clock (withFrameNanos), like the fade itself:
    // a wall-clock delay would race the animation under the test clock.
    var contentHiddenFromA11y by remember { mutableStateOf(visible) }
    LaunchedEffect(visible) {
        if (visible) {
            contentHiddenFromA11y = true
        } else {
            val startNanos = withFrameNanos { it }
            var elapsedMs = 0L
            while (elapsedMs < motion.surfaceExitMs) {
                elapsedMs = withFrameNanos { it - startNanos } / 1_000_000L
            }
            contentHiddenFromA11y = false
        }
    }
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && animatedBlurRadius > 0.dp) {
                        Modifier.blur(
                            radius = animatedBlurRadius,
                            edgeTreatment = BlurredEdgeTreatment.Rectangle,
                        )
                    } else {
                        Modifier
                    },
                )
                // Stitch marks the background `aria-hidden`: while the
                // overlay is up, content beneath stays visible (blurred)
                // but leaves the accessibility tree entirely.
                .then(if (contentHiddenFromA11y) Modifier.clearAndSetSemantics { } else Modifier),
        ) {
            content()
        }
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.fillMaxSize(),
            enter = fadeIn(
                animationSpec = tween(
                    durationMillis = motion.surfaceEnterMs,
                    easing = FastOutSlowInEasing,
                ),
            ),
            exit = fadeOut(
                animationSpec = tween(
                    durationMillis = motion.surfaceExitMs,
                    easing = FastOutSlowInEasing,
                ),
            ),
        ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Theme.colors.background.copy(alpha = 0.35f))
                // Block touches to content beneath without making the
                // scrim a clickable/button for accessibility services:
                // consume every event in the Initial pass, ahead of the
                // Main pass where underlying controls receive theirs.
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
                .padding(horizontal = spacing.xl)
                // Stitch `role="status" aria-live="polite"`: announce
                // title (and message) once on appear.
                .semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = if (message != null) "$title. $message" else title
                },
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                color = SurfaceColor.SURFACE,
                shape = com.template.uikit.theme.ShapeToken.EXTRA_LARGE,
                bordered = true,
                // Stitch card: `w-full max-w-[280px]`. Component-local
                // dp per the 240x128 illustration precedent in
                // [EmptyState]; features never see these values.
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 280.dp),
            ) {
                Column(
                    modifier = Modifier.padding(spacing.xl),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(spacing.md),
                ) {
                    // Stitch spinner: `w-11 h-11` ring (colour/track
                    // pinned by the design-system indicator itself).
                    CircularProgressIndicator(
                        modifier = Modifier.size(44.dp),
                        progress = progress,
                    )
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        Text(
                            text = title,
                            modifier = Modifier.semantics { heading() },
                            role = TextRole.TITLE_LARGE,
                            color = TextColor.ON_SURFACE,
                            textAlign = TextAlign.Center,
                        )
                        if (message != null) {
                            Text(
                                text = message,
                                role = TextRole.BODY_SMALL,
                                color = TextColor.ON_SURFACE_VARIANT,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun LoadingOverlayPreview() {
    Theme {
        LoadingOverlay(
            visible = true,
            title = "Syncing Sector Data",
            message = "Uploading 12 pending records from Grid Sector 4",
            modifier = Modifier.size(width = 390.dp, height = 700.dp),
        ) {
            Column(modifier = Modifier.padding(Theme.spacing.lg)) {
                Text(text = "Surveys", role = TextRole.TITLE_LARGE)
                Text(
                    text = "Content stays visible, blurred, behind the scrim",
                    color = TextColor.ON_SURFACE_VARIANT,
                    modifier = Modifier.padding(top = Theme.spacing.sm),
                )
            }
        }
    }
}

/** Full-screen empty state (UDF: Empty). */
@Composable
fun EmptyState(
    title: String,
    message: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    // Templates-empty illustration: 240x128dp slot, Crop anchored
    // top (Stitch spec: w-60 h-32 object-cover object-top; the Stitch
    // asset's subject sits in its upper portion).
    imageModel: Any? = null,
    imageContentDescription: String? = null,
    actionIcon: com.template.uikit.theme.Icons? = null,
    actionEnabled: Boolean = true,
) {
    val spacing = Theme.spacing
    Column(
        modifier = modifier.fillMaxSize().padding(spacing.lg),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (imageModel != null) {
            // Spec: 240x128 frame, object-cover anchored TOP (the
            // Stitch screen's `object-top`): the original Stitch
            // illustration (1200x896) places its subject in the
            // upper ~60%, so the top crop shows it complete and
            // cuts only the empty lower margin. Center crop would
            // slice the subject's top/bottom at this frame size.
            Image(
                model = imageModel,
                contentDescription = imageContentDescription,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier
                    .size(width = spacing.illustrationWidth, height = spacing.illustrationHeight)
                    .clip(Theme.shapes.extraLarge),
            )
            Text(
                text = title,
                role = TextRole.HEADLINE_MEDIUM,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = spacing.lg),
            )
        } else {
            Text(text = title, role = TextRole.TITLE_MEDIUM, textAlign = TextAlign.Center)
        }
        if (message != null) {
            Text(
                text = message,
                color = TextColor.ON_SURFACE_VARIANT,
                modifier = Modifier.padding(top = spacing.sm),
                textAlign = TextAlign.Center,
            )
        }
        if (actionLabel != null && onAction != null) {
            Button(
                text = actionLabel,
                onClick = onAction,
                icon = actionIcon,
                enabled = actionEnabled,
                modifier = Modifier.padding(top = spacing.lg),
            )
        }
    }
}

/** Inline error banner/card (UDF: ErrorBanner) — safe internal messages only, never stack traces. */
@Composable
fun ErrorCard(
    message: String,
    onRetry: (() -> Unit)? = null,
    // No default label: callers must pass a localised string (ui-kit
    // components never hardcode user-visible copy).
    retryLabel: String,
    modifier: Modifier = Modifier,
    retryEnabled: Boolean = true,
) {
    Surface(
        modifier = modifier.padding(Theme.spacing.md),
        color = SurfaceColor.ERROR_CONTAINER,
        shape = com.template.uikit.theme.ShapeToken.MEDIUM,
    ) {
        Column(modifier = Modifier.padding(Theme.spacing.md)) {
            Text(text = message, color = TextColor.ON_ERROR_CONTAINER)
            if (onRetry != null) {
                Button(
                    text = retryLabel,
                    onClick = onRetry,
                    variant = ButtonVariant.TEXT,
                    enabled = retryEnabled,
                    modifier = Modifier.padding(top = Theme.spacing.sm),
                )
            }
        }
    }
}

/**
 * Compact error scrim for overlaying live content (e.g. above a camera
 * preview): error-container surface, centred message, optional retry.
 */
@Composable
fun ErrorBanner(
    message: String,
    modifier: Modifier = Modifier,
    retryLabel: String? = null,
    onRetry: (() -> Unit)? = null,
    retryEnabled: Boolean = true,
) {
    Surface(
        modifier = modifier,
        color = SurfaceColor.ERROR_CONTAINER,
        shape = com.template.uikit.theme.ShapeToken.SMALL,
    ) {
        Column(
            modifier = Modifier.padding(Theme.spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(text = message, color = TextColor.ON_ERROR_CONTAINER)
            if (retryLabel != null && onRetry != null) {
                Button(
                    text = retryLabel,
                    onClick = onRetry,
                    variant = ButtonVariant.TEXT,
                    enabled = retryEnabled,
                )
            }
        }
    }
}
