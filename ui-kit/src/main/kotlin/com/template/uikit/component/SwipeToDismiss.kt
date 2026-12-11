package com.template.uikit.component

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox as MaterialSwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.template.uikit.theme.Theme

enum class SwipeDirection { START_TO_END, END_TO_START }

/**
 * Swipe-to-dismiss list-row wrapper. Owns the dismiss state; [onDismissed]
 * fires once when a swipe passes the threshold (caller removes the item
 * from its model — the row then leaves composition). The background is an
 * error-container surface with caller content (e.g. a delete glyph).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeToDismissBox(
    onDismissed: () -> Unit,
    modifier: Modifier = Modifier,
    enabledDirections: Set<SwipeDirection> = setOf(
        SwipeDirection.START_TO_END,
        SwipeDirection.END_TO_START,
    ),
    backgroundContent: @Composable RowScope.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    val state = rememberSwipeToDismissBoxState(
        initialValue = SwipeToDismissBoxValue.Settled,
    )
    LaunchedEffect(state.currentValue) {
        if (state.currentValue != SwipeToDismissBoxValue.Settled) {
            onDismissed()
        }
    }
    MaterialSwipeToDismissBox(
        state = state,
        modifier = modifier,
        enableDismissFromStartToEnd = SwipeDirection.START_TO_END in enabledDirections,
        enableDismissFromEndToStart = SwipeDirection.END_TO_START in enabledDirections,
        backgroundContent = {
            Surface(
                color = SurfaceColor.ERROR_CONTAINER,
                shape = com.template.uikit.theme.ShapeToken.SMALL,
                modifier = Modifier.fillMaxSize(),
            ) {
                androidx.compose.foundation.layout.Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = Theme.spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Start,
                ) {
                    backgroundContent()
                }
            }
        },
        content = { content() },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Preview(showBackground = true)
@Composable
private fun SwipePreview() {
    Theme {
        SwipeToDismissBox(
            onDismissed = {},
            backgroundContent = {
                Icon(icon = com.template.uikit.theme.Icons.Delete, contentDescription = null)
            },
        ) {
            ListItem(headline = "Swipe me", supporting = "Background shows on swipe")
        }
    }
}
