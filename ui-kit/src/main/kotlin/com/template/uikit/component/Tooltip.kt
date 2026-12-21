package com.template.uikit.component

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.RichTooltip as MaterialRichTooltip
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.template.uikit.theme.Theme

/**
 * Plain text tooltip anchored above [content] (long-press/focus reveal,
 * Material behaviour). State is owned inside; callers supply copy + child.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Tooltip(
    text: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val tooltipState = rememberTooltipState()
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
            androidx.compose.material3.TooltipAnchorPosition.Above,
        ),
        tooltip = {
            PlainTooltip {
                Text(text = text, role = TextRole.BODY_SMALL)
            }
        },
        state = tooltipState,
        modifier = modifier,
        content = content,
    )
}

/** Rich tooltip with title/body and an optional action button. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RichTooltip(
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val tooltipState = rememberTooltipState()
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
            androidx.compose.material3.TooltipAnchorPosition.Above,
        ),
        tooltip = {
            MaterialRichTooltip(
                title = { Text(text = title, role = null) },
                text = { Text(text = text, role = null) },
                action = if (actionLabel != null && onAction != null) {
                    {
                        Button(
                            text = actionLabel,
                            onClick = {
                                // Dismiss first: the tooltip must not linger
                                // over the UI the action just changed.
                                tooltipState.dismiss()
                                onAction()
                            },
                            variant = ButtonVariant.TEXT,
                        )
                    }
                } else {
                    null
                },
            )
        },
        state = tooltipState,
        modifier = modifier,
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Preview(showBackground = true)
@Composable
private fun TooltipPreview() {
    Theme {
        Tooltip(text = "More options") {
            Text(
                text = "Long-press me",
                modifier = Modifier.padding(Theme.spacing.md),
            )
        }
    }
}
