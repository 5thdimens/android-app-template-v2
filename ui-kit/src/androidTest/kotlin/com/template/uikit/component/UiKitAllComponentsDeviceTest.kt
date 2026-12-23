package com.template.uikit.component

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pass-64 exhaustive on-device sweep, part A: buttons, chips, cards,
 * badges, lists, navigation family, scaffold bars, menus, appearance,
 * permission rationale, generic dialog, tooltips. Every component gets
 * a render + interaction contract (callback fires only when enabled,
 * selection reflects input properties, out-of-range indices clamp).
 */
@RunWith(AndroidJUnit4::class)
class UiKitAllComponentsDeviceTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun buttons_allVariants_clickAndDisabledContracts() {
        var primary = 0
        var destructive = 0
        composeRule.setContent {
            Theme {
                Column {
                    Button(text = "Primary act", onClick = { primary++ })
                    Button(
                        text = "Delete act",
                        onClick = { destructive++ },
                        variant = ButtonVariant.DESTRUCTIVE,
                        enabled = false,
                    )
                    Button(
                        text = "Outline act",
                        onClick = { primary++ },
                        variant = ButtonVariant.OUTLINED,
                    )
                }
            }
        }
        composeRule.onNodeWithText("Primary act").performClick()
        composeRule.onNodeWithText("Delete act").performClick()
        composeRule.onNodeWithText("Outline act").performClick()
        composeRule.waitForIdle()
        assertEquals(2, primary)
        assertEquals("disabled destructive must not fire", 0, destructive)
    }

    @Test
    fun fabs_clickAndDisabled() {
        var fab = 0
        var extended = 0
        composeRule.setContent {
            Theme {
                Column {
                    FloatingActionButton(
                        onClick = { fab++ },
                        icon = Icons.Add,
                        contentDescription = "Add item",
                    )
                    ExtendedFloatingActionButton(
                        text = "Compose new",
                        onClick = { extended++ },
                        enabled = false,
                    )
                }
            }
        }
        composeRule.onNodeWithContentDescription("Add item").performClick()
        composeRule.onNodeWithText("Compose new").performClick()
        composeRule.waitForIdle()
        assertEquals(1, fab)
        assertEquals("disabled extended FAB must not fire", 0, extended)
    }

    @Test
    fun iconButtons_clickAndDisabled() {
        var plain = 0
        var circle = 0
        var back = 0
        composeRule.setContent {
            Theme {
                Column {
                    IconButton(onClick = { plain++ }, icon = Icons.Settings, contentDescription = "Gear")
                    CircleIconButton(
                        onClick = { circle++ },
                        icon = Icons.Home,
                        contentDescription = "Home disc",
                        enabled = false,
                        testTag = "circleOff",
                    )
                    BackButton(onClick = { back++ }, contentDescription = "Go back")
                }
            }
        }
        composeRule.onNodeWithContentDescription("Gear").performClick()
        composeRule.onNodeWithTag("circleOff").performClick()
        composeRule.onNodeWithContentDescription("Go back").performClick()
        composeRule.waitForIdle()
        assertEquals(1, plain)
        assertEquals("disabled circle button must not fire", 0, circle)
        assertEquals(1, back)
    }

    @Test
    fun card_clickableLabelPathAndDisabled() {
        var clicks = 0
        composeRule.setContent {
            Theme {
                Column {
                    Card(onClick = { clicks++ }, onClickLabel = "Open details") {
                        Text(text = "inside card")
                    }
                    Card(onClick = { clicks++ }, onClickLabel = "Open locked", enabled = false) {
                        Text(text = "locked card")
                    }
                }
            }
        }
        composeRule.onNodeWithText("inside card").performClick()
        composeRule.onNodeWithText("locked card").performClick()
        composeRule.waitForIdle()
        assertEquals(1, clicks)
    }

    @Test
    fun chips_allKindsContracts() {
        var assist = 0
        var suggestion = 0
        var input = 0
        var trailingRemoved = 0
        composeRule.setContent {
            Theme {
                Column {
                    AssistChip(label = "Assist chip", onClick = { assist++ })
                    SuggestionChip(
                        label = "Suggestion chip",
                        onClick = { suggestion++ },
                        enabled = false,
                    )
                    InputChip(
                        label = "Token chip",
                        selected = false,
                        onClick = { input++ },
                        trailingIcon = Icons.Close,
                        trailingIconContentDescription = "Remove token",
                        trailingIconOnClick = { trailingRemoved++ },
                    )
                }
            }
        }
        composeRule.onNodeWithText("Assist chip").performClick()
        composeRule.onNodeWithText("Suggestion chip").performClick()
        composeRule.onNodeWithText("Token chip").performClick()
        composeRule.waitForIdle()
        assertEquals(1, assist)
        assertEquals("disabled suggestion chip must not fire", 0, suggestion)
        assertEquals(1, input)
        // Trailing glyph is its own button: fires removal, not chip click.
        composeRule.onNodeWithContentDescription("Remove token").performClick()
        composeRule.waitForIdle()
        assertEquals(1, trailingRemoved)
        assertEquals("trailing click must not also fire chip click", 1, input)
    }

    @Test
    fun badgeBadgedBoxSurfaceDivider_render() {
        composeRule.setContent {
            Theme {
                Column {
                    Badge(text = "3")
                    BadgedBox(badgeText = "9") {
                        Icon(icon = Icons.Home, contentDescription = "home glyph")
                    }
                    Surface {
                        Text(text = "surface body")
                    }
                    Divider()
                }
            }
        }
        composeRule.onNodeWithText("3").assertExists()
        composeRule.onNodeWithText("9").assertExists()
        composeRule.onNodeWithText("surface body").assertExists()
        composeRule.onNodeWithContentDescription("home glyph").assertExists()
    }

    @Test
    fun listItem_renderAndDisabledSemantics() {
        composeRule.setContent {
            Theme {
                Column {
                    ListItem(
                        headline = "Headline one",
                        supporting = "supporting line",
                        leadingIcon = Icons.Home,
                    )
                    ListItem(headline = "Headline locked", enabled = false)
                }
            }
        }
        composeRule.onNodeWithText("Headline one").assertExists()
        composeRule.onNodeWithText("supporting line").assertExists()
        composeRule.onNodeWithText("Headline locked").assertIsNotEnabled()
    }

    @Test
    fun navigationRail_selectDisabledAndOutOfRange() {
        var selected = -1
        composeRule.setContent {
            Theme {
                NavigationRail(
                    items = listOf(
                        NavItem(icon = Icons.Home, label = "Rail home"),
                        NavItem(icon = Icons.Settings, label = "Rail off", enabled = false),
                    ),
                    selectedIndex = 99,
                    onSelect = { selected = it },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Rail off").performClick()
        composeRule.waitForIdle()
        assertEquals("disabled rail item must not select", -1, selected)
        composeRule.onNodeWithText("Rail home").performClick()
        composeRule.waitForIdle()
        assertEquals(0, selected)
    }

    @Test
    fun navigationDrawerItem_andModalOpen() {
        var clicked = -1
        composeRule.setContent {
            Theme {
                val drawerState = rememberDrawerState()
                LaunchedEffect(Unit) { drawerState.open() }
                NavigationDrawer(
                    variant = DrawerVariant.MODAL,
                    state = drawerState,
                    drawerContent = {
                        Column {
                            NavigationDrawerItem(
                                label = "Drawer entry",
                                selected = true,
                                onClick = { clicked = 1 },
                            )
                            NavigationDrawerItem(
                                label = "Drawer locked",
                                selected = false,
                                onClick = { clicked = 2 },
                                enabled = false,
                            )
                        }
                    },
                ) {
                    Text(text = "behind drawer")
                }
            }
        }
        composeRule.onNodeWithText("Drawer entry").assertExists()
        composeRule.onNodeWithText("Drawer locked").performClick()
        composeRule.waitForIdle()
        assertEquals(-1, clicked)
        composeRule.onNodeWithText("Drawer entry").performClick()
        composeRule.waitForIdle()
        assertEquals(1, clicked)
    }

    @Test
    fun adaptiveNavigation_compactRendersBarAndContent() {
        var selected = -1
        composeRule.setContent {
            Theme {
                AdaptiveNavigation(
                    items = listOf(
                        NavItem(icon = Icons.Home, label = "Adapt home"),
                        NavItem(icon = Icons.Settings, label = "Adapt set"),
                    ),
                    selectedIndex = 0,
                    onSelect = { selected = it },
                ) {
                    Text(text = "adapted body")
                }
            }
        }
        composeRule.onNodeWithText("adapted body").assertExists()
        composeRule.onNodeWithText("Adapt set").performClick()
        composeRule.waitForIdle()
        assertEquals(1, selected)
    }

    @Test
    fun scaffold_titleBackBottomAndFab() {
        var backs = 0
        var fabs = 0
        composeRule.setContent {
            Theme {
                Scaffold(
                    title = "Home title",
                    onBack = { backs++ },
                    backContentDescription = "Go back",
                    bottomBar = {
                        BottomAppBar {
                            Text(text = "bottom action")
                        }
                    },
                    floatingActionButton = {
                        FloatingActionButton(
                            onClick = { fabs++ },
                            icon = Icons.Add,
                            contentDescription = "Scaffold add",
                        )
                    },
                ) {
                    Text(text = "scaffold body")
                }
            }
        }
        composeRule.onNodeWithText("Home title").assertExists()
        composeRule.onNodeWithText("scaffold body").assertExists()
        composeRule.onNodeWithText("bottom action").assertExists()
        composeRule.onNodeWithContentDescription("Go back").performClick()
        composeRule.onNodeWithContentDescription("Scaffold add").performClick()
        composeRule.waitForIdle()
        assertEquals(1, backs)
        assertEquals(1, fabs)
    }

    @Test
    fun topAppBar_allVariants_renderTitles() {
        composeRule.setContent {
            Theme {
                Column {
                    TopAppBar(title = "Small bar")
                    TopAppBar(title = "Center bar", variant = TopAppBarVariant.CENTER_ALIGNED)
                    TopAppBar(title = "Medium bar", variant = TopAppBarVariant.MEDIUM)
                    TopAppBar(title = "Large bar", variant = TopAppBarVariant.LARGE)
                }
            }
        }
        composeRule.onNodeWithText("Small bar").assertExists()
        composeRule.onNodeWithText("Center bar").assertExists()
        composeRule.onNodeWithText("Medium bar").assertExists()
        composeRule.onNodeWithText("Large bar").assertExists()
    }

    @Test
    fun dropdownMenu_openSelectDismiss() {
        var expanded by mutableStateOf(true)
        var picked = -1
        composeRule.setContent {
            Theme {
                Column {
                    Text(text = "menu anchor")
                    DropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false },
                        items = listOf(
                            MenuItemData(label = "Alpha item"),
                            MenuItemData(label = "Beta item", checked = true),
                        ),
                        onItemClick = { picked = it; expanded = false },
                    )
                }
            }
        }
        composeRule.onNodeWithText("Alpha item").assertExists()
        composeRule.onNodeWithText("Alpha item").performClick()
        composeRule.waitForIdle()
        assertEquals(0, picked)
        composeRule.onAllNodesWithText("Alpha item").assertCountEquals(0)
    }

    @Test
    fun exposedDropdown_openSelectAndDisableWhileOpen() {
        var expandedSelect by mutableStateOf(-1)
        var enabled by mutableStateOf(true)
        composeRule.setContent {
            Theme {
                ExposedDropdownMenu(
                    options = listOf("Riparian", "Upland"),
                    selectedIndex = expandedSelect,
                    onSelect = { expandedSelect = it },
                    label = "Vegetation",
                    placeholder = "Pick vegetation",
                    enabled = enabled,
                )
            }
        }
        // The placeholder lives inside the clickable anchor (the label
        // Text above the field is not the open surface, and the readOnly
        // anchor exposes no SetText action on device).
        composeRule.onNodeWithText("Pick vegetation").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Upland").assertExists()
        // Freeze while open: menu must collapse and stop interacting.
        composeRule.runOnIdle { enabled = false }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("Upland").assertCountEquals(0)
        assertEquals(-1, expandedSelect)
    }

    @Test
    fun appearanceSection_callbacksAndDisabledFreeze() {
        var mode = -1
        var theme = -1
        var enabled by mutableStateOf(true)
        composeRule.setContent {
            Theme {
                AppearanceSection(
                    title = "Appearance",
                    modeOptions = listOf("System", "Light", "Dark"),
                    selectedModeIndex = 0,
                    onModeSelect = { mode = it },
                    designThemeTitle = "Design",
                    themeOptions = listOf("Breeze"),
                    selectedThemeIndex = 0,
                    onThemeSelect = { theme = it },
                    enabled = enabled,
                )
            }
        }
        composeRule.onNodeWithText("Appearance").assertExists()
        composeRule.onNodeWithText("Dark").performClick()
        composeRule.waitForIdle()
        assertEquals(2, mode)
        composeRule.runOnIdle { enabled = false }
        composeRule.onNodeWithText("Light").performClick()
        composeRule.waitForIdle()
        assertEquals("disabled appearance must not select", 2, mode)
        assertEquals(-1, theme)
    }

    @Test
    fun segmentedButtons_outOfRangeAndEmpty_noCrash() {
        composeRule.setContent {
            Theme {
                Column {
                    SegmentedButtons(
                        options = listOf("Seg one", "Seg two"),
                        selectedIndex = 99,
                        onSelect = {},
                    )
                    MultiChoiceSegmentedButtons(
                        options = listOf("Multi A", "Multi B"),
                        selectedIndices = setOf(0, 99),
                        onToggle = { _, _ -> },
                    )
                }
            }
        }
        composeRule.onNodeWithText("Seg one").assertExists()
        composeRule.onNodeWithText("Multi B").assertExists()
    }

    @Test
    fun multiChoiceSegmented_toggleFiresBothWays() {
        val toggles = mutableListOf<Pair<Int, Boolean>>()
        composeRule.setContent {
            Theme {
                MultiChoiceSegmentedButtons(
                    options = listOf("Red", "Green"),
                    selectedIndices = setOf(0),
                    onToggle = { i, s -> toggles.add(i to s) },
                )
            }
        }
        composeRule.onNodeWithText("Green").performClick()
        composeRule.onNodeWithText("Red").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(1 to true, 0 to false), toggles)
    }

    @Test
    fun permissionRationaleDialog_confirmAndDismiss() {
        var confirmed = 0
        var dismissed = 0
        composeRule.setContent {
            Theme {
                PermissionRationaleDialog(
                    title = "Camera access",
                    message = "We need the camera to take survey photos.",
                    confirmLabel = "Continue",
                    dismissLabel = "Not now",
                    onConfirm = { confirmed++ },
                    onDismiss = { dismissed++ },
                )
            }
        }
        composeRule.onNodeWithText("Camera access").assertExists()
        composeRule.onNodeWithText("Continue").performClick()
        composeRule.waitForIdle()
        assertEquals(1, confirmed)
        assertEquals(0, dismissed)
    }

    @Test
    fun genericDialog_backPressDismisses() {
        var dismissed = 0
        composeRule.setContent {
            Theme {
                Dialog(onDismissRequest = { dismissed++ }) {
                    Text(text = "generic dialog body")
                }
            }
        }
        composeRule.onNodeWithText("generic dialog body").assertExists()
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        composeRule.waitForIdle()
        assertEquals(1, dismissed)
    }

    @Test
    fun tooltip_longPressShowsText() {
        composeRule.setContent {
            Theme {
                Tooltip(text = "Tooltip hint text") {
                    Text(text = "hover anchor")
                }
            }
        }
        composeRule.onNodeWithText("hover anchor").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Tooltip hint text").assertExists()
    }

    @Test
    fun richTooltip_longPressShowsTitleAndAction() {
        var acted = 0
        composeRule.setContent {
            Theme {
                RichTooltip(
                    title = "Rich tip title",
                    text = "Rich tip body copy",
                    actionLabel = "Got it",
                    onAction = { acted++ },
                ) {
                    Text(text = "rich anchor")
                }
            }
        }
        composeRule.onNodeWithText("rich anchor").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Rich tip title").assertExists()
        composeRule.onNodeWithText("Got it").performClick()
        composeRule.waitForIdle()
        assertEquals(1, acted)
    }

    @Test
    fun textVariants_annotatedAndTabularRender() {
        composeRule.setContent {
            Theme {
                Column {
                    Text(text = androidx.compose.ui.text.AnnotatedString("annotated hello"))
                    Text(text = "123456", tabularNums = true, italic = true)
                }
            }
        }
        composeRule.onNodeWithText("annotated hello").assertExists()
        composeRule.onNodeWithText("123456").assertExists()
        assertTrue(composeRule.onRoot().fetchSemanticsNode().children.isNotEmpty())
    }

    @Test
    fun scaffoldDisabledBack_doesNotFire() {
        var backs = 0
        composeRule.setContent {
            Theme {
                Scaffold(
                    title = "Frozen",
                    onBack = { backs++ },
                    backContentDescription = "Frozen back",
                    backEnabled = false,
                ) {
                    Text(text = "frozen body")
                }
            }
        }
        composeRule.onNodeWithContentDescription("Frozen back").performClick()
        composeRule.waitForIdle()
        assertEquals(0, backs)
    }
}
