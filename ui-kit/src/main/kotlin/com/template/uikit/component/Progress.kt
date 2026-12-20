package com.template.uikit.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator as MaterialCircularProgressIndicator
import androidx.compose.material3.CircularWavyProgressIndicator as MaterialCircularWavyProgressIndicator
import androidx.compose.material3.ContainedLoadingIndicator as MaterialContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator as MaterialLinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator as MaterialLinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator as MaterialLoadingIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.template.uikit.theme.Theme

private fun Float?.sanitizedProgress(): Float? =
    if (this == null || isNaN()) null else coerceIn(0f, 1f)

/**
 * Circular progress, pinned to the design-system spinner (primary on
 * primary-container track, the pair `LoadingOverlay` has always used)
 * so every spinner reads identically in both modes instead of falling
 * back to Material defaults. [progress] in 0f..1f = determinate;
 * `null` = indeterminate (the common loading case). No raw colour or
 * stroke escape hatches: if a surface needs a different spinner, it
 * needs a design-system variant, not a hex at the call site.
 */
@Composable
fun CircularProgressIndicator(
    modifier: Modifier = Modifier,
    progress: Float? = null,
) {
    // Out-of-range/NaN caller progress degrades instead of reaching
    // Material's draw math raw (NaN -> indeterminate, else clamped).
    val p = progress.sanitizedProgress()
    if (p != null) {
        MaterialCircularProgressIndicator(
            progress = { p },
            modifier = modifier,
            color = Theme.colors.primary,
            trackColor = Theme.colors.primaryContainer,
        )
    } else {
        MaterialCircularProgressIndicator(
            modifier = modifier,
            color = Theme.colors.primary,
            trackColor = Theme.colors.primaryContainer,
        )
    }
}

/** Linear progress, same pinned pair as [CircularProgressIndicator]. */
@Composable
fun LinearProgressIndicator(
    modifier: Modifier = Modifier,
    progress: Float? = null,
) {
    // Out-of-range/NaN caller progress degrades instead of reaching
    // Material's draw math raw (NaN -> indeterminate, else clamped).
    val p = progress.sanitizedProgress()
    if (p != null) {
        MaterialLinearProgressIndicator(
            progress = { p },
            modifier = modifier,
            color = Theme.colors.primary,
            trackColor = Theme.colors.primaryContainer,
        )
    } else {
        MaterialLinearProgressIndicator(
            modifier = modifier,
            color = Theme.colors.primary,
            trackColor = Theme.colors.primaryContainer,
        )
    }
}

/** M3-Expressive wavy circular progress, pinned like [CircularProgressIndicator]. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WavyCircularProgressIndicator(
    modifier: Modifier = Modifier,
    progress: Float? = null,
) {
    // Out-of-range/NaN caller progress degrades instead of reaching
    // Material's draw math raw (NaN -> indeterminate, else clamped).
    val p = progress.sanitizedProgress()
    if (p != null) {
        MaterialCircularWavyProgressIndicator(
            progress = { p },
            modifier = modifier,
            color = Theme.colors.primary,
            trackColor = Theme.colors.primaryContainer,
        )
    } else {
        MaterialCircularWavyProgressIndicator(
            modifier = modifier,
            color = Theme.colors.primary,
            trackColor = Theme.colors.primaryContainer,
        )
    }
}

/** M3-Expressive wavy linear progress, pinned like [LinearProgressIndicator]. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WavyLinearProgressIndicator(
    modifier: Modifier = Modifier,
    progress: Float? = null,
) {
    // Out-of-range/NaN caller progress degrades instead of reaching
    // Material's draw math raw (NaN -> indeterminate, else clamped).
    val p = progress.sanitizedProgress()
    if (p != null) {
        MaterialLinearWavyProgressIndicator(
            progress = { p },
            modifier = modifier,
            color = Theme.colors.primary,
            trackColor = Theme.colors.primaryContainer,
        )
    } else {
        MaterialLinearWavyProgressIndicator(
            modifier = modifier,
            color = Theme.colors.primary,
            trackColor = Theme.colors.primaryContainer,
        )
    }
}

/** M3-Expressive morphing loading indicator (indeterminate by design). */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LoadingIndicator(modifier: Modifier = Modifier) {
    MaterialLoadingIndicator(modifier = modifier, color = Theme.colors.primary)
}

/** M3-Expressive contained loading indicator (indeterminate by design). */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ContainedLoadingIndicator(modifier: Modifier = Modifier) {
    MaterialContainedLoadingIndicator(
        modifier = modifier,
        containerColor = Theme.colors.primaryContainer,
        indicatorColor = Theme.colors.onPrimaryContainer,
    )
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
