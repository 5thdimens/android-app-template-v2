package com.template.uikit.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Theme
import com.template.uikit.theme.LocalSpacing

/** Full-screen loading state shared by features (UDF: Loading). */
@Composable
fun LoadingState(modifier: Modifier = Modifier, message: String? = null) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(LocalSpacing.current.lg)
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
                modifier = Modifier.padding(top = LocalSpacing.current.md),
                textAlign = TextAlign.Center,
            )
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
    // Stitch templates-empty illustration: 240x128dp slot, Crop anchored
    // to the top (web original: w-60 h-32 object-cover object-top).
    imageModel: Any? = null,
    imageContentDescription: String? = null,
    actionIcon: com.template.uikit.theme.Icons? = null,
    actionEnabled: Boolean = true,
) {
    val spacing = LocalSpacing.current
    Column(
        modifier = modifier.fillMaxSize().padding(spacing.lg),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (imageModel != null) {
            // Stitch spec: 240x128 frame, object-cover anchored TOP. The
            // anchoring is the fix — Compose's default center crop sliced
            // the portrait asset's subject in half at the top edge.
            Image(
                model = imageModel,
                contentDescription = imageContentDescription,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier
                    .size(width = 240.dp, height = 128.dp)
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
        modifier = modifier.padding(LocalSpacing.current.md),
        color = SurfaceColor.ERROR_CONTAINER,
        shape = com.template.uikit.theme.ShapeToken.MEDIUM,
    ) {
        Column(modifier = Modifier.padding(LocalSpacing.current.md)) {
            Text(text = message, color = TextColor.ON_ERROR_CONTAINER)
            if (onRetry != null) {
                Button(
                    text = retryLabel,
                    onClick = onRetry,
                    variant = ButtonVariant.TEXT,
                    enabled = retryEnabled,
                    modifier = Modifier.padding(top = LocalSpacing.current.sm),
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
