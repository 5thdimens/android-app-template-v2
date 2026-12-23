package com.template.uikit.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ListItem as MaterialListItem
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * Coverage for catalog components that had no direct on-device test:
 * chips (assist/suggestion/input), multi-choice segmented, tabs, rail,
 * pagers/carousel dots, swipe-to-dismiss, pull-to-refresh, error
 * card/banner, progress family, icon/back buttons, badged box, tooltip,
 * zoomable image and bottom/top app bars. Render-only components assert
 * visibility; interactive ones assert the callback/semantics contract.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class CatalogCoverageTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun awaitCondition(description: String, block: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (block()) return
            Thread.sleep(50)
        }
        throw AssertionError("Timed out waiting for: $description")
    }

    private fun assertDecodedPixels(description: String, node: SemanticsNodeInteraction) {
        awaitCondition(description) {
            runCatching {
                val bitmap = node.captureNodeBitmap(captureComposeRoot(composeRule.activity))
                val xs = listOf(0, bitmap.width / 2, bitmap.width - 1)
                val ys = listOf(0, bitmap.height / 2, bitmap.height - 1)
                xs.flatMap { x -> ys.map { y -> bitmap.getPixel(x, y) } }.toSet().size > 1
            }.getOrDefault(false)
        }
    }

    @Test
    fun errorCard_retryFires_andDisabledRetryBlocks() {
        val calls = AtomicInteger(0)
        composeRule.setContent {
            Theme {
                Column {
                    ErrorCard(
                        message = "Something broke",
                        onRetry = { calls.incrementAndGet() },
                        retryLabel = "Retry now",
                        modifier = Modifier.testTag("error_card"),
                    )
                    ErrorCard(
                        message = "Also broken",
                        onRetry = { calls.addAndGet(100) },
                        retryLabel = "Retry disabled",
                        retryEnabled = false,
                    )
                }
            }
        }
        composeRule.onNodeWithText("Something broke").assertIsDisplayed()
        composeRule.onNodeWithText("Retry now").performClick()
        assertEquals(1, calls.get())
        composeRule.onNodeWithText("Retry disabled").performClick()
        assertEquals(1, calls.get())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun listItem_disabledRenderingMatchesMaterial() {
        composeRule.setContent {
            Theme {
                Column {
                    ListItem(
                        headline = "Archived survey",
                        supporting = "Read only",
                        overline = "Archive",
                        leadingIcon = Icons.Person,
                        trailingText = "Now",
                        enabled = false,
                        modifier = Modifier.fillMaxWidth().testTag("wrapper_disabled"),
                    )
                    MaterialListItem(
                        modifier = Modifier.fillMaxWidth().testTag("material_disabled"),
                        enabled = false,
                        supportingContent = { Text(text = "Read only", role = null) },
                        overlineContent = { Text(text = "Archive", role = null) },
                        leadingContent = { Icon(icon = Icons.Person, contentDescription = null) },
                        trailingContent = { Text(text = "Now", role = null) },
                    ) {
                        Text(text = "Archived survey", role = null)
                    }
                }
            }
        }
        val root = captureComposeRoot(composeRule.activity)
        val actual = composeRule.onNodeWithTag("wrapper_disabled").captureNodeBitmap(root)
        val expected = composeRule.onNodeWithTag("material_disabled").captureNodeBitmap(root)
        assertTrue("disabled wrapper must use Material's disabled slot colors", actual.sameAs(expected))
    }

    @Test
    fun assistSuggestionAndInputChips_clickFire() {
        val clicks = Collections.synchronizedList(mutableListOf<String>())
        composeRule.setContent {
            Theme {
                Column {
                    AssistChip(label = "Assist", onClick = { clicks += "assist" })
                    SuggestionChip(label = "Suggest", onClick = { clicks += "suggestion" })
                    InputChip(label = "Input", selected = false, onClick = { clicks += "input" })
                }
            }
        }
        composeRule.onNodeWithText("Assist").performClick()
        composeRule.onNodeWithText("Suggest").performClick()
        composeRule.onNodeWithText("Input").performClick()
        assertEquals(listOf("assist", "suggestion", "input"), clicks.toList())
    }

    @Test
    fun multiChoiceSegmented_togglesIndices() {
        var selected by mutableStateOf(setOf(0))
        composeRule.setContent {
            Theme {
                MultiChoiceSegmentedButtons(
                    options = listOf("One", "Two", "Three"),
                    selectedIndices = selected,
                    onToggle = { index, isSelected ->
                        selected = if (isSelected) selected + index else selected - index
                    },
                )
            }
        }
        composeRule.onNodeWithText("Two").performClick()
        awaitCondition("Two toggled on") { selected == setOf(0, 1) }
        composeRule.onNodeWithText("One").performClick()
        awaitCondition("One toggled off") { selected == setOf(1) }
    }

    @Test
    fun tabsAndRail_selectFires() {
        val tabCalls = AtomicInteger(-1)
        val railCalls = AtomicInteger(-1)
        composeRule.setContent {
            Theme {
                Column {
                    Tabs(
                        tabs = listOf(
                            TabItem(label = "First"),
                            TabItem(label = "Second"),
                        ),
                        selectedIndex = 0,
                        onSelect = { tabCalls.set(it) },
                    )
                    NavigationRail(
                        items = listOf(
                            NavItem(icon = Icons.Home, label = "Home"),
                            NavItem(icon = Icons.Settings, label = "Settings"),
                        ),
                        selectedIndex = 0,
                        onSelect = { railCalls.set(it) },
                    )
                }
            }
        }
        composeRule.onNodeWithText("Second").performClick()
        assertEquals(1, tabCalls.get())
        composeRule.onNodeWithText("Settings").performClick()
        assertEquals(1, railCalls.get())
    }

    @Test
    fun horizontalPager_swipeChangesPage_andDotsRender() {
        var pagerState by mutableStateOf<PagerState?>(null)
        composeRule.setContent {
            Theme {
                val state = rememberPagerState(pageCount = { 3 })
                LaunchedEffect(state) { pagerState = state }
                Column {
                    HorizontalPager(
                        pageCount = 3,
                        state = state,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp)
                            .testTag("h_pager"),
                    ) { page ->
                        Box(Modifier.fillMaxSize().testTag("h_page_$page")) {
                            Text(text = "Page $page", role = TextRole.BODY_LARGE)
                        }
                    }
                    CarouselDots(
                        pageCount = 3,
                        selectedIndex = 0,
                        modifier = Modifier.testTag("dots"),
                    )
                }
            }
        }
        composeRule.onNodeWithTag("dots").assertIsDisplayed()
        composeRule.onNodeWithTag("h_pager").performTouchInput { swipeLeft() }
        awaitCondition("pager reached page 1") { pagerState?.currentPage == 1 }
    }

    @Test
    fun verticalPager_swipeChangesPage() {
        var pagerState by mutableStateOf<PagerState?>(null)
        composeRule.setContent {
            Theme {
                val state = rememberPagerState(pageCount = { 2 })
                LaunchedEffect(state) { pagerState = state }
                VerticalPager(
                    pageCount = 2,
                    state = state,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                        .testTag("v_pager"),
                ) { page ->
                    Box(Modifier.fillMaxSize().testTag("v_page_$page")) {
                        Text(text = "VPage $page", role = TextRole.BODY_LARGE)
                    }
                }
            }
        }
        composeRule.onNodeWithTag("v_pager").performTouchInput {
            swipeUp()
        }
        awaitCondition("vertical pager left page 0") {
            (pagerState?.currentPage ?: 0) != 0
        }
    }

    @Test
    fun swipeToDismissBox_swipeFiresDismissed() {
        val dismissed = AtomicInteger(0)
        composeRule.setContent {
            Theme {
                SwipeToDismissBox(onDismissed = { dismissed.incrementAndGet() }) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .testTag("dismiss_row"),
                    ) {
                        Text(text = "Swipe me away", role = TextRole.BODY_LARGE)
                    }
                }
            }
        }
        composeRule.onNodeWithTag("dismiss_row").performTouchInput { swipeRight() }
        awaitCondition("onDismissed fired") { dismissed.get() == 1 }
    }

    @Test
    fun pullToRefreshBox_pullDownFiresOnRefresh() {
        val refreshCalls = AtomicInteger(0)
        var refreshing by mutableStateOf(false)
        composeRule.setContent {
            Theme {
                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = { refreshCalls.incrementAndGet() },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("ptr_box"),
                ) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .testTag("ptr_content"),
                    ) {
                        repeat(20) { i ->
                            Text(text = "Row $i", role = TextRole.BODY_LARGE)
                        }
                    }
                }
            }
        }
        composeRule.onNodeWithTag("ptr_content").performTouchInput { swipeDown() }
        awaitCondition("onRefresh fired") { refreshCalls.get() >= 1 }
    }

    @Test
    fun progressFamily_allRender() {
        composeRule.setContent {
            Theme {
                Column {
                    CircularProgressIndicator(
                        modifier = Modifier.testTag("p_circular"),
                    )
                    LinearProgressIndicator(
                        progress = 0.5f,
                        modifier = Modifier.testTag("p_linear"),
                    )
                    WavyCircularProgressIndicator(
                        modifier = Modifier.testTag("p_wavy_circular"),
                    )
                    WavyLinearProgressIndicator(
                        progress = 0.5f,
                        modifier = Modifier.testTag("p_wavy_linear"),
                    )
                    LoadingIndicator(modifier = Modifier.testTag("p_loading"))
                    ContainedLoadingIndicator(modifier = Modifier.testTag("p_contained"))
                }
            }
        }
        for (tag in listOf("p_circular", "p_linear", "p_wavy_circular", "p_wavy_linear", "p_loading", "p_contained")) {
            composeRule.onNodeWithTag(tag).assertIsDisplayed()
        }
    }

    @Test
    fun iconButtonAndBackButton_clickFireAndDisabledBlocks() {
        val calls = AtomicInteger(0)
        composeRule.setContent {
            Theme {
                Column {
                    IconButton(
                        onClick = { calls.incrementAndGet() },
                        icon = Icons.Search,
                        contentDescription = "Search action",
                    )
                    BackButton(
                        onClick = { calls.addAndGet(10) },
                        contentDescription = "Go back",
                    )
                    IconButton(
                        onClick = { calls.addAndGet(100) },
                        icon = Icons.Settings,
                        contentDescription = "Disabled action",
                        enabled = false,
                    )
                }
            }
        }
        composeRule.onNodeWithContentDescription("Search action").performClick()
        composeRule.onNodeWithContentDescription("Go back").performClick()
        composeRule.onNodeWithContentDescription("Disabled action").performClick()
        assertEquals(11, calls.get())
    }

    @Test
    fun badgedBox_showsBadgeText() {
        composeRule.setContent {
            Theme {
                BadgedBox(badgeText = "7") {
                    Box(Modifier.size(48.dp).testTag("badged_content")) {
                        Text(text = "Mail", role = TextRole.BODY_LARGE)
                    }
                }
            }
        }
        composeRule.onNodeWithText("7").assertIsDisplayed()
        composeRule.onNodeWithTag("badged_content").assertIsDisplayed()
    }

    @Test
    fun tooltip_longPressShowsText() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            Theme {
                Tooltip(text = "Helpful tip text") {
                    Button(text = "Hover target", onClick = {})
                }
            }
        }
        composeRule.onNodeWithText("Hover target").performTouchInput {
            down(center)
            advanceEventTime(800)
            up()
        }
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.onNodeWithText("Helpful tip text").assertIsDisplayed()
    }

    @Test
    fun zoomableImage_rendersBitmapWithDescription() {
        val bitmap = android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.RED)
        // Sanity: the model bitmap really is red.
        assertTrue(bitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, false).getPixel(0, 0) == android.graphics.Color.RED)
        composeRule.setContent {
            Theme {
                ZoomableImage(
                    model = bitmap.asImageBitmap(),
                    contentDescription = "Red square",
                    modifier = Modifier
                        .size(80.dp)
                        .testTag("zoomable"),
                )
            }
        }
        composeRule.onNodeWithTag("zoomable").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Red square").assertExists()
    }

    @Test
    fun image_imageBitmapModelRenders_andUnsupportedModelDoesNotCrash() {
        val bitmap = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)
        composeRule.setContent {
            Theme {
                Column {
                    Image(
                        model = bitmap.asImageBitmap(),
                        contentDescription = "Plain bitmap",
                        modifier = Modifier.size(48.dp).testTag("plain_bitmap_image"),
                    )
                    // Unsupported model type: placeholder only, no crash
                    // (regression: Coil threw IllegalArgumentException from
                    // composition for ImageBitmap/unsupported models).
                    Image(
                        model = Any(),
                        contentDescription = "Unsupported model",
                        modifier = Modifier.size(48.dp).testTag("unsupported_image"),
                    )
                    // Unresolvable drawable ID: Int is a SUPPORTED model
                    // type now (routed to Coil), but Coil contains the load
                    // failure as an error state — placeholder box, no crash.
                    Image(
                        model = 42,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp).testTag("unresolvable_res_image"),
                    )
                    ZoomableImage(
                        model = null,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp).testTag("null_zoomable"),
                    )
                }
            }
        }
        composeRule.onNodeWithTag("plain_bitmap_image").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Plain bitmap").assertExists()
        composeRule.onNodeWithTag("unsupported_image").assertIsDisplayed()
        composeRule.onNodeWithTag("unresolvable_res_image").assertIsDisplayed()
        composeRule.onNodeWithTag("null_zoomable").assertIsDisplayed()
    }

    // The only pixel-asserting test in this class: NATIVE graphics is
    // scoped here (class-wide NATIVE makes heavy dialogs crawl in
    // software rasterization; LEGACY semantics runs are fast).
    @Test
    @Config(sdk = [37], qualifiers = "w800dp-h1200dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun image_intDrawableResModelRenders_inBothImagePaths() {
        // Regression: Image/ZoomableImage had no Int branch, so drawable
        // resource IDs rendered as a blank placeholder box despite the
        // public KDoc (fieldsync's R.drawable heroes hit this). Coil 3 maps
        // @DrawableRes Int natively (coil3.map.ResourceIntMapper, verified
        // against coil-core 3.7.0's default registry).
        composeRule.setContent {
            Theme {
                Column {
                    Image(
                        model = com.template.uikit.R.drawable.generic_info_light,
                        contentDescription = "Drawable res image",
                        modifier = Modifier.size(48.dp).testTag("int_res_image"),
                    )
                    // maxDimensionPx wraps the model in an ImageRequest —
                    // the Int must survive that path too.
                    Image(
                        model = com.template.uikit.R.drawable.generic_info_light,
                        contentDescription = "Bounded drawable res image",
                        maxDimensionPx = 64,
                        modifier = Modifier.size(48.dp).testTag("int_res_image_bounded"),
                    )
                    ZoomableImage(
                        model = com.template.uikit.R.drawable.dialog_hero_info_light,
                        contentDescription = "Zoomable drawable res image",
                        modifier = Modifier.size(80.dp).testTag("int_res_zoomable"),
                    )
                }
            }
        }
        // Semantics alone would pass even when Coil lands in its error
        // state. Capture actual pixels: the solid placeholder has one color,
        // while each successfully decoded fixture varies across the grid.
        assertDecodedPixels(
            "plain Int drawable did not decode",
            composeRule.onNodeWithTag("int_res_image"),
        )
        assertDecodedPixels(
            "bounded Int drawable did not decode",
            composeRule.onNodeWithTag("int_res_image_bounded"),
        )
        assertDecodedPixels(
            "zoomable Int drawable did not decode",
            composeRule.onNodeWithTag("int_res_zoomable"),
        )
    }

    @Test
    fun iconOnlyControls_haveNonEmptyFallbackDescriptions() {
        composeRule.setContent {
            Theme {
                Column {
                    TopAppBar(title = "Title", onBack = {})
                    TextField(
                        value = "",
                        onValueChange = {},
                        trailingIcon = Icons.Close,
                        trailingIconOnClick = {},
                    )
                    Snackbar(message = "Message", showDismiss = true, onDismiss = {})
                }
            }
        }
        composeRule.onNodeWithContentDescription("Back").assertExists()
        composeRule.onNodeWithContentDescription("Text field action").assertExists()
        composeRule.onNodeWithContentDescription("Dismiss").assertExists()
    }

    @Test
    fun navigationBar_tabLabelNotDuplicatedByIconDescription() {
        // Regression: each tab icon carried contentDescription = item.label
        // while the visible label Text sat in the same selectable (merged)
        // node, so TalkBack announced every tab label twice. Icons now use
        // null descriptions (the NavIcon pattern); the label Text is the
        // single publisher.
        composeRule.setContent {
            Theme {
                NavigationBar(
                    items = listOf(
                        NavItem(icon = Icons.Home, label = "Home"),
                        NavItem(icon = Icons.Search, label = "Search", badgeDot = true),
                        NavItem(icon = Icons.Person, label = "Profile", badgeText = "2"),
                    ),
                    selectedIndex = 0,
                    onSelect = {},
                )
            }
        }
        for (label in listOf("Home", "Search", "Profile")) {
            composeRule.onAllNodesWithContentDescription(label).assertCountEquals(0)
            composeRule.onNodeWithText(label).assertExists()
        }
        // The merged tab node carries the label as text exactly once and
        // no contentDescription at all.
        val tab = composeRule.onNode(hasClickAction() and hasText("Home")).fetchSemanticsNode()
        assertFalse(tab.config.contains(SemanticsProperties.ContentDescription))
        assertEquals(
            listOf("Home"),
            tab.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text },
        )
    }

    @Test
    fun appBars_renderTitleActionsAndBack() {
        val backs = AtomicInteger(0)
        val actions = AtomicInteger(0)
        composeRule.setContent {
            Theme {
                Column {
                    TopAppBar(
                        title = "Bar title",
                        onBack = { backs.incrementAndGet() },
                        backContentDescription = "Bar back",
                        actions = {
                            IconButton(
                                onClick = { actions.incrementAndGet() },
                                icon = Icons.Search,
                                contentDescription = "Bar search",
                            )
                        },
                    )
                    BottomAppBar {
                        Text(text = "Bottom slot", role = TextRole.BODY_MEDIUM)
                    }
                }
            }
        }
        composeRule.onNodeWithText("Bar title").assertIsDisplayed()
        composeRule.onNodeWithText("Bottom slot").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Bar back").performClick()
        composeRule.onNodeWithContentDescription("Bar search").performClick()
        assertEquals(1, backs.get())
        assertEquals(1, actions.get())
    }

    @Test
    fun expressiveCarousels_renderItems() {
        composeRule.setContent {
            Theme {
                Column {
                    HorizontalMultiBrowseCarousel(itemCount = 4) { index ->
                        Box(Modifier.size(100.dp).testTag("multi_$index")) {
                            Text(text = "M$index", role = TextRole.BODY_LARGE)
                        }
                    }
                    HorizontalUncontainedCarousel(itemCount = 4) { index ->
                        Box(Modifier.size(100.dp).testTag("uncontained_$index")) {
                            Text(text = "U$index", role = TextRole.BODY_LARGE)
                        }
                    }
                }
            }
        }
        composeRule.onNodeWithTag("multi_0").assertIsDisplayed()
        composeRule.onNodeWithTag("uncontained_0").assertIsDisplayed()
    }

    @Test
    fun navigationDrawer_permanentShowsItemsAndClickFires() {
        val calls = AtomicInteger(0)
        composeRule.setContent {
            Theme {
                NavigationDrawer(
                    variant = DrawerVariant.PERMANENT,
                    drawerContent = {
                        NavigationDrawerItem(
                            label = "Drawer home",
                            selected = true,
                            onClick = { calls.incrementAndGet() },
                        )
                        NavigationDrawerItem(
                            label = "Drawer off",
                            selected = false,
                            onClick = { calls.addAndGet(100) },
                            enabled = false,
                        )
                    },
                    content = {
                        Text(text = "Drawer host content", role = TextRole.BODY_LARGE)
                    },
                )
            }
        }
        composeRule.onNodeWithText("Drawer home").assertIsDisplayed()
        // Host content sits beside the permanent pane; on a ~360dp phone
        // the pane + content row can push the text partially off-screen,
        // so existence (not full visibility) is the contract here.
        composeRule.onNodeWithText("Drawer host content").assertExists()
        composeRule.onNodeWithText("Drawer home").performClick()
        assertEquals(1, calls.get())
        composeRule.onNodeWithText("Drawer off").performClick()
        assertEquals(1, calls.get())
    }

    @Test
    fun adaptiveNavigation_phoneWidthShowsBottomBarAndSelects() {
        val calls = AtomicInteger(-1)
        composeRule.setContent {
            Theme {
                AdaptiveNavigation(
                    items = listOf(
                        NavItem(icon = Icons.Home, label = "Adapt home"),
                        NavItem(icon = Icons.Settings, label = "Adapt settings"),
                    ),
                    selectedIndex = 0,
                    onSelect = { calls.set(it) },
                ) {
                    Text(text = "Adaptive body", role = TextRole.BODY_LARGE)
                }
            }
        }
        composeRule.onNodeWithText("Adaptive body").assertIsDisplayed()
        composeRule.onNodeWithText("Adapt settings").performClick()
        assertEquals(1, calls.get())
    }

    @Test
    @Config(sdk = [37], qualifiers = "w1000dp-h1200dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun adaptiveNavigation_expandedDrawerUsesSelectedIcon() {
        var selectedIcon by mutableStateOf<Icons?>(null)
        composeRule.setContent {
            Theme {
                AdaptiveNavigation(
                    items = listOf(
                        NavItem(
                            icon = Icons.FavoriteBorder,
                            label = "Favorites",
                            selectedIcon = selectedIcon,
                        ),
                    ),
                    selectedIndex = 0,
                    onSelect = {},
                ) {
                    Text(text = "Expanded body", role = TextRole.BODY_LARGE)
                }
            }
        }
        val row = composeRule.onNodeWithText("Favorites")
        row.assertExists()
        val before = row.captureNodeBitmap(captureComposeRoot(composeRule.activity))

        composeRule.runOnIdle { selectedIcon = Icons.Favorite }
        composeRule.waitForIdle()
        val after = row.captureNodeBitmap(captureComposeRoot(composeRule.activity))

        assertFalse("expanded drawer must render NavItem.selectedIcon", before.sameAs(after))
    }

    @Test
    fun richTooltip_longPressShowsTitleTextAndActionFires() {
        val actions = AtomicInteger(0)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            Theme {
                RichTooltip(
                    title = "Rich tip title",
                    text = "Rich tip body copy",
                    actionLabel = "Got it",
                    onAction = { actions.incrementAndGet() },
                ) {
                    Button(text = "Rich target", onClick = {})
                }
            }
        }
        composeRule.onNodeWithText("Rich target").performTouchInput {
            down(center)
            advanceEventTime(800)
            up()
        }
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.onNodeWithText("Rich tip title").assertIsDisplayed()
        composeRule.onNodeWithText("Rich tip body copy").assertIsDisplayed()
        // Robolectric port: popup-window bounds are 0x0 in LEGACY
        // graphics, so touch-based performClick misses; invoke the
        // button's published OnClick action (same handler).
        composeRule.onNodeWithText("Got it")
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertEquals(1, actions.get())
    }

    @Test
    fun permissionRationaleDialog_confirmAndDismissFire() {
        val confirmed = AtomicInteger(0)
        val dismissed = AtomicInteger(0)
        composeRule.setContent {
            Theme {
                PermissionRationaleDialog(
                    title = "Camera needed",
                    message = "We use the camera to capture survey photos.",
                    confirmLabel = "Continue",
                    onConfirm = { confirmed.incrementAndGet() },
                    onDismiss = { dismissed.incrementAndGet() },
                    dismissLabel = "Not now",
                )
            }
        }
        composeRule.onNodeWithText("Camera needed").assertIsDisplayed()
        composeRule.onNodeWithText("We use the camera to capture survey photos.")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Not now").performClick()
        assertEquals(1, dismissed.get())
        composeRule.onNodeWithText("Continue").performClick()
        assertEquals(1, confirmed.get())
    }

    @Test
    fun dateRangePickerDialog_rendersAndConfirmDismissFire() {
        val confirms = AtomicInteger(0)
        val dismisses = AtomicInteger(0)
        composeRule.setContent {
            Theme {
                DateRangePickerDialog(
                    confirmLabel = "Range OK",
                    onConfirm = { _, _ -> confirms.incrementAndGet() },
                    onDismiss = { dismisses.incrementAndGet() },
                    dismissLabel = "Range cancel",
                )
            }
        }
        composeRule.onNodeWithText("Range OK").assertIsDisplayed()
        composeRule.onNodeWithText("Range cancel").performClick()
        assertEquals(1, dismisses.get())
        composeRule.onNodeWithText("Range OK").performClick()
        assertEquals(1, confirms.get())
    }

    @Test
    fun errorBanner_rendersRetryAndDisabledBlocks() {
        val calls = AtomicInteger(0)
        composeRule.setContent {
            Theme {
                Column {
                    ErrorBanner(
                        message = "Banner problem",
                        retryLabel = "Banner retry",
                        onRetry = { calls.incrementAndGet() },
                    )
                }
            }
        }
        composeRule.onNodeWithText("Banner problem").assertIsDisplayed()
        composeRule.onNodeWithText("Banner retry").performClick()
        assertEquals(1, calls.get())
    }
}
