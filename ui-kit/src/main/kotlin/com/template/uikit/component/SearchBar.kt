package com.template.uikit.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.ExpandedDockedSearchBar
import androidx.compose.material3.ExpandedFullScreenSearchBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SearchBar as MaterialSearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.SearchBarValue
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Icons
import com.template.uikit.theme.ShapeToken
import com.template.uikit.theme.Theme
import com.template.uikit.theme.resolve
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Breeze inline search pill (the stitch Surveys/Guidelines filter field):
 * full pill on the idle surface-2 fill, lifting to surface with a 1.5dp
 * primary outline on focus (120ms), search glyph leading, clear button
 * trailing while a query is present. Owns no query state (UDF).
 */
@Composable
fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    focusRequester: FocusRequester? = null,
    clearContentDescription: String? = null,
    // Opt-out for the trailing clear (×) shown while a query is present.
    showClearButton: Boolean = true,
    testTag: String? = null,
) {
    var isFocused by remember { mutableStateOf(false) }
    val spacing = Theme.spacing
    // Hoisted to the top of the composable (like TextField): creating the
    // synced state inside the content Box after the placeholder conditional
    // puts its remembers in a nested group whose lifetime is tied to that
    // branch toggling (i.e. the first typed character).
    val queryState = rememberSyncedTextFieldState(query, onQueryChange)
    val shownQueryEmpty = queryState.text.isEmpty()
    val colors = Theme.colors
    val container by animateColorAsState(
        targetValue = when {
            !enabled -> colors.surfaceVariant.copy(alpha = 0.55f)
            isFocused -> colors.surface
            else -> colors.surfaceVariant
        },
        animationSpec = tween(Theme.motion.stateChangeMs),
        label = "search_pill_bg",
    )
    val border by animateColorAsState(
        targetValue = if (isFocused && enabled) colors.primary else Color.Transparent,
        animationSpec = tween(Theme.motion.stateChangeMs),
        label = "search_pill_border",
    )
    var chain = modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = spacing.fieldHeight)
    if (testTag != null) chain = chain.testTag(testTag)
    Surface(
        shape = ShapeToken.FULL.resolve(),
        color = container,
        border = BorderStroke(1.5.dp, border),
        modifier = chain,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    // Specimen: glyph at left-md (12dp), text at pl-10 (40dp).
                    start = spacing.md,
                    end = if (!shownQueryEmpty) spacing.xs else spacing.lg,
                ),
        ) {
            Icon(
                icon = Icons.Search,
                contentDescription = null,
                tint = IconTint.ON_SURFACE_VARIANT,
                modifier = Modifier.size(spacing.iconSm),
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = spacing.sm, top = spacing.md, bottom = spacing.md),
            ) {
                if (shownQueryEmpty && !placeholder.isNullOrEmpty()) {
                    Text(
                        text = placeholder,
                        role = TextRole.BODY_MEDIUM,
                        color = TextColor.INK3,
                        maxLines = 1,
                    )
                }
                var fieldModifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { isFocused = it.isFocused }
                    .fieldInputSemantics(label = null, placeholder = placeholder)
                if (focusRequester != null) fieldModifier = fieldModifier.focusRequester(focusRequester)
                BasicTextField(
                    state = queryState,
                    enabled = enabled,
                    readOnly = readOnly,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = Theme.typography.bodyMedium.copy(
                        color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
                    ),
                    cursorBrush = SolidColor(colors.primary),
                    modifier = fieldModifier,
                )
            }
            if (!shownQueryEmpty && showClearButton && !readOnly) {
                // clickable owns the merged button semantics; the icon's
                // content description is the accessible name (an extra
                // semantics{role} block here read the control twice).
                // Hidden while readOnly (like sibling fields); visible but
                // disabled while the field is disabled (pass-14 contract);
                // routed through the internal state so a rejecting parent
                // resyncs instead of diverging.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(spacing.fieldHeight)
                        .clickable(enabled = enabled, role = Role.Button) {
                            queryState.clearInternalText()
                        },
                ) {
                    Icon(
                        icon = Icons.Close,
                        contentDescription = clearContentDescription
                            ?.takeIf { it.isNotBlank() }
                            ?: stringResource(com.template.uikit.R.string.uikit_clear),
                        tint = IconTint.ON_SURFACE_VARIANT,
                        modifier = Modifier.size(spacing.lg),
                    )
                }
            }
        }
    }
}

/**
 * Total grace window for an async parent to adopt an expansion change
 * before the sync helper treats it as rejected and forces the bar
 * back. Polled (see the collector below): a slow-but-adopting parent
 * must not be force-collapsed at an arbitrary early deadline and then
 * remounted when its adoption lands; a rejecting parent pays one
 * second of visible expansion before the authoritative collapse.
 */
private const val ADOPTION_GRACE_MS = 1_000L
private const val ADOPTION_POLL_MS = 50L

/**
 * Shared two-way sync between the external `active` contract and the
 * state-based [SearchBarState] (used by both [SearchBar] variants).
 * Disabling collapses an expanded bar: a disabled search must not keep
 * accepting input in its expanded surface while the caller believes it
 * is inactive — the collapse reports back through [onActiveChange].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberSyncedSearchBarState(
    active: Boolean,
    onActiveChange: (Boolean) -> Unit,
    enabled: Boolean,
    focusRequester: FocusRequester,
    clearBarFocus: () -> Unit,
): SearchBarState {
    val searchBarState = rememberSearchBarState(
        initialValue = if (active) SearchBarValue.Expanded else SearchBarValue.Collapsed,
    )
    val currentActive by rememberUpdatedState(active)
    val currentEnabled by rememberUpdatedState(enabled)
    val currentOnActiveChange by rememberUpdatedState(onActiveChange)
    val currentClearBarFocus by rememberUpdatedState(clearBarFocus)
    LaunchedEffect(active, enabled, searchBarState) {
        val currentlyExpanded = searchBarState.currentValue == SearchBarValue.Expanded
        val targetExpanded = searchBarState.targetValue == SearchBarValue.Expanded
        if (!enabled) {
            if (currentlyExpanded || targetExpanded) {
                // Disability owns the inactive report. Depending only on a
                // later settled-value emission loses it when collapse
                // animations cancel/interleave; the collector is gated below
                // so this cannot be delivered twice.
                if (currentActive) currentOnActiveChange(false)
                // Always (re)start the collapse while the bar is still
                // visibly expanded. Reporting inactive above can re-key this
                // effect; if that cancels an in-flight collapse after the
                // state's target became Collapsed, the restarted effect must
                // resume it rather than seeing targetExpanded == false and
                // leaving currentValue stuck at Expanded.
                searchBarState.animateToCollapsed()
            }
        } else if (active) {
            // Decide from targetValue, not currentValue: a rapid reopen while
            // a collapse animation is in flight must reverse the target even
            // though currentValue is still Expanded.
            if (!targetExpanded) searchBarState.animateToExpanded()
        } else if (currentlyExpanded || targetExpanded) {
            // Mirror the disabled branch: re-enabling mid-collapse cancels
            // the in-flight animateToCollapsed in this effect. If the
            // cancelled animation already moved targetValue to Collapsed,
            // a target-only check would leave the bar stranded at
            // intermediate progress (currentValue never changed, so the
            // collector below never re-fires). Resume from currentValue.
            searchBarState.animateToCollapsed()
        }
    }
    LaunchedEffect(searchBarState) {
        snapshotFlow { searchBarState.currentValue }.collect { value ->
            val isExpanded = value == SearchBarValue.Expanded
            // A disabled bar must never (re-)expand, even if the parent
            // keeps `active=true` or ignores the collapse report.
            if (isExpanded != currentActive || !currentEnabled) {
                val settled = searchBarState.targetValue == searchBarState.currentValue
                // While disabled, the effect above owns the one inactive
                // report; this collector only reports ordinary active changes
                // after the animation has settled (an in-flight reversal must
                // not emit a stale inactive transition).
                if (isExpanded != currentActive && currentEnabled && settled) {
                    currentOnActiveChange(isExpanded)
                }
                // A parent that ignores/rejects this change leaves
                // `active` unchanged, so the sync effect above never
                // re-runs and the bar would stay expanded against an
                // `active=false` parent. Give the parent a grace window
                // to adopt (recomposition updates currentActive), then
                // force the bar to the authoritative state — decided from
                // the CURRENT bar value, not the captured one.
                withFrameNanos {}
                withFrameNanos {}
                // Poll for adoption instead of one fixed deadline: exits
                // early when the parent adopts (or the bar settles at the
                // authoritative state), so slow async parents are not
                // force-collapsed and remounted mid-adoption.
                var waitedMs = 0L
                while (waitedMs < ADOPTION_GRACE_MS) {
                    delay(ADOPTION_POLL_MS)
                    waitedMs += ADOPTION_POLL_MS
                    val polledExpanded =
                        searchBarState.currentValue == SearchBarValue.Expanded
                    if (polledExpanded == (currentActive && currentEnabled)) break
                }
                val nowExpanded = searchBarState.currentValue == SearchBarValue.Expanded
                val shouldExpand = currentActive && currentEnabled
                if (nowExpanded != shouldExpand) {
                    try {
                        if (shouldExpand) {
                            searchBarState.animateToExpanded()
                        } else {
                            // Clear only this bar's focus first: collapsing
                            // returns focus to its collapsed input, whose
                            // focus-driven expansion would otherwise undo the
                            // collapse. freeFocus() only releases a captured
                            // focus, so it is a no-op for an actively focused
                            // input; each input's own FocusManager handles
                            // clearing its window without stealing focus from
                            // an unrelated input.
                            currentClearBarFocus()
                            searchBarState.animateToCollapsed()
                        }
                    } catch (t: CancellationException) {
                        // A sibling animation (the sync effect above) won
                        // the race and cancelled ours — not this collector's
                        // cancellation unless its job is actually inactive.
                        if (!currentCoroutineContext().isActive) throw t
                    }
                }
            }
        }
    }
    return searchBarState
}

/**
 * Trailing slot for the expanding/docked search bars: the clear (×)
 * affordance while a query is present (tapping forwards
 * `onQueryChange("")`), followed by the caller's trailing glyph when one
 * is supplied. This is the searchable-select ("autoselect") surface of
 * the design system — there is no separate autocomplete component.
 */
@Composable
private fun SearchBarTrailing(
    hasQuery: Boolean,
    onClear: () -> Unit,
    enabled: Boolean,
    showClearButton: Boolean,
    clearContentDescription: String?,
    trailingIcon: Icons?,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // Visible-but-disabled while disabled, like SearchField: the
        // × must not vanish (collapsing the trailing slot) under a
        // form freeze; ClearFieldButton itself honours enabled.
        if (showClearButton && hasQuery) {
            ClearFieldButton(
                contentDescription = clearContentDescription,
                enabled = enabled,
            ) { onClear() }
        }
        trailingIcon?.let { glyph ->
            Icon(icon = glyph, contentDescription = null)
        }
    }
}

/** Tracks focus in the window/composition that owns one search input field. */
private class SearchFieldFocusHandle {
    var focused: Boolean = false
    var clearFocus: () -> Unit = {}
}

@Composable
private fun SearchBarInputField(
    textFieldState: TextFieldState,
    searchBarState: SearchBarState,
    enabled: Boolean,
    placeholder: String?,
    leadingIcon: Icons?,
    trailingIcon: (@Composable () -> Unit)?,
    onSearch: (String) -> Unit,
    focusRequester: FocusRequester,
    focusHandle: SearchFieldFocusHandle,
) {
    val focusManager = LocalFocusManager.current
    DisposableEffect(focusHandle, focusManager) {
        focusHandle.clearFocus = { focusManager.clearFocus(force = true) }
        onDispose {
            focusHandle.focused = false
            focusHandle.clearFocus = {}
        }
    }
    SearchBarDefaults.InputField(
        textFieldState = textFieldState,
        searchBarState = searchBarState,
        modifier = Modifier
            .fieldInputSemantics(label = null, placeholder = placeholder)
            .onFocusChanged { focusHandle.focused = it.isFocused }
            .focusRequester(focusRequester),
        onSearch = onSearch,
        enabled = enabled,
        placeholder = placeholder?.let { text -> { Text(text = text, role = null) } },
        leadingIcon = leadingIcon?.let { glyph ->
            { Icon(icon = glyph, contentDescription = null) }
        },
        trailingIcon = trailingIcon,
    )
}

/**
 * Expanding search bar (full-screen search UI in [content] while active).
 * Owns no query state — UDF: the caller/ViewModel holds the query.
 * Internally state-based (`SearchBarState` + expanded full-screen bar);
 * the external `active`/`onActiveChange` contract is preserved by
 * syncing the two (expand/collapse animations run inside Material3).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    active: Boolean,
    onActiveChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: String? = null,
    leadingIcon: Icons? = null,
    trailingIcon: Icons? = null,
    // Clear (×) before [trailingIcon] while the query is non-empty.
    showClearButton: Boolean = true,
    clearContentDescription: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val searchFocusRequester = remember { FocusRequester() }
    val collapsedFieldFocus = remember { SearchFieldFocusHandle() }
    val expandedFieldFocus = remember { SearchFieldFocusHandle() }
    val searchBarState = rememberSyncedSearchBarState(
        active,
        onActiveChange,
        enabled,
        searchFocusRequester,
        clearBarFocus = {
            if (collapsedFieldFocus.focused) collapsedFieldFocus.clearFocus()
            if (expandedFieldFocus.focused) expandedFieldFocus.clearFocus()
        },
    )
    val textState = rememberSyncedTextFieldState(query, onQueryChange)
    val hasQuery = textState.text.isNotEmpty()
    val trailingContent: (@Composable () -> Unit)? = if (trailingIcon == null &&
        !(showClearButton && hasQuery)
    ) {
        null
    } else {
        {
            SearchBarTrailing(
                hasQuery = hasQuery,
                onClear = { textState.clearInternalText() },
                enabled = enabled,
                showClearButton = showClearButton,
                clearContentDescription = clearContentDescription,
                trailingIcon = trailingIcon,
            )
        }
    }
    val collapsedInputField: @Composable () -> Unit = {
        SearchBarInputField(
            textFieldState = textState,
            searchBarState = searchBarState,
            enabled = enabled,
            placeholder = placeholder,
            leadingIcon = leadingIcon,
            trailingIcon = trailingContent,
            onSearch = onSearch,
            focusRequester = searchFocusRequester,
            focusHandle = collapsedFieldFocus,
        )
    }
    val expandedInputField: @Composable () -> Unit = {
        SearchBarInputField(
            textFieldState = textState,
            searchBarState = searchBarState,
            enabled = enabled,
            placeholder = placeholder,
            leadingIcon = leadingIcon,
            trailingIcon = trailingContent,
            onSearch = onSearch,
            focusRequester = searchFocusRequester,
            focusHandle = expandedFieldFocus,
        )
    }
    // Breeze searchbar: pill (9999px) on surface-2 — pinned here.
    MaterialSearchBar(
        state = searchBarState,
        modifier = modifier,
        shape = ShapeToken.FULL.resolve(),
        colors = SearchBarDefaults.colors(containerColor = Theme.statusColors.surface3),
        inputField = collapsedInputField,
    )
    if (searchBarState.currentValue == SearchBarValue.Expanded ||
        searchBarState.targetValue == SearchBarValue.Expanded
    ) {
        // The caller's modifier (testTag, width, padding…) belongs to the
        // collapsed bar only: applying it to BOTH surfaces duplicated
        // testTags (probed: 2 tagged nodes after expand) and constrained
        // the full-screen surface with collapsed-bar intent.
        ExpandedFullScreenSearchBar(
            state = searchBarState,
            modifier = Modifier,
            collapsedShape = ShapeToken.FULL.resolve(),
            colors = SearchBarDefaults.colors(containerColor = Theme.statusColors.surface3),
            inputField = expandedInputField,
        ) {
            content()
        }
    }
}

/** Docked (inline-results) search bar, state-based like [SearchBar]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DockedSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    active: Boolean,
    onActiveChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: String? = null,
    leadingIcon: Icons? = null,
    trailingIcon: Icons? = null,
    // Clear (×) before [trailingIcon] while the query is non-empty.
    showClearButton: Boolean = true,
    clearContentDescription: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val searchFocusRequester = remember { FocusRequester() }
    val collapsedFieldFocus = remember { SearchFieldFocusHandle() }
    val expandedFieldFocus = remember { SearchFieldFocusHandle() }
    val searchBarState = rememberSyncedSearchBarState(
        active,
        onActiveChange,
        enabled,
        searchFocusRequester,
        clearBarFocus = {
            if (collapsedFieldFocus.focused) collapsedFieldFocus.clearFocus()
            if (expandedFieldFocus.focused) expandedFieldFocus.clearFocus()
        },
    )
    val textState = rememberSyncedTextFieldState(query, onQueryChange)
    val hasQuery = textState.text.isNotEmpty()
    val trailingContent: (@Composable () -> Unit)? = if (trailingIcon == null &&
        !(showClearButton && hasQuery)
    ) {
        null
    } else {
        {
            SearchBarTrailing(
                hasQuery = hasQuery,
                onClear = { textState.clearInternalText() },
                enabled = enabled,
                showClearButton = showClearButton,
                clearContentDescription = clearContentDescription,
                trailingIcon = trailingIcon,
            )
        }
    }
    val collapsedInputField: @Composable () -> Unit = {
        SearchBarInputField(
            textFieldState = textState,
            searchBarState = searchBarState,
            enabled = enabled,
            placeholder = placeholder,
            leadingIcon = leadingIcon,
            trailingIcon = trailingContent,
            onSearch = onSearch,
            focusRequester = searchFocusRequester,
            focusHandle = collapsedFieldFocus,
        )
    }
    val expandedInputField: @Composable () -> Unit = {
        SearchBarInputField(
            textFieldState = textState,
            searchBarState = searchBarState,
            enabled = enabled,
            placeholder = placeholder,
            leadingIcon = leadingIcon,
            trailingIcon = trailingContent,
            onSearch = onSearch,
            focusRequester = searchFocusRequester,
            focusHandle = expandedFieldFocus,
        )
    }
    MaterialSearchBar(
        state = searchBarState,
        modifier = modifier,
        shape = ShapeToken.FULL.resolve(),
        colors = SearchBarDefaults.colors(containerColor = Theme.statusColors.surface3),
        inputField = collapsedInputField,
    )
    if (searchBarState.currentValue == SearchBarValue.Expanded ||
        searchBarState.targetValue == SearchBarValue.Expanded
    ) {
        // Caller modifier stays on the collapsed bar only (see SearchBar).
        ExpandedDockedSearchBar(
            state = searchBarState,
            modifier = Modifier,
            shape = ShapeToken.FULL.resolve(),
            colors = SearchBarDefaults.colors(containerColor = Theme.statusColors.surface3),
            inputField = expandedInputField,
        ) {
            content()
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SearchBarPreview() {
    Theme {
        var query by remember { mutableStateOf("") }
        var active by remember { mutableStateOf(false) }
        androidx.compose.foundation.layout.Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Theme.spacing.md),
        ) {
            SearchBar(
                query = query,
                onQueryChange = { query = it },
                onSearch = {},
                active = active,
                onActiveChange = { active = it },
                placeholder = "Search photos",
                leadingIcon = Icons.Search,
            ) {
                Text(
                    text = "No results",
                    modifier = Modifier.padding(Theme.spacing.md),
                )
            }
        }
    }
}
