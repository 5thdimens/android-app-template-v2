package com.template.uikit.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.BottomAppBar as MaterialBottomAppBar
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.Scaffold as MaterialScaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Theme

enum class TopAppBarVariant { SMALL, CENTER_ALIGNED, MEDIUM, LARGE }

/**
 * Screen chrome: top app bar (when [title]/[onBack] supplied) + snackbar
 * host (when [snackbarHostState] supplied) + optional FAB/bottom bar.
 * Content receives the scaffold [PaddingValues] exactly as Material does.
 *
 * [TopAppBarVariant.SMALL] is the stitch compact bar (back glyph +
 * title-large title); [TopAppBarVariant.LARGE] is the stitch large bar
 * (display-large title with trailing circle actions). Both bars sit on
 * the plain surface below the status-bar inset.
 *
 * Window insets follow the original Breeze implementation: the bars
 * consume the system-bar insets themselves (`windowInsetsPadding(
 * statusBars)` in [TopAppBar], `navigationBarsPadding()` in
 * `NavigationBar`), so Material's `contentWindowInsets` is pinned to
 * zero. M3 1.5's default (system bars) would add the insets a second
 * time on top of the measured bar heights — measured on device as
 * +29.5dp below the top bar and +15dp under the bottom bar vs the
 * original (M3 1.3-era) layout.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Scaffold(
    modifier: Modifier = Modifier,
    title: String? = null,
    onBack: (() -> Unit)? = null,
    backContentDescription: String? = null,
    backEnabled: Boolean = true,
    topAppBarVariant: TopAppBarVariant = TopAppBarVariant.SMALL,
    snackbarHostState: SnackbarHostState? = null,
    actions: @Composable RowScope.() -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    MaterialScaffold(
        modifier = modifier,
        containerColor = Theme.colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            if (title != null || onBack != null) {
                TopAppBar(
                    title = title ?: "",
                    variant = topAppBarVariant,
                    onBack = onBack,
                    backContentDescription = backContentDescription,
                    backEnabled = backEnabled,
                    actions = actions,
                )
            }
        },
        bottomBar = bottomBar,
        snackbarHost = {
            if (snackbarHostState != null) {
                SnackbarHost(state = snackbarHostState)
            }
        },
        floatingActionButton = floatingActionButton,
        content = content,
    )
}

/** Top app bar without the scaffold (custom chrome, previews). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopAppBar(
    title: String,
    modifier: Modifier = Modifier,
    variant: TopAppBarVariant = TopAppBarVariant.SMALL,
    onBack: (() -> Unit)? = null,
    backContentDescription: String? = null,
    backEnabled: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val spacing = Theme.spacing
    when (variant) {
        TopAppBarVariant.SMALL -> {
            // Stitch compact bar: plain back arrow, title-large title,
            // 12dp horizontal / 8dp vertical padding under the status inset.
            Surface(color = Theme.colors.surface, modifier = modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(horizontal = spacing.md, vertical = spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onBack != null) {
                        BackButton(
                            onClick = onBack,
                            contentDescription = backContentDescription ?: stringResource(com.template.uikit.R.string.uikit_back),
                            enabled = backEnabled,
                        )
                    }
                    Text(
                        text = title,
                        role = TextRole.TITLE_LARGE,
                        color = TextColor.ON_SURFACE,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(spacing.gapXs),
                        verticalAlignment = Alignment.CenterVertically,
                        content = actions,
                    )
                }
            }
        }

        TopAppBarVariant.LARGE -> {
            // Stitch large bar: display-large title, 16dp sides, 16/8dp
            // vertical padding, circle actions trailing at title height.
            Surface(color = Theme.colors.surface, modifier = modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(start = spacing.lg, end = spacing.lg, top = spacing.lg, bottom = spacing.sm),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (onBack != null) {
                            BackButton(
                                onClick = onBack,
                                contentDescription = backContentDescription ?: stringResource(com.template.uikit.R.string.uikit_back),
                                enabled = backEnabled,
                            )
                        }
                        Text(
                            text = title,
                            role = TextRole.DISPLAY_LARGE,
                            color = TextColor.ON_SURFACE,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            // Weight (like SMALL): long titles ellipsize
                            // instead of pushing trailing actions off-bar.
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        content = actions,
                    )
                }
            }
        }

        TopAppBarVariant.CENTER_ALIGNED -> CenterAlignedTopAppBar(
            // Ellipsize like SMALL/LARGE: the wrapper default is unbounded
            // lines, which wraps and clips mid-glyph in the 64dp bar.
            title = {
                Text(
                    text = title,
                    role = TextRole.TITLE_LARGE,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            colors = androidx.compose.material3.TopAppBarDefaults.centerAlignedTopAppBarColors(
                containerColor = Theme.colors.surface,
                scrolledContainerColor = Theme.colors.surface,
            ),
            modifier = modifier,
            navigationIcon = {
                if (onBack != null) {
                    BackButton(
                        onClick = onBack,
                        contentDescription = backContentDescription ?: stringResource(com.template.uikit.R.string.uikit_back),
                        enabled = backEnabled,
                    )
                }
            },
            actions = actions,
        )

        TopAppBarVariant.MEDIUM -> MediumTopAppBar(
            title = {
                Text(
                    text = title,
                    role = TextRole.HEADLINE_LARGE,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            colors = androidx.compose.material3.TopAppBarDefaults.mediumTopAppBarColors(
                containerColor = Theme.colors.surface,
                scrolledContainerColor = Theme.colors.surface,
            ),
            modifier = modifier,
            navigationIcon = {
                if (onBack != null) {
                    BackButton(
                        onClick = onBack,
                        contentDescription = backContentDescription ?: stringResource(com.template.uikit.R.string.uikit_back),
                        enabled = backEnabled,
                    )
                }
            },
            actions = actions,
        )
    }
}

/** Bottom app bar (FAB-docked or plain action bar); content is a row. */
@Composable
fun BottomAppBar(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    MaterialBottomAppBar(
        modifier = modifier,
        containerColor = Theme.colors.surface,
        contentColor = Theme.colors.onSurface,
        content = content,
    )
}

@Preview(showBackground = true)
@Composable
private fun ScaffoldPreview() {
    Theme {
        Scaffold(
            title = "Home",
            onBack = {},
            backContentDescription = "Back",
        ) { padding ->
            Box(
                modifier = Modifier.padding(padding),
            ) {
                Text("Content")
            }
        }
    }
}
