package com.template.uikit.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import com.template.uikit.theme.Theme

/**
 * Shared appearance switcher: colour-scheme mode segmented control
 * (e.g. System/Light/Dark) plus design-theme segmented control. The
 * design system owns the layout; callers own the vocabulary — option
 * labels, indices and selection callbacks travel as plain strings /
 * ints so `:ui-kit` never depends on feature or domain theme enums.
 * Selecting an option is applied immediately by the shell (persisted
 * preference -> root `Theme`), re-rendering the whole tree.
 *
 * [title] is optional because some hosts already show a section
 * header above the surrounding card (Settings), while others render
 * the switcher inline (Sign In).
 */
@Composable
fun AppearanceSection(
    modeOptions: List<String>,
    selectedModeIndex: Int,
    onModeSelect: (Int) -> Unit,
    designThemeTitle: String,
    themeOptions: List<String>,
    selectedThemeIndex: Int,
    onThemeSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    enabled: Boolean = true,
    modeTestTag: String? = null,
    themeTestTag: String? = null,
) {
    val spacing = Theme.spacing
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        if (title != null) {
            Text(text = title, role = TextRole.TITLE_SMALL)
        }
        SegmentedButtons(
            options = modeOptions,
            selectedIndex = selectedModeIndex,
            onSelect = onModeSelect,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .then(if (modeTestTag != null) Modifier.testTag(modeTestTag) else Modifier),
        )
        Text(
            text = designThemeTitle,
            role = TextRole.TITLE_SMALL,
            modifier = Modifier.padding(top = spacing.sm),
        )
        SegmentedButtons(
            options = themeOptions,
            selectedIndex = selectedThemeIndex,
            onSelect = onThemeSelect,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .then(if (themeTestTag != null) Modifier.testTag(themeTestTag) else Modifier),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun AppearancePreview() {
    Theme {
        AppearanceSection(
            title = "Appearance",
            modeOptions = listOf("System", "Light", "Dark"),
            selectedModeIndex = 1,
            onModeSelect = {},
            designThemeTitle = "Design theme",
            themeOptions = listOf("Breeze"),
            selectedThemeIndex = 0,
            onThemeSelect = {},
            modifier = Modifier.padding(Theme.spacing.md),
        )
    }
}
