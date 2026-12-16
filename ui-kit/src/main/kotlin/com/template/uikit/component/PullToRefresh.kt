package com.template.uikit.component

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox as MaterialPullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.template.uikit.theme.Theme

/**
 * Pull-to-refresh wrapper. [isRefreshing] is caller/VM state; the
 * gesture only fires [onRefresh]. The indicator is pinned to theme
 * tokens (surface-container disc, primary spinner) so it matches the
 * design-system spinner in both modes instead of Material defaults.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()
    MaterialPullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        enabled = enabled,
        state = state,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = state,
                isRefreshing = isRefreshing,
                containerColor = Theme.colors.surfaceContainerLow,
                color = Theme.colors.primary,
            )
        },
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Preview(showBackground = true)
@Composable
private fun PullToRefreshPreview() {
    Theme {
        PullToRefreshBox(
            isRefreshing = false,
            onRefresh = {},
            modifier = Modifier.fillMaxSize(),
        ) {
            Text(
                text = "Pull to refresh",
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(Theme.spacing.md),
            )
        }
    }
}
