package com.template.uikit.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Theme

/** Append-page state for paginated lazy lists (Paging 3 or hand-rolled). */
sealed interface LoadMoreUiState {
    /** More may exist but no page load is in flight — render nothing. */
    data object Hidden : LoadMoreUiState

    /** A page load is in flight. */
    data object Loading : LoadMoreUiState

    /** The last page has loaded — render the end marker. */
    data object EndOfList : LoadMoreUiState

    /** The append failed; [message] is caller-localised safe copy. */
    data class Error(val message: String) : LoadMoreUiState
}

/**
 * Footer row for paginated lists: spinner while [LoadMoreUiState.Loading],
 * an error card with retry on [LoadMoreUiState.Error], an end-of-list
 * marker at [LoadMoreUiState.EndOfList], and nothing while
 * [LoadMoreUiState.Hidden]. Place it as the last item of the lazy list.
 */
@Composable
fun LoadMoreFooter(
    state: LoadMoreUiState,
    retryLabel: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    loadingLabel: String? = null,
    endLabel: String? = null,
    retryEnabled: Boolean = true,
) {
    when (state) {
        LoadMoreUiState.Hidden -> Unit
        LoadMoreUiState.Loading -> Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(Theme.spacing.md)
                // No contentDescription here: the visible label Text below
                // is the sole publisher (a CD plus identical text reads
                // the label twice — the LoadingState anti-pattern).
                .semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(Theme.spacing.xl))
            if (loadingLabel != null) {
                Text(
                    text = loadingLabel,
                    color = TextColor.ON_SURFACE_VARIANT,
                    modifier = Modifier.padding(start = Theme.spacing.sm),
                )
            }
        }
        // No hard-coded test tag here: the caller's modifier may already
        // carry one, and chaining a second testTag produced a merged node
        // that asserted as not-displayed.
        is LoadMoreUiState.Error -> ErrorCard(
            message = state.message,
            onRetry = onRetry,
            retryLabel = retryLabel,
            retryEnabled = retryEnabled,
            modifier = modifier,
        )
        LoadMoreUiState.EndOfList -> Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = Theme.spacing.md, vertical = Theme.spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Divider(modifier = Modifier.fillMaxWidth(0.4f))
            if (endLabel != null) {
                Text(
                    text = endLabel,
                    role = TextRole.BODY_SMALL,
                    color = TextColor.ON_SURFACE_VARIANT,
                    modifier = Modifier.padding(top = Theme.spacing.sm),
                )
            }
        }
    }
}

/**
 * Section heading for grouped lists/forms: title, optional supporting
 * line, optional trailing text action. Use as the section's first lazy
 * item (with `stickyHeader` where the list supports it) instead of
 * hand-rolled heading rows.
 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Theme.spacing.md, vertical = Theme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, role = TextRole.TITLE_MEDIUM)
            if (supportingText != null) {
                Text(
                    text = supportingText,
                    role = TextRole.BODY_SMALL,
                    color = TextColor.ON_SURFACE_VARIANT,
                )
            }
        }
        if (actionLabel != null && onAction != null) {
            Button(text = actionLabel, onClick = onAction, variant = ButtonVariant.TEXT)
        }
    }
}

/**
 * Centres content at most [maxWidth] wide — the phone-screen rhythm on
 * tablets/foldables (forms and detail sheets stop stretching edge-to-edge).
 */
@Composable
fun MaxWidthContainer(
    modifier: Modifier = Modifier,
    maxWidth: Dp? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Box(modifier = Modifier.widthIn(max = maxWidth ?: Theme.spacing.contentMaxWidth).fillMaxWidth()) {
            content()
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PaginationPreview() {
    Theme {
        Column {
            SectionHeader(title = "This week", supportingText = "3 records", actionLabel = "See all", onAction = {})
            LoadMoreFooter(
                state = LoadMoreUiState.Error("Could not load more surveys"),
                retryLabel = "Retry",
                onRetry = {},
                loadingLabel = "Loading more",
                endLabel = "End of list",
            )
            MaxWidthContainer {
                Text(text = "Centred at most contentMaxWidth wide", modifier = Modifier.padding(Theme.spacing.md))
            }
        }
    }
}
