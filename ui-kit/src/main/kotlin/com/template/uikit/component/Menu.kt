package com.template.uikit.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.CheckableDropdownMenuItem
import androidx.compose.material3.DropdownMenu as MaterialDropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu as MaterialExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme

/**
 * Menu row descriptor. [checked] != null renders a checkable row
 * (checked state shown with the Material check glyph slot).
 */
data class MenuItemData(
    val label: String,
    val icon: Icons? = null,
    val enabled: Boolean = true,
    val checked: Boolean? = null,
)

/** Anchored dropdown menu; caller owns [expanded] and dismissal. */
@Composable
fun DropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    items: List<MenuItemData>,
    onItemClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    MaterialDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        containerColor = Theme.colors.surface,
    ) {
        items.forEachIndexed { index, item ->
            val leadingIcon: (@Composable () -> Unit)? = item.icon?.let { glyph ->
                { Icon(icon = glyph, contentDescription = null) }
            }
            if (item.checked != null) {
                CheckableDropdownMenuItem(
                    checked = item.checked,
                    onCheckedChange = { onItemClick(index) },
                    text = { Text(text = item.label, role = TextRole.BODY_MEDIUM) },
                    modifier = Modifier,
                    leadingIcon = leadingIcon,
                    enabled = item.enabled,
                    shapes = MenuDefaults.itemShape(index, items.size),
                )
            } else {
                DropdownMenuItem(
                    text = { Text(text = item.label, role = TextRole.BODY_MEDIUM) },
                    onClick = { onItemClick(index) },
                    modifier = Modifier,
                    leadingIcon = leadingIcon,
                    enabled = item.enabled,
                )
            }
        }
    }
}

/**
 * Exposed (text-field anchored) single-choice list dropdown — the stitch
 * form's standardised-classification picker. Owns its expanded state;
 * [selectedIndex] = -1 shows an empty field. Field chrome is the shared
 * Breeze [FieldShell] (idle surface-2, primary outline while expanded);
 * the selected row sets in primary with a trailing check, per spec.
 *
 * Clear (×): while a valid option is selected (and the field is enabled),
 * a close glyph sits before the chevron; tapping it forwards
 * `onSelect(-1)` and collapses — handlers MUST treat -1 as "no selection"
 * (e.g. `options.getOrNull(index)`) rather than indexing directly.
 * [clearLabel] is its localised accessible name.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExposedDropdownMenu(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    enabled: Boolean = true,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    clearLabel: String? = null,
    showClearButton: Boolean = false,
    testTag: String? = null,
) {
    // Saveable so an open menu survives rotation like the media dialogs.
    var expanded by rememberSaveable { mutableStateOf(false) }
    // Disabling must not leave an interactive menu floating over a field
    // the caller just froze (e.g. save in flight): collapse on disable —
    // the anchor's own enabled=false does not dismiss an open popup.
    LaunchedEffect(enabled) {
        if (!enabled) expanded = false
    }
    val colors = Theme.colors
    val spacing = Theme.spacing
    // Hoisted above the dropdown box (like TextField): the synced anchor
    // state must not live inside the box's subcomposed anchor content,
    // whose slot group can be recreated when the menu expands/collapses.
    // External selectedIndex changes flow in through the synced adapter.
    val anchorValue = options.getOrNull(selectedIndex) ?: ""
    val anchorState = rememberSyncedTextFieldState(anchorValue) {}
    Column(modifier = modifier) {
        if (label != null) {
            Text(
                text = label,
                role = TextRole.LABEL_MEDIUM,
                color = if (enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                modifier = Modifier.padding(bottom = spacing.xs),
            )
        }
        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = it },
            modifier = Modifier.fillMaxWidth(),
        ) {
            var chain = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled)
            if (testTag != null) chain = chain.testTag(testTag)
            FieldShell(
                modifier = chain,
                active = expanded && enabled,
                isError = isError,
                enabled = enabled,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = spacing.lg, end = spacing.xs),
                ) {
                    Box(
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = spacing.fieldHeight)
                            .padding(vertical = spacing.md),
                    ) {
                        if (anchorState.text.isEmpty() && !placeholder.isNullOrEmpty()) {
                            Text(
                                text = placeholder,
                                role = TextRole.BODY_MEDIUM,
                                color = TextColor.INK3,
                                maxLines = 1,
                            )
                        }
                        BasicTextField(
                            state = anchorState,
                            enabled = enabled,
                            readOnly = true,
                            lineLimits = TextFieldLineLimits.SingleLine,
                            textStyle = Theme.typography.bodyMedium.copy(
                                color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
                            ),
                            cursorBrush = SolidColor(colors.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .fieldInputSemantics(label, placeholder),
                        )
                    }
                    if (showClearButton && enabled && selectedIndex in options.indices) {
                        ClearFieldButton(
                            contentDescription = clearLabel,
                            enabled = enabled,
                        ) {
                            onSelect(-1)
                            expanded = false
                        }
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .defaultMinSize(minWidth = spacing.tileSm, minHeight = spacing.fieldHeight),
                    ) {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                    }
                }
            }
            MaterialExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = colors.surface,
            ) {
                options.forEachIndexed { index, option ->
                    val selected = index == selectedIndex
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = option,
                                role = TextRole.BODY_MEDIUM,
                                color = if (selected) {
                                    TextColor.PRIMARY
                                } else {
                                    TextColor.ON_SURFACE
                                },
                            )
                        },
                        trailingIcon = if (selected) {
                            {
                                Icon(
                                    icon = Icons.Check,
                                    contentDescription = null,
                                    tint = IconTint.PRIMARY,
                                    modifier = Modifier.size(spacing.iconSm),
                                )
                            }
                        } else {
                            null
                        },
                        onClick = {
                            onSelect(index)
                            expanded = false
                        },
                    )
                }
            }
        }
        if (supportingText != null) {
            Text(
                text = supportingText,
                role = TextRole.BODY_SMALL,
                color = if (isError) TextColor.ERROR else TextColor.ON_SURFACE_VARIANT,
                modifier = Modifier.padding(top = spacing.xs),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun MenuPreview() {
    Theme {
        var expanded by remember { mutableStateOf(true) }
        var coffee by remember { mutableStateOf(1) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Theme.spacing.md),
        ) {
            ExposedDropdownMenu(
                options = listOf("Espresso", "Latte", "Cold brew"),
                selectedIndex = coffee,
                onSelect = { coffee = it },
                label = "Coffee",
            )
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                items = listOf(
                    MenuItemData("Edit", icon = Icons.Edit),
                    MenuItemData("Share", icon = Icons.Send),
                    MenuItemData("Delete", icon = Icons.Delete, checked = false),
                ),
                onItemClick = { expanded = false },
            )
        }
    }
}
