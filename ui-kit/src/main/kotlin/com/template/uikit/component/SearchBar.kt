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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DockedSearchBar as MaterialDockedSearchBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SearchBar as MaterialSearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme

/**
 * Breeze inline search pill (the stitch Surveys/Guidelines filter field):
 * full pill on the idle surface-3 fill, lifting to surface-2 with a 1.5dp
 * primary outline on focus (120ms), search glyph leading, clear button
 * trailing while a query is present. Owns no query state (UDF).
 */
@Composable
fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    focusRequester: FocusRequester? = null,
    clearContentDescription: String? = null,
    testTag: String? = null,
) {
    var isFocused by remember { mutableStateOf(false) }
    val colors = Theme.colors
    val container by animateColorAsState(
        targetValue = if (isFocused) colors.surfaceVariant else Theme.statusColors.surface3,
        animationSpec = tween(Theme.motion.stateChangeMs),
        label = "search_pill_bg",
    )
    val border by animateColorAsState(
        targetValue = if (isFocused) colors.primary else Color.Transparent,
        animationSpec = tween(Theme.motion.stateChangeMs),
        label = "search_pill_border",
    )
    var chain = modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 48.dp)
    if (testTag != null) chain = chain.testTag(testTag)
    Surface(
        shape = CircleShape,
        color = container,
        border = BorderStroke(1.5.dp, border),
        modifier = chain,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = if (query.isNotEmpty()) 4.dp else 16.dp),
        ) {
            Icon(
                icon = Icons.Search,
                contentDescription = null,
                tint = IconTint.ON_SURFACE_VARIANT,
                modifier = Modifier.size(20.dp),
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp, top = 12.dp, bottom = 12.dp),
            ) {
                if (query.isEmpty() && !placeholder.isNullOrEmpty()) {
                    Text(
                        text = placeholder,
                        role = TextRole.BODY_MEDIUM,
                        color = TextColor.ON_SURFACE_VARIANT,
                        maxLines = 1,
                    )
                }
                var fieldModifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { isFocused = it.isFocused }
                if (focusRequester != null) fieldModifier = fieldModifier.focusRequester(focusRequester)
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = Theme.typography.bodyMedium.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    modifier = fieldModifier,
                )
            }
            if (query.isNotEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clickable { onQueryChange("") },
                ) {
                    Icon(
                        icon = Icons.Close,
                        contentDescription = clearContentDescription,
                        tint = IconTint.ON_SURFACE_VARIANT,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

/**
 * Expanding search bar (full-screen search UI in [content] while active).
 * Owns no query state — UDF: the caller/ViewModel holds the query.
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
    placeholder: String? = null,
    leadingIcon: Icons? = null,
    trailingIcon: Icons? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Breeze searchbar: pill (9999px) on surface-2 — pinned here.
    MaterialSearchBar(
        query = query,
        onQueryChange = onQueryChange,
        onSearch = onSearch,
        active = active,
        onActiveChange = onActiveChange,
        modifier = modifier,
        shape = CircleShape,
        colors = SearchBarDefaults.colors(containerColor = Theme.statusColors.surface3),
        placeholder = placeholder?.let { text -> { Text(text = text, role = null) } },
        leadingIcon = leadingIcon?.let { glyph ->
            { Icon(icon = glyph, contentDescription = null) }
        },
        trailingIcon = trailingIcon?.let { glyph ->
            { Icon(icon = glyph, contentDescription = null) }
        },
        content = content,
    )
}

/** Docked (inline-results) search bar. Material3 1.5 also requires active state here. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DockedSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    active: Boolean,
    onActiveChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    leadingIcon: Icons? = null,
    trailingIcon: Icons? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    MaterialDockedSearchBar(
        query = query,
        onQueryChange = onQueryChange,
        onSearch = onSearch,
        active = active,
        onActiveChange = onActiveChange,
        modifier = modifier,
        shape = CircleShape,
        colors = SearchBarDefaults.colors(containerColor = Theme.statusColors.surface3),
        placeholder = placeholder?.let { text -> { Text(text = text, role = null) } },
        leadingIcon = leadingIcon?.let { glyph ->
            { Icon(icon = glyph, contentDescription = null) }
        },
        trailingIcon = trailingIcon?.let { glyph ->
            { Icon(icon = glyph, contentDescription = null) }
        },
        content = content,
    )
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
