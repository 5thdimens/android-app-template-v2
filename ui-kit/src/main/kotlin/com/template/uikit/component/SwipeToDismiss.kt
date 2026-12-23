package com.template.uikit.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox as MaterialSwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState as MaterialSwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.template.uikit.theme.Theme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

enum class SwipeDirection { START_TO_END, END_TO_START }

private fun SwipeToDismissBoxValue.toSwipeDirection(): SwipeDirection? = when (this) {
    SwipeToDismissBoxValue.Settled -> null
    SwipeToDismissBoxValue.StartToEnd -> SwipeDirection.START_TO_END
    SwipeToDismissBoxValue.EndToStart -> SwipeDirection.END_TO_START
}

/**
 * Ui-kit-owned swipe-to-dismiss state (wraps Material's state) so callers
 * can reset a row whose dismissal they vetoed/failed, without importing
 * Material3 types. In a lazy list, key the state by item id at the call
 * site (`remember(itemId) { ... }` via [rememberSwipeToDismissState] in
 * the item content) so recycled rows never inherit a dismissed state.
 */
@OptIn(ExperimentalMaterial3Api::class)
class SwipeToDismissState internal constructor(
    internal val delegate: MaterialSwipeToDismissBoxState,
    private val scope: CoroutineScope,
) {
    /** True while the row sits settled (not dismissed/animating out). */
    val isSettled: Boolean get() = delegate.settledValue == SwipeToDismissBoxValue.Settled

    /** Animate back to settled (e.g. after a vetoed or failed dismissal). */
    suspend fun reset() = delegate.reset()

    /** Fire-and-forget [reset] for click handlers (no caller coroutine). */
    fun resetAsync() {
        scope.launch { delegate.reset() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberSwipeToDismissState(
    confirmOnDismiss: ((SwipeDirection) -> Boolean)? = null,
): SwipeToDismissState {
    val scope = rememberCoroutineScope()
    // M3 1.5 takes confirmValueChange on the state factory, not the
    // composable; hold it in updated state so the (remembered) factory
    // lambda always consults the latest veto decision.
    val currentConfirm by rememberUpdatedState(confirmOnDismiss)
    val delegate = rememberSwipeToDismissBoxState(
        initialValue = SwipeToDismissBoxValue.Settled,
        confirmValueChange = { value ->
            when (value) {
                SwipeToDismissBoxValue.Settled -> true
                SwipeToDismissBoxValue.StartToEnd ->
                    currentConfirm?.invoke(SwipeDirection.START_TO_END) ?: true
                SwipeToDismissBoxValue.EndToStart ->
                    currentConfirm?.invoke(SwipeDirection.END_TO_START) ?: true
            }
        },
    )
    return remember(delegate, scope) { SwipeToDismissState(delegate, scope) }
}

/**
 * Swipe-to-dismiss list-row wrapper. [onDismissed] fires once when a swipe
 * passes the threshold (caller removes the item from its model — the row
 * then leaves composition). [confirmOnDismiss] may veto a direction
 * (return false to snap back — combine with `state.resetAsync()` if the
 * row settled dismissed). The background is an error-container surface
 * aligned to the swipe direction, with caller content (delete glyph).
 *
 * [enabled] = false freezes the row entirely (no gestures, no dismiss
 * callbacks); an empty [enabledDirections] does the same per-direction.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeToDismissBox(
    onDismissed: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    enabledDirections: Set<SwipeDirection> = setOf(
        SwipeDirection.START_TO_END,
        SwipeDirection.END_TO_START,
    ),
    confirmOnDismiss: ((SwipeDirection) -> Boolean)? = null,
    state: SwipeToDismissState? = null,
    backgroundContent: @Composable RowScope.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    // When the caller supplies [state], its own confirmOnDismiss (given to
    // rememberSwipeToDismissState) governs; [confirmOnDismiss] here only
    // applies to the internally-created state.
    val internalState = rememberSwipeToDismissState(confirmOnDismiss)
    val effective = state ?: internalState
    val materialState = effective.delegate
    // Fresh callback and gates per composition: capturing any of these
    // directly could fire a stale (previous item's) lambda or use stale
    // permissions after rebound. The effect reads these latest states when
    // it runs, rather than retaining gesture-time values.
    val currentOnDismissed by rememberUpdatedState(onDismissed)
    val currentEnabled by rememberUpdatedState(enabled)
    val currentEnabledDirections by rememberUpdatedState(enabledDirections)
    // A closed gate is also a composition key. If it closes after the
    // threshold but before the effect, the pending Settled -> dismissed
    // transition is consumed immediately; a subsequent re-open starts with
    // the already-dismissed value and cannot release that stale callback.
    // Allowed -> allowed direction changes do not reset the transition.
    val directionAtComposition = materialState.currentValue.toSwipeDirection()
    val gateClosed = !enabled ||
        (directionAtComposition != null && directionAtComposition !in enabledDirections)
    // Fire only on the Settled -> dismissed TRANSITION within this
    // composition lifetime: entering composition already-dismissed (a
    // saveable-state restore after rotation/process death) must not
    // re-fire onDismissed for a dismissal the previous incarnation
    // already reported.
    var lastDismissValue by remember(materialState, gateClosed) {
        mutableStateOf(materialState.currentValue)
    }
    LaunchedEffect(materialState.currentValue, gateClosed) {
        val current = materialState.currentValue
        val direction = current.toSwipeDirection()
        val shouldNotify = lastDismissValue == SwipeToDismissBoxValue.Settled &&
            current != SwipeToDismissBoxValue.Settled &&
            currentEnabled &&
            direction != null &&
            direction in currentEnabledDirections
        // Consume the transition even when its latest gate is closed. The
        // latest states, rather than gesture-time flags, decide notification.
        lastDismissValue = current
        if (shouldNotify) currentOnDismissed()
    }
    MaterialSwipeToDismissBox(
        state = materialState,
        modifier = modifier,
        gesturesEnabled = enabled,
        enableDismissFromStartToEnd =
            enabled && SwipeDirection.START_TO_END in enabledDirections,
        enableDismissFromEndToStart =
            enabled && SwipeDirection.END_TO_START in enabledDirections,
        backgroundContent = {
            Surface(
                color = SurfaceColor.ERROR_CONTAINER,
                shape = com.template.uikit.theme.ShapeToken.SMALL,
                modifier = Modifier.fillMaxSize(),
            ) {
                // Glyph sits on the side the swipe reveals: Start for a
                // start-to-end swipe, End for end-to-start (previously
                // pinned Start, invisible for end-to-start rows).
                val alignEnd =
                    materialState.dismissDirection == SwipeToDismissBoxValue.EndToStart
                androidx.compose.foundation.layout.Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = Theme.spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (alignEnd) {
                        Arrangement.End
                    } else {
                        Arrangement.Start
                    },
                ) {
                    backgroundContent()
                }
            }
        },
        content = { content() },
    )
}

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
