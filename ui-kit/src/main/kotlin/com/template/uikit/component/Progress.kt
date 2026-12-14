package com.template.uikit.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.CircularProgressIndicator as MaterialCircularProgressIndicator
import androidx.compose.material3.CircularWavyProgressIndicator as MaterialCircularWavyProgressIndicator
import androidx.compose.material3.ContainedLoadingIndicator as MaterialContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator as MaterialLinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator as MaterialLinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator as MaterialLoadingIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import com.template.uikit.theme.Theme

/**
 * Circular progress. [progress] in 0f..1f = determinate; `null` =
 * indeterminate (the common loading case). [color]/[strokeWidth]
 * default to the Material defaults, as does a `null` [trackColor]
 * (the per-mode Material track colour), preserving every existing
 * call site; design-system callers (e.g. `LoadingOverlay`) pass
 * Breeze tokens to pin the Stitch spinner track.
 */
@Composable
fun CircularProgressIndicator(
    modifier: Modifier = Modifier,
    progress: Float? = null,
    color: Color = ProgressIndicatorDefaults.circularColor,
    trackColor: Color? = null,
    strokeWidth: Dp = ProgressIndicatorDefaults.CircularStrokeWidth,
) {
    if (progress != null) {
        MaterialCircularProgressIndicator(
            progress = { progress },
            modifier = modifier,
            color = color,
            trackColor = trackColor ?: ProgressIndicatorDefaults.circularDeterminateTrackColor,
            strokeWidth = strokeWidth,
        )
    } else {
        MaterialCircularProgressIndicator(
            modifier = modifier,
            color = color,
            trackColor = trackColor ?: ProgressIndicatorDefaults.circularIndeterminateTrackColor,
            strokeWidth = strokeWidth,
        )
    }
}

/** Linear progress. [progress] in 0f..1f = determinate; `null` = indeterminate. */
@Composable
fun LinearProgressIndicator(
    modifier: Modifier = Modifier,
    progress: Float? = null,
) {
    if (progress != null) {
        MaterialLinearProgressIndicator(progress = { progress }, modifier = modifier)
    } else {
        MaterialLinearProgressIndicator(modifier = modifier)
    }
}

/** M3-Expressive wavy circular progress. [progress] null = indeterminate. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WavyCircularProgressIndicator(
    modifier: Modifier = Modifier,
    progress: Float? = null,
) {
    if (progress != null) {
        MaterialCircularWavyProgressIndicator(progress = { progress }, modifier = modifier)
    } else {
        MaterialCircularWavyProgressIndicator(modifier = modifier)
    }
}

/** M3-Expressive wavy linear progress. [progress] null = indeterminate. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WavyLinearProgressIndicator(
    modifier: Modifier = Modifier,
    progress: Float? = null,
) {
    if (progress != null) {
        MaterialLinearWavyProgressIndicator(progress = { progress }, modifier = modifier)
    } else {
        MaterialLinearWavyProgressIndicator(modifier = modifier)
    }
}

/** M3-Expressive morphing loading indicator (indeterminate by design). */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LoadingIndicator(modifier: Modifier = Modifier) {
    MaterialLoadingIndicator(modifier = modifier)
}

/** M3-Expressive contained loading indicator (indeterminate by design). */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ContainedLoadingIndicator(modifier: Modifier = Modifier) {
    MaterialContainedLoadingIndicator(modifier = modifier)
}

@Preview(showBackground = true)
@Composable
private fun ProgressPreview() {
    Theme {
        Column(
            modifier = Modifier.padding(Theme.spacing.md),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Theme.spacing.md),
        ) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            CircularProgressIndicator()
            LoadingIndicator()
        }
    }
}
