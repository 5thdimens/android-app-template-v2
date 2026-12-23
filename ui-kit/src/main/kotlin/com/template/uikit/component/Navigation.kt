package com.template.uikit.component

import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DismissibleNavigationDrawer
import androidx.compose.material3.DrawerState as MaterialDrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem as MaterialNavigationDrawerItem
import androidx.compose.material3.NavigationRail as MaterialNavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.rememberDrawerState as MaterialRememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme
import kotlinx.coroutines.launch

/** Navigation destination descriptor (icon token + localised label + optional badge). */
data class NavItem(
    val icon: Icons,
    val label: String,
    val badgeText: String? = null,
    val badgeDot: Boolean = false,
    /** Filled glyph shown while selected (stitch tab bar swaps outline→filled). */
    val selectedIcon: Icons? = null,
    /** Per-destination disabled state (combined with the bar-wide `enabled`). */
    val enabled: Boolean = true,
)

@Composable
private fun NavIcon(item: NavItem, selected: Boolean = false) {
    val glyph = if (selected) item.selectedIcon ?: item.icon else item.icon
    if (item.badgeText != null || item.badgeDot) {
        BadgedBox(badgeText = item.badgeText) {
            Icon(icon = glyph, contentDescription = null)
        }
    } else {
        Icon(icon = glyph, contentDescription = null)
    }
}

/**
 * Breeze bottom tab bar (stitch `FieldSyncBottomNavBar` spec, written
 * fresh): white surface with a line-2 hairline on top, evenly spread
 * items, a primary-soft pill behind the selected 22dp glyph
 * (on-primary-container tint), label-medium labels (ink when selected,
 * ink-2 when not). Caller owns the back stack.
 */
@Composable
fun NavigationBar(
    items: List<NavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** Bar-wide freeze (e.g. while a save/delete is in flight on this tab). */
    enabled: Boolean = true,
) {
    val colors = Theme.colors
    val spacing = Theme.spacing
    Surface(color = colors.surface, modifier = modifier.fillMaxWidth()) {
        Column {
            Divider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(vertical = spacing.sm),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEachIndexed { index, item ->
                    val selected = index == selectedIndex
                    val itemEnabled = enabled && item.enabled
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(spacing.xs),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = spacing.fieldHeight)
                            // Ripple clip follows the Breeze radius scale
                            // (sm = 10dp) instead of an off-scale 12dp.
                            .clip(Theme.shapes.small)
                            // Tab semantics parity with Material's
                            // NavigationBarItem: role + selected state are
                            // announced, disabled items drop out entirely.
                            .selectable(
                                selected = selected,
                                enabled = itemEnabled,
                                role = Role.Tab,
                            ) { onSelect(index) }
                            .padding(vertical = spacing.xs),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (selected && itemEnabled) {
                                        colors.primaryContainer
                                    } else {
                                        Color.Transparent
                                    },
                                )
                                .padding(horizontal = spacing.lg, vertical = spacing.xs),
                        ) {
                            // Icon descriptions stay null (the NavIcon
                            // pattern): the visible label Text below already
                            // names the tab, and selectable merges descendants
                            // — a label-bearing icon would be announced twice.
                            if (item.badgeText != null || item.badgeDot) {
                                BadgedBox(badgeText = item.badgeText) {
                                    Icon(
                                        icon = if (selected) {
                                            item.selectedIcon ?: item.icon
                                        } else {
                                            item.icon
                                        },
                                        contentDescription = null,
                                        tint = when {
                                            !itemEnabled -> IconTint.ON_SURFACE_VARIANT
                                            selected -> IconTint.ON_PRIMARY_CONTAINER
                                            else -> IconTint.ON_SURFACE_VARIANT
                                        },
                                        modifier = Modifier.size(spacing.iconNav),
                                    )
                                }
                            } else {
                                Icon(
                                    icon = if (selected) {
                                        item.selectedIcon ?: item.icon
                                    } else {
                                        item.icon
                                    },
                                    contentDescription = null,
                                    tint = when {
                                        !itemEnabled -> IconTint.ON_SURFACE_VARIANT
                                        selected -> IconTint.ON_PRIMARY_CONTAINER
                                        else -> IconTint.ON_SURFACE_VARIANT
                                    },
                                    modifier = Modifier.size(spacing.iconNav),
                                )
                            }
                        }
                        Text(
                            text = item.label,
                            role = TextRole.LABEL_MEDIUM,
                            color = if (selected && itemEnabled) {
                                TextColor.ON_SURFACE
                            } else {
                                TextColor.ON_SURFACE_VARIANT
                            },
                        )
                    }
                }
            }
        }
    }
}

/** Material navigation rail (side, tablet/desktop widths). Same Breeze item colours as [NavigationBar]. */
@Composable
fun NavigationRail(
    items: List<NavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    header: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = Theme.colors
    MaterialNavigationRail(
        modifier = modifier,
        containerColor = colors.surface,
        header = header,
    ) {
        items.forEachIndexed { index, item ->
            NavigationRailItem(
                selected = index == selectedIndex,
                onClick = { onSelect(index) },
                enabled = item.enabled,
                icon = { NavIcon(item, selected = index == selectedIndex) },
                label = { Text(text = item.label, role = null) },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = colors.onPrimaryContainer,
                    selectedTextColor = colors.onSurface,
                    indicatorColor = colors.primaryContainer,
                    unselectedIconColor = colors.onSurfaceVariant,
                    unselectedTextColor = colors.onSurfaceVariant,
                ),
            )
        }
    }
}

/** Ui-kit-owned drawer state (wraps Material `MaterialDrawerState`). */
class DrawerState internal constructor(
    internal val delegate: MaterialDrawerState,
    private val scope: kotlinx.coroutines.CoroutineScope,
) {
    val isOpen: Boolean get() = delegate.isOpen
    val isClosed: Boolean get() = delegate.isClosed

    suspend fun open() = delegate.open()
    suspend fun close() = delegate.close()

    fun openAsync() {
        scope.launch { delegate.open() }
    }

    fun closeAsync() {
        scope.launch { delegate.close() }
    }
}

@Composable
fun rememberDrawerState(initiallyOpen: Boolean = false): DrawerState {
    val scope = rememberCoroutineScope()
    val delegate = MaterialRememberDrawerState(
        initialValue = if (initiallyOpen) DrawerValue.Open else DrawerValue.Closed,
    )
    return remember(delegate, scope) { DrawerState(delegate, scope) }
}

enum class DrawerVariant { MODAL, DISMISSIBLE, PERMANENT }

/**
 * Navigation drawer host. MODAL/DISMISSIBLE need [state] from
 * [rememberDrawerState] (null = internal default instance);
 * PERMANENT always shows the drawer pane.
 */
@Composable
fun NavigationDrawer(
    variant: DrawerVariant,
    drawerContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    state: DrawerState? = null,
    content: @Composable () -> Unit = {},
) {
    val effectiveState = state ?: rememberDrawerState()
    when (variant) {
        DrawerVariant.MODAL -> ModalNavigationDrawer(
            drawerState = effectiveState.delegate,
            modifier = modifier,
            drawerContent = drawerContent,
            content = content,
        )

        DrawerVariant.DISMISSIBLE -> DismissibleNavigationDrawer(
            drawerState = effectiveState.delegate,
            modifier = modifier,
            drawerContent = drawerContent,
            content = content,
        )

        DrawerVariant.PERMANENT -> PermanentNavigationDrawer(
            modifier = modifier,
            drawerContent = drawerContent,
            content = content,
        )
    }
}

/** Single drawer row. */
@Composable
fun NavigationDrawerItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: Icons? = null,
    badgeText: String? = null,
    badgeDot: Boolean = false,
) {
    // Material3 1.5's state-based drawer item dropped `enabled`; the
    // wrapper owns it via a guarded click + disabled() semantics.
    MaterialNavigationDrawerItem(
        label = { Text(text = label, role = null) },
        selected = selected,
        onClick = { if (enabled) onClick() },
        modifier = if (enabled) {
            modifier
        } else {
            modifier.semantics { disabled() }
        },
        icon = icon?.let { glyph -> { Icon(icon = glyph, contentDescription = null) } },
        badge = if (badgeText != null || badgeDot) {
            { Badge(text = badgeText) }
        } else {
            null
        },
    )
}

data class TabItem(
    val label: String,
    val icon: Icons? = null,
    val enabled: Boolean = true,
)

enum class TabsVariant { PRIMARY, SECONDARY, SCROLLABLE_PRIMARY, SCROLLABLE_SECONDARY }

/** Tab row + tabs. Icon tabs (when any item has an icon) use leading-icon layout. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Tabs(
    tabs: List<TabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    variant: TabsVariant = TabsVariant.PRIMARY,
) {
    // Material TabRow indexes tabs[selectedTabIndex] for the indicator
    // and crashes out-of-range: clamp at the wrapper seam (empty tabs
    // keep the literal 0 the foundation tolerates).
    val safeSelected = if (tabs.isEmpty()) 0 else selectedIndex.coerceIn(tabs.indices)
    val tabContent: @Composable () -> Unit = {
        tabs.forEachIndexed { index, item ->
            Tab(
                selected = index == safeSelected,
                onClick = { onSelect(index) },
                enabled = item.enabled,
                text = { Text(text = item.label, role = null) },
                icon = item.icon?.let { glyph ->
                    { Icon(icon = glyph, contentDescription = null) }
                },
            )
        }
    }
    when (variant) {
        TabsVariant.PRIMARY -> PrimaryTabRow(
            selectedTabIndex = safeSelected,
            modifier = modifier,
        ) { tabContent() }

        TabsVariant.SECONDARY -> SecondaryTabRow(
            selectedTabIndex = safeSelected,
            modifier = modifier,
        ) { tabContent() }

        TabsVariant.SCROLLABLE_PRIMARY -> PrimaryScrollableTabRow(
            selectedTabIndex = safeSelected,
            modifier = modifier,
        ) { tabContent() }

        TabsVariant.SCROLLABLE_SECONDARY -> SecondaryScrollableTabRow(
            selectedTabIndex = safeSelected,
            modifier = modifier,
        ) { tabContent() }
    }
}

/** Window-width layout tier chosen by [AdaptiveNavigation]. */
enum class NavigationLayout { BAR, RAIL, DRAWER }

/**
 * Adaptive navigation suite: bottom [NavigationBar] on compact widths
 * (<600dp), [NavigationRail] on medium (600–840dp), permanent
 * [NavigationDrawer] on expanded widths (>=840dp) — Material window-size
 * class breakpoints. [content] fills the remaining space in every tier.
 *
 * Root-level only: it requires bounded constraints (it fills the offered
 * size); placing it inside an unbounded parent (lazy list item, scroll
 * column without height) selects the drawer tier against infinite width
 * and content measures unbounded.
 */
@Composable
fun AdaptiveNavigation(
    items: List<NavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        when {
            maxWidth < 600.dp -> Column(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f)) { content() }
                NavigationBar(items = items, selectedIndex = selectedIndex, onSelect = onSelect)
            }
            maxWidth < 840.dp -> Row(modifier = Modifier.fillMaxSize()) {
                NavigationRail(items = items, selectedIndex = selectedIndex, onSelect = onSelect)
                Box(modifier = Modifier.weight(1f)) { content() }
            }
            else -> NavigationDrawer(
                variant = DrawerVariant.PERMANENT,
                drawerContent = {
                    items.forEachIndexed { index, item ->
                        NavigationDrawerItem(
                            label = item.label,
                            selected = index == selectedIndex,
                            onClick = { onSelect(index) },
                            icon = if (index == selectedIndex) {
                                item.selectedIcon ?: item.icon
                            } else {
                                item.icon
                            },
                            badgeText = item.badgeText,
                            badgeDot = item.badgeDot,
                            enabled = item.enabled,
                        )
                    }
                },
            ) {
                content()
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun NavigationPreview() {
    Theme {
        var selected by remember { mutableIntStateOf(0) }
        val items = listOf(
            NavItem(Icons.Home, "Home"),
            NavItem(Icons.Search, "Search", badgeDot = true),
            NavItem(Icons.Person, "Profile", badgeText = "2"),
        )
        androidx.compose.foundation.layout.Column(
            modifier = Modifier.padding(Theme.spacing.md),
        ) {
            Tabs(
                tabs = items.map { TabItem(it.label, it.icon) },
                selectedIndex = selected,
                onSelect = { selected = it },
            )
            NavigationBar(items = items, selectedIndex = selected, onSelect = { selected = it })
        }
    }
}
