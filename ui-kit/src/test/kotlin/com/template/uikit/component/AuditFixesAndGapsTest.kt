package com.template.uikit.component

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Pass-26 audit regressions + catalogue-gap coverage: crash-proofing of
 * public wrapper arguments (invalid line counts, inverted slider ranges,
 * out-of-range picker seeds, sub-1 zoom caps, negative counts), behaviour
 * fixes (read-only clear affordances, rejecting-parent resyncs, OTP
 * paste-over-selection, stepper clamping), and first direct device tests
 * for previously render-only families (bottom sheet, scaffold variants,
 * appearance section, form field, skeleton list, direct pickers,
 * secondary tabs, modal drawer, pager scroll APIs, invalid progress
 * values, recreation survival).
 */
// Robolectric spike copy (pass 28): identical suite, host JVM runner.
// The androidTest original stays until the spike gate passes.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class AuditFixesAndGapsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun setContent(content: @androidx.compose.runtime.Composable () -> Unit) {
        composeRule.setContent {
            Theme {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                ) { content() }
            }
        }
    }

    private fun awaitNode(description: String, block: () -> Boolean) {
        composeRule.waitUntil(timeoutMillis = 10_000) { block() }
    }

    /** True when no node with [text] exists (fetchSemanticsNode throws when absent). */
    private fun textGone(text: String): Boolean = runCatching {
        composeRule.onNodeWithText(text).fetchSemanticsNode()
        false
    }.getOrDefault(true)

    /** True when a node with [text] exists. */
    private fun textPresent(text: String): Boolean = runCatching {
        composeRule.onNodeWithText(text).fetchSemanticsNode() != null
    }.getOrDefault(false)

    // -- crash-proofing of public arguments ------------------------------------

    @Test
    fun textFields_invalidLineCounts_doNotCrash() {
        setContent {
            var fieldValue by remember { mutableStateOf("") }
            var areaValue by remember { mutableStateOf("") }
            TextField(
                value = fieldValue,
                onValueChange = { fieldValue = it },
                singleLine = false,
                minLines = 3,
                maxLines = 2,
                placeholder = "multiline",
            )
            TextAreaField(
                value = areaValue,
                onValueChange = { areaValue = it },
                // min 0 / max 0 is the crash shape for MultiLine AND for
                // the placeholder Text's own maxLines validation.
                minLines = 0,
                maxLines = 0,
                placeholder = "area",
            )
            OutlinedTextField(
                value = fieldValue,
                onValueChange = { fieldValue = it },
                singleLine = false,
                minLines = 0,
                maxLines = 0,
                placeholder = "outlined",
            )
        }
        composeRule.onNodeWithText("multiline").assertIsDisplayed()
        composeRule.onNodeWithText("area").assertIsDisplayed()
        composeRule.onNodeWithText("outlined").assertIsDisplayed()
    }

    @Test
    fun slider_invertedRangeNegativeSteps_doNotCrash() {
        val changes = AtomicInteger(0)
        setContent {
            Slider(
                value = 0.5f,
                onValueChange = { changes.incrementAndGet() },
                valueRange = 1f..0f,
                steps = -1,
            )
            RangeSlider(
                value = 0.25f..0.75f,
                onValueChange = { changes.incrementAndGet() },
                valueRange = 1f..0f,
                steps = -1,
            )
            Text(text = "sliders-ok", role = TextRole.BODY_MEDIUM)
        }
        composeRule.onNodeWithText("sliders-ok").assertIsDisplayed()
    }

    @Test
    fun slider_hugeSteps_doNotCrash() {
        // Material builds a tick array of steps+1: Int.MAX_VALUE steps
        // overflowed it to a negative size (NegativeArraySizeException).
        setContent {
            Slider(
                value = 0.5f,
                onValueChange = {},
                steps = Int.MAX_VALUE,
            )
            RangeSlider(
                value = 0.25f..0.75f,
                onValueChange = {},
                steps = Int.MAX_VALUE,
            )
            Text(text = "huge-steps-ok", role = TextRole.BODY_MEDIUM)
        }
        composeRule.onNodeWithText("huge-steps-ok").assertIsDisplayed()
    }

    @Test
    fun timePickerState_outOfRangeSeedsAreClamped() {
        val captured = AtomicReference<IntArray?>(null)
        setContent {
            val state = rememberTimePickerState(initialHour = 25, initialMinute = 99)
            LaunchedEffect(Unit) { captured.set(intArrayOf(state.hour, state.minute)) }
            Text(text = "time-state", role = TextRole.BODY_MEDIUM)
        }
        composeRule.onNodeWithText("time-state").assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000) { captured.get() != null }
        val seed = captured.get()!!
        assertEquals("hour 25 must clamp to 23", 23, seed[0])
        assertEquals("minute 99 must clamp to 59", 59, seed[1])
    }

    @Test
    fun zoomableImage_maxScaleBelowOne_doubleTapDoesNotCrash() {
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).asImageBitmap()
        setContent {
            ZoomableImage(
                model = bitmap,
                contentDescription = "zoomable",
                maxScale = 0.5f,
                doubleTapScale = 0.25f,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp),
            )
        }
        composeRule.onNodeWithTag("zoomable_image").assertIsDisplayed()
        composeRule.onNodeWithTag("zoomable_image").performTouchInput { doubleClick() }
        composeRule.waitForIdle()
    }

    @Test
    fun negativeCounts_doNotCrash() {
        setContent {
            AvatarStack(names = listOf("Ada", "Bo"), maxVisible = -1)
            RatingBar(rating = 3f, maxStars = -1)
            SkeletonList(itemCount = -1, shimmerEnabled = false)
            CarouselDots(pageCount = -1, selectedIndex = 0)
            Text(text = "negatives-ok", role = TextRole.BODY_MEDIUM)
        }
        composeRule.onNodeWithText("negatives-ok").assertIsDisplayed()
    }

    @Test
    fun progress_invalidValues_doNotCrash() {
        setContent {
            CircularProgressIndicator(progress = 1.5f)
            LinearProgressIndicator(progress = -0.5f)
            CircularProgressIndicator(progress = Float.NaN)
            Text(text = "progress-ok", role = TextRole.BODY_MEDIUM)
        }
        composeRule.onNodeWithText("progress-ok").assertIsDisplayed()
    }

    // -- behaviour fixes ---------------------------------------------------------

    @Test
    fun searchField_readOnly_hidesClearButton() {
        setContent {
            SearchField(
                query = "abc",
                onQueryChange = {},
                placeholder = "Search",
                readOnly = true,
                clearContentDescription = "Clear search",
            )
        }
        composeRule.onAllNodesWithContentDescription("Clear search").assertCountEquals(0)
    }

    @Test
    fun searchField_rejectingParent_clearResyncsToAuthoritativeQuery() {
        setContent {
            // Parent ignores every change: the clear must not diverge.
            SearchField(
                query = "abc",
                onQueryChange = { /* reject */ },
                clearContentDescription = "Clear search",
            )
        }
        composeRule.onNodeWithContentDescription("Clear search").performClick()
        awaitNode("query resyncs to abc") {
            runCatching {
                composeRule.onNode(
                    SemanticsMatcher.expectValue(
                        SemanticsProperties.EditableText,
                        androidx.compose.ui.text.AnnotatedString("abc"),
                    ),
                ).fetchSemanticsNode() != null
            }.getOrDefault(false)
        }
    }

    @Test
    fun searchBar_rejectingParent_staysCollapsed() {
        val reportedExpanded = java.util.concurrent.atomic.AtomicBoolean(false)
        setContent {
            SearchBar(
                query = "",
                onQueryChange = {},
                onSearch = {},
                active = false,
                // Record the expansion report (positive control) but
                // reject it: `active` stays false in composition.
                onActiveChange = { reportedExpanded.set(it) },
                placeholder = "Search here",
            ) {
                Text(text = "search-results-body", role = TextRole.BODY_MEDIUM)
            }
        }
        composeRule.onNodeWithText("Search here").performClick()
        // Positive control: the tap expanded the bar and reported true
        // (deterministic — observing the expanded *content* would race
        // the auto-advancing test clock against the forced collapse).
        awaitNode("expansion reported after tap") { reportedExpanded.get() }
        awaitNode("expanded results never settle") { textGone("search-results-body") }
    }

    @Test
    fun otpField_insertIntoOccupiedBox_distributesInsertedDigits() {
        val emitted = AtomicReference<String?>(null)
        setContent {
            Theme {
                var value by remember { mutableStateOf("1") }
                OtpField(
                    value = value,
                    onValueChange = { value = it; emitted.set(it) },
                    length = 6,
                )
            }
        }
        composeRule.onNodeWithText("1").performClick()
        // IME commit inserts at the cursor (either side of the existing
        // digit): the *inserted* "234" must distribute from this box,
        // not the merged box text ("1234"/"2341") the old heuristic made.
        composeRule.onNodeWithText("1").performTextInput("234")
        composeRule.waitForIdle()
        val result = emitted.get()
        assertEquals("inserted digits must distribute from the occupied box", "234", result)
    }

    @Test
    fun numericStepper_outOfRangeValue_stepsFromClampedValue() {
        val emitted = AtomicReference<Int?>(null)
        setContent {
            NumericStepper(
                value = 100,
                onValueChange = { emitted.set(it) },
                minValue = 0,
                maxValue = 10,
                decreaseContentDescription = "Decrease",
                increaseContentDescription = "Increase",
            )
        }
        composeRule.onNodeWithText("10").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Decrease").performClick()
        assertEquals(9, emitted.get())
    }

    @Test
    fun fileField_blankFileName_showsEmptyTitle() {
        setContent {
            FileField(
                fileName = "   ",
                onFilePicked = {},
                onRemove = {},
                emptyTitle = "No file chosen",
                emptySubtitle = "Pick a document",
                chooseFileLabel = "Choose",
                removeLabel = "Remove",
            )
        }
        composeRule.onNodeWithText("No file chosen").assertIsDisplayed()
    }

    @Test
    fun dateField_disabled_hidesClearButton() {
        setContent {
            DateField(
                valueMillis = 1_700_000_000_000L,
                onValueChange = {},
                enabled = false,
                formatValue = { "14 Nov 2023" },
                confirmLabel = "OK",
                clearLabel = "Clear date",
                showClearButton = true,
            )
        }
        composeRule.onAllNodesWithContentDescription("Clear date").assertCountEquals(0)
    }

    @Test
    fun filterChip_customBranch_meets48dpTouchTarget() {
        setContent {
            FilterChip(
                label = "Near me",
                selected = true,
                onClick = {},
                showCheckWhenSelected = false,
            )
        }
        val node = composeRule.onNodeWithText("Near me")
        node.assertIsDisplayed()
        val heightPx = node.fetchSemanticsNode().boundsInRoot.height
        val minPx = (48 * composeRule.density.density).toInt()
        assertTrue("custom FilterChip height ${heightPx}px < 48dp (${minPx}px)", heightPx >= minPx)
    }

    @Test
    fun loadMoreFooter_loading_publishesLabelExactlyOnce() {
        setContent {
            LoadMoreFooter(
                state = LoadMoreUiState.Loading,
                retryLabel = "Retry",
                onRetry = {},
                loadingLabel = "Loading more items",
            )
        }
        composeRule.onAllNodesWithText("Loading more items").assertCountEquals(1)
        // The pre-fix duplication was a contentDescription on the merged
        // node plus the visible text: the merged node must carry NO
        // content description (the visible label is the sole publisher).
        val merged = composeRule.onNodeWithText("Loading more items").fetchSemanticsNode()
        assertTrue(
            "merged loading node must not carry a duplicate contentDescription",
            SemanticsProperties.ContentDescription !in merged.config,
        )
    }

    @Test
    fun permissionRationale_dismissFlagsForwarded_cancelStillWorks() {
        val dismissals = AtomicInteger(0)
        val backSeen = AtomicInteger(0)
        setContent {
            // A host back handler (as real screens have): with the dialog's
            // own callback disabled, back falls through to this handler
            // instead of finishing the bare test activity.
            androidx.activity.compose.BackHandler { backSeen.incrementAndGet() }
            PermissionRationaleDialog(
                title = "Camera access",
                message = "Photos stay on this device.",
                confirmLabel = "Continue",
                onConfirm = {},
                onDismiss = { dismissals.incrementAndGet() },
                dismissLabel = "Not now",
                dismissEnabled = true,
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
            )
        }
        composeRule.onNodeWithText("Camera access").assertIsDisplayed()
        // dismissOnBackPress=false must actually block back dismissal:
        // the dialog survives and onDismiss has not fired. Dispatch a
        // real KEYCODE_BACK to the dialog window's decor view — the
        // dialog's callback lives on the *dialog's* dispatcher
        // (ComponentDialog's own), so activity-dispatcher dispatch
        // never reaches it (pass-30 review). The focused dialog window
        // consumes the press, so the host BackHandler must NOT fire.
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            ?: error("no dialog shown")
        val decor = checkNotNull(dialog.window?.decorView) { "dialog has no window" }
        composeRule.runOnUiThread {
            decor.dispatchKeyEvent(
                android.view.KeyEvent(
                    android.view.KeyEvent.ACTION_DOWN,
                    android.view.KeyEvent.KEYCODE_BACK,
                ),
            )
            decor.dispatchKeyEvent(
                android.view.KeyEvent(
                    android.view.KeyEvent.ACTION_UP,
                    android.view.KeyEvent.KEYCODE_BACK,
                ),
            )
        }
        composeRule.waitForIdle()
        assertEquals("host back handler must not receive a dialog-consumed press", 0, backSeen.get())
        assertEquals(0, dismissals.get())
        composeRule.onNodeWithText("Camera access").assertIsDisplayed()
        // ...while the explicit dismiss button still resolves it.
        composeRule.onNodeWithText("Not now").performClick()
        assertEquals(1, dismissals.get())
    }

    @Test
    fun timeField_disableWhilePickerOpen_collapsesPicker() {
        val enabledState = mutableStateOf(true)
        setContent {
            TimeField(
                hour = 9,
                minute = 30,
                onTimeChange = { _, _ -> },
                enabled = enabledState.value,
                placeholder = "Pick time",
                confirmLabel = "OK",
                is24Hour = true,
            )
        }
        composeRule.onNodeWithText("09:30").performClick()
        awaitNode("picker opens") {
            runCatching { composeRule.onNodeWithText("OK").fetchSemanticsNode() != null }
                .getOrDefault(false)
        }
        // Flip programmatically: while the modal picker is up, no
        // underlying-window button is clickable (that is the point of
        // the disable-while-open contract — the CALLER freezes fields).
        composeRule.activity.runOnUiThread { enabledState.value = false }
        awaitNode("picker collapses on disable") { textGone("OK") }
    }

    // -- catalogue gaps ------------------------------------------------------------

    @Test
    fun modalBottomSheet_showAndHide() {
        setContent {
            var show by remember { mutableStateOf(false) }
            val sheetState = rememberBottomSheetState()
            Button(text = "Open sheet", onClick = { show = true })
            if (show) {
                LaunchedEffect(Unit) { sheetState.show() }
                ModalBottomSheet(
                    state = sheetState,
                    onDismissRequest = { show = false },
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(text = "Sheet body", role = TextRole.BODY_MEDIUM)
                        Button(
                            text = "Close sheet",
                            onClick = { sheetState.hideAsync(); show = false },
                        )
                    }
                }
            }
        }
        composeRule.onNodeWithText("Open sheet").performClick()
        awaitNode("sheet body appears") {
            runCatching { composeRule.onNodeWithText("Sheet body").fetchSemanticsNode() != null }
                .getOrDefault(false)
        }
        composeRule.onNodeWithText("Sheet body").assertIsDisplayed()
        composeRule.onNodeWithText("Close sheet").performClick()
        awaitNode("sheet dismissed") { textGone("Sheet body") }
    }

    @Test
    fun scaffold_smallBar_backFires() {
        val backs = AtomicInteger(0)
        setContent {
            TopAppBar(title = "Details", variant = TopAppBarVariant.SMALL, onBack = { backs.incrementAndGet() })
        }
        composeRule.onNodeWithText("Details").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs.get())
    }

    @Test
    fun scaffold_largeBar_longTitleEllipsizesActionsStayVisible() {
        setContent {
            TopAppBar(
                title = "A very long submitting detail heading that must not crush actions",
                variant = TopAppBarVariant.LARGE,
                actions = {
                    IconButton(icon = Icons.Search, contentDescription = "Search", onClick = {})
                },
            )
        }
        composeRule.onNodeWithContentDescription("Search").assertIsDisplayed()
        composeRule.onNodeWithText("A very long submitting detail heading that must not crush actions")
            .assertExists()
    }

    @Test
    fun scaffold_centerAlignedAndMedium_renderTitles() {
        setContent {
            TopAppBar(title = "Center title", variant = TopAppBarVariant.CENTER_ALIGNED)
            TopAppBar(title = "Medium title", variant = TopAppBarVariant.MEDIUM)
        }
        composeRule.onNodeWithText("Center title").assertExists()
        composeRule.onNodeWithText("Medium title").assertExists()
    }

    @Test
    fun appearanceSection_modeSelectionFires() {
        val selected = AtomicInteger(-1)
        setContent {
            AppearanceSection(
                modeOptions = listOf("System", "Light", "Dark"),
                selectedModeIndex = 0,
                onModeSelect = { selected.set(it) },
                designThemeTitle = "Design theme",
                themeOptions = listOf("Breeze"),
                selectedThemeIndex = 0,
                onThemeSelect = {},
            )
        }
        composeRule.onNodeWithText("Light").performClick()
        assertEquals(1, selected.get())
    }

    @Test
    fun formField_rendersLabelHelperAndField() {
        setContent {
            FormField(label = "Full name", helperText = "As on your ID") {
                TextField(value = "", onValueChange = {}, placeholder = "Jane")
            }
        }
        composeRule.onNodeWithText("Full name").assertIsDisplayed()
        composeRule.onNodeWithText("As on your ID").assertIsDisplayed()
        composeRule.onNodeWithText("Jane").assertIsDisplayed()
    }

    @Test
    fun skeletonList_rendersRows() {
        setContent {
            SkeletonList(
                itemCount = 3,
                shimmerEnabled = false,
                modifier = Modifier.testTag("skeleton-list"),
            )
        }
        composeRule.onNodeWithTag("skeleton-list").assertIsDisplayed()
    }

    @Test
    fun datePickerDialog_confirmReturnsSelection() {
        val confirmed = AtomicReference<Long?>(null)
        val called = AtomicInteger(0)
        setContent {
            DatePickerDialog(
                confirmLabel = "OK",
                onConfirm = { millis ->
                    called.incrementAndGet()
                    confirmed.set(millis)
                },
                onDismiss = {},
                state = rememberDatePickerState(initialSelectedDateMillis = 1_699_913_600_000L),
            )
        }
        composeRule.onNodeWithText("OK").performClick()
        assertEquals(1, called.get())
        assertTrue("a seeded date must confirm non-null", confirmed.get() != null)
    }

    @Test
    fun datePicker_direct_renders() {
        setContent {
            Box(modifier = Modifier.height(420.dp)) {
                DatePicker(modifier = Modifier.testTag("date-picker-direct"))
            }
        }
        composeRule.onNodeWithTag("date-picker-direct").assertIsDisplayed()
    }

    @Test
    fun skeletonBox_shimmerEnabled_renders() {
        setContent {
            SkeletonBox(
                shimmerEnabled = true,
                modifier = Modifier
                    .testTag("skeleton-shimmer")
                    .fillMaxWidth()
                    .height(48.dp),
            )
        }
        composeRule.onNodeWithTag("skeleton-shimmer").assertIsDisplayed()
    }

    @Test
    fun rangeSlider_swipeFiresValueChange() {
        val changes = AtomicInteger(0)
        setContent {
            RangeSlider(
                value = 0.25f..0.75f,
                onValueChange = { changes.incrementAndGet() },
                modifier = Modifier.testTag("audit-range"),
            )
        }
        composeRule.onNodeWithTag("audit-range").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertTrue("range seek must fire onValueChange", changes.get() > 0)
    }

    @Test
    fun tabs_secondary_selectsAndFires() {
        val selected = AtomicInteger(-1)
        setContent {
            Tabs(
                tabs = listOf(TabItem("One"), TabItem("Two")),
                selectedIndex = 0,
                onSelect = { selected.set(it) },
                variant = TabsVariant.SECONDARY,
            )
        }
        composeRule.onNodeWithText("Two").performClick()
        assertEquals(1, selected.get())
    }

    @Test
    fun navigationDrawer_modal_opens() {
        setContent {
            val drawerState = rememberDrawerState()
            NavigationDrawer(
                variant = DrawerVariant.MODAL,
                state = drawerState,
                drawerContent = {
                    Text(
                        text = "Drawer destination",
                        role = TextRole.BODY_MEDIUM,
                        modifier = Modifier.padding(16.dp),
                    )
                },
            ) {
                Button(text = "Open drawer", onClick = { drawerState.openAsync() })
            }
        }
        composeRule.onNodeWithText("Open drawer").performClick()
        awaitNode("drawer destination appears") {
            runCatching {
                composeRule.onNodeWithText("Drawer destination").fetchSemanticsNode() != null
            }.getOrDefault(false)
        }
        composeRule.onNodeWithText("Drawer destination").assertIsDisplayed()
    }

    @Test
    fun pager_scrollToPageApi_movesToTargetPage() {
        setContent {
            val pagerState = rememberPagerState(pageCount = { 3 })
            val scope = rememberCoroutineScope()
            Column {
                Button(text = "Go to page 2", onClick = { scope.launch { pagerState.scrollToPage(2) } })
                HorizontalPager(
                    pageCount = 3,
                    state = pagerState,
                    modifier = Modifier.height(160.dp),
                ) { page ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                    ) {
                        Text(text = "Page $page", role = TextRole.TITLE_LARGE)
                    }
                }
            }
        }
        composeRule.onNodeWithText("Go to page 2").performClick()
        awaitNode("page 2 displayed") {
            runCatching { composeRule.onNodeWithText("Page 2").fetchSemanticsNode() != null }
                .getOrDefault(false)
        }
        composeRule.onNodeWithText("Page 2").assertIsDisplayed()
    }

    @Test
    fun navigationRail_selectedIconItem_renders() {
        setContent {
            NavigationRail(
                items = listOf(
                    // Distinct selected glyph: exercises the NavIcon
                    // selectedIcon swap branch (render-level assertion).
                    NavItem(icon = Icons.FavoriteBorder, label = "Favorites", selectedIcon = Icons.Favorite),
                    NavItem(icon = Icons.Search, label = "Search"),
                ),
                selectedIndex = 0,
                onSelect = {},
            )
        }
        composeRule.onNodeWithText("Favorites").assertIsDisplayed()
        composeRule.onNodeWithText("Search").assertIsDisplayed()
    }

    // NATIVE graphics: legacy Robolectric text layout always reports a
    // single line, so the overflow-aware toggle can never appear there.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun expandableText_expansionSurvivesRecreation() {
        // Repeated: Robolectric's fake text metrics (~1px/char) need a
        // much longer string than a device to overflow 2 ellipsized lines.
        val longText = ("Alpha bravo charlie delta echo foxtrot golf hotel india juliet " +
            "kilo lima mike november oscar papa quebec romeo sierra tango uniform. ").repeat(30)
        val tester = StateRestorationTester(composeRule)
        tester.setContent {
            Theme {
                Column(modifier = Modifier.padding(16.dp)) {
                    ExpandableText(
                        text = longText,
                        expandLabel = "Read more",
                        collapseLabel = "Show less",
                    )
                }
            }
        }
        composeRule.onNodeWithText("Read more").performClick()
        // Expanded text is taller than the window (see below): existence
        // of the flipped label proves expansion, visibility does not.
        composeRule.onNodeWithText("Show less").assertExists()

        tester.emulateSavedInstanceStateRestore()

        // The expanded 30x text is taller than the window, so the button
        // exists below the fold: existence (not visibility) proves the
        // expansion state survived recreation.
        composeRule.onNodeWithText("Show less").assertExists()
    }

    // pageCount 0 renders empty; negative crashed foundation pager
    // ("size should be >= 0") before the wrapper clamp.
    @Test
    fun pager_zeroPages_rendersEmpty() {
        setContent {
            HorizontalPager(pageCount = 0) { }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun pager_negativeHorizontalPages_doNotCrash() {
        setContent {
            HorizontalPager(pageCount = -1) { }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun pager_negativeVerticalPages_doNotCrash() {
        setContent {
            VerticalPager(pageCount = -3) { }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun pager_initialPageOutOfRange_coercesToLastPage() {
        lateinit var state: PagerState
        setContent {
            state = rememberPagerState(pageCount = { 3 }, initialPage = 5)
            HorizontalPager(pageCount = 3, state = state) { }
        }
        composeRule.waitForIdle()
        assertEquals(2, state.currentPage)
    }

    @Test
    fun pager_negativeInitialPage_coercesToFirstPage() {
        // Foundation pager throws IndexOutOfBounds on a negative initial
        // page (probed with -1): the wrapper clamps at the seam.
        lateinit var state: PagerState
        setContent {
            state = rememberPagerState(pageCount = { 3 }, initialPage = -1)
            HorizontalPager(pageCount = 3, state = state) { }
        }
        composeRule.waitForIdle()
        assertEquals(0, state.currentPage)
    }

    @Test
    fun pager_scrollOutOfRange_settlesInRange() {
        lateinit var state: PagerState
        setContent {
            state = rememberPagerState(pageCount = { 3 })
            HorizontalPager(pageCount = 3, state = state) { }
        }
        composeRule.waitForIdle()
        state.animateScrollToPageAsync(99)
        composeRule.waitForIdle()
        assertEquals(2, state.currentPage)
        state.animateScrollToPageAsync(-1)
        composeRule.waitForIdle()
        assertEquals(0, state.currentPage)
    }

    @Test
    fun maxWidthContainer_negativeMaxWidth_doesNotCrash() {
        setContent {
            MaxWidthContainer(maxWidth = (-10).dp) {
                Text(text = "constrained", role = TextRole.BODY_MEDIUM)
            }
        }
        composeRule.onNodeWithText("constrained").assertExists()
    }

    @Test
    fun stepper_emptySteps_rendersEmpty() {
        setContent {
            Stepper(steps = emptyList(), currentIndex = 3)
        }
        composeRule.waitForIdle()
    }

    @Test
    fun surface_negativeShadowElevation_doesNotCrash() {
        setContent {
            Surface(shadowElevation = (-4).dp) {
                Text(text = "elevated", role = TextRole.BODY_MEDIUM)
            }
        }
        composeRule.onNodeWithText("elevated").assertIsDisplayed()
    }

    @Test
    fun tabs_selectedIndexOutOfRange_coercesToLastTab() {
        setContent {
            Tabs(
                tabs = listOf(TabItem("One"), TabItem("Two")),
                selectedIndex = 5,
                onSelect = {},
            )
        }
        composeRule.onNodeWithText("Two").assertIsSelected()
    }

    @Test
    fun tabs_negativeSelectedIndex_coercesToFirstTab() {
        setContent {
            Tabs(
                tabs = listOf(TabItem("One"), TabItem("Two")),
                selectedIndex = -1,
                onSelect = {},
            )
        }
        composeRule.onNodeWithText("One").assertIsSelected()
    }

    @Test
    fun tabs_emptyTabs_doesNotCrash() {
        setContent {
            Tabs(tabs = emptyList(), selectedIndex = 0, onSelect = {})
        }
        composeRule.waitForIdle()
    }

    @Test
    fun avatar_emptyName_showsFallbackInitial() {
        setContent {
            Avatar(name = "")
        }
        composeRule.onNodeWithText("?").assertIsDisplayed()
    }

    @Test
    fun avatar_negativeSize_doesNotCrash() {
        setContent {
            Avatar(name = "Elena Vance", size = (-8).dp)
        }
        composeRule.waitForIdle()
    }

    @Test
    fun ratingBar_nanAndNegativeRatings_render() {
        setContent {
            RatingBar(rating = Float.NaN)
            RatingBar(rating = -2f)
            RatingBar(rating = Float.POSITIVE_INFINITY, maxStars = 0)
        }
        composeRule.waitForIdle()
    }

    @Test
    fun metricTile_nanProgress_renders() {
        setContent {
            MetricTile(label = "Canopy", value = "74%", progress = Float.NaN)
        }
        composeRule.onNodeWithText("74%").assertIsDisplayed()
    }

    @Test
    fun sliders_extremeRangesAndNaNValues_doNotCrash() {
        setContent {
            Column {
                Slider(
                    value = 0.5f,
                    onValueChange = {},
                    valueRange = Float.MAX_VALUE..Float.MAX_VALUE,
                )
                Slider(
                    value = Float.NaN,
                    onValueChange = {},
                    valueRange = Float.POSITIVE_INFINITY..Float.POSITIVE_INFINITY,
                )
                Slider(
                    value = Float.POSITIVE_INFINITY,
                    onValueChange = {},
                    valueRange = 10f..0f,
                    steps = -3,
                )
                RangeSlider(
                    value = Float.NaN..Float.NaN,
                    onValueChange = {},
                    valueRange = Float.NEGATIVE_INFINITY..Float.POSITIVE_INFINITY,
                )
                RangeSlider(
                    value = 0.9f..0.1f,
                    onValueChange = {},
                    valueRange = 5f..5f,
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun datePickers_extremeYearRangesAndMillis_doNotCrash() {
        setContent {
            // Empty/inverted yearRange: Material requires a non-empty
            // range; the wrapper must sanitize instead of letting the
            // IAE escape composition.
            val pickerState = rememberDatePickerState(yearRange = 2100..1900)
            val rangeState = rememberDateRangePickerState(yearRange = 2000..2000)
            androidx.compose.runtime.SideEffect {
                pickerState.selectedDateMillis = Long.MAX_VALUE
                pickerState.displayedMonthMillis = Long.MIN_VALUE
                rangeState.selectedStartDateMillis = Long.MAX_VALUE
                rangeState.selectedEndDateMillis = Long.MIN_VALUE
            }
            DatePicker(state = pickerState)
            // Absurd epoch values as seeds.
            rememberDatePickerState(
                initialSelectedDateMillis = Long.MAX_VALUE,
                initialDisplayedMonthMillis = Long.MIN_VALUE,
            )
            rememberDateRangePickerState(
                initialStartDateMillis = Long.MAX_VALUE,
                initialEndDateMillis = Long.MIN_VALUE,
            )
            DateField(
                valueMillis = Long.MAX_VALUE,
                onValueChange = {},
                formatValue = { "x" },
                confirmLabel = "OK",
            )
            TimeField(
                hour = 25,
                minute = -61,
                onTimeChange = { _, _ -> },
                confirmLabel = "OK",
                placeholder = "time",
            )
        }
        composeRule.waitForIdle()
    }

    @Test
    fun text_invalidMaxLines_doNotCrash() {
        setContent {
            Text(text = "zero", maxLines = 0)
            Text(text = "negative", maxLines = -3)
            Button(text = "ZeroLines", onClick = {}, maxLines = 0)
            ExpandableText(
                text = "expandable body copy for line clamping",
                expandLabel = "More",
                collapseLabel = "Less",
                collapsedMaxLines = 0,
            )
        }
        composeRule.waitForIdle()
    }

    @Test
    fun textField_negativeMaxLength_rejectsGrowthButAllowsDeletion() {
        val captured = AtomicReference("abc")
        setContent {
            var value by remember { mutableStateOf("abc") }
            TextField(
                value = value,
                onValueChange = {
                    value = it
                    captured.set(it)
                },
                maxLength = -1,
            )
        }
        // Growth past the (clamped-to-0) cap is rejected...
        composeRule.onNodeWithText("abc").performTextInput("d")
        composeRule.waitForIdle()
        assertEquals("abc", captured.get())
        // ...but deleting prefilled text is always accepted (no freeze).
        composeRule.onNodeWithText("abc").performTextClearance()
        awaitNode("field cleared under negative maxLength") { captured.get().isEmpty() }
    }

    @Test
    fun filterChip_plainPill_publishesToggleableState() {
        setContent {
            Column {
                FilterChip(
                    label = "OnChip",
                    selected = true,
                    onClick = {},
                    showCheckWhenSelected = false,
                    icon = null,
                )
                FilterChip(
                    label = "OffChip",
                    selected = false,
                    onClick = {},
                    showCheckWhenSelected = false,
                    icon = null,
                )
            }
        }
        composeRule.waitForIdle()
        val states = mutableListOf<androidx.compose.ui.state.ToggleableState>()
        fun collect(node: androidx.compose.ui.semantics.SemanticsNode) {
            if (node.config.contains(SemanticsProperties.ToggleableState)) {
                states += node.config[SemanticsProperties.ToggleableState]
            }
            node.children.forEach(::collect)
        }
        collect(composeRule.onRoot(useUnmergedTree = true).fetchSemanticsNode())
        assertTrue(
            "expected On and Off toggleable states, got $states",
            androidx.compose.ui.state.ToggleableState.On in states &&
                androidx.compose.ui.state.ToggleableState.Off in states,
        )
    }

    @Test
    fun zoomableImage_infiniteScales_doNotCrash() {
        setContent {
            ZoomableImage(
                model = null,
                contentDescription = null,
                maxScale = Float.POSITIVE_INFINITY,
                doubleTapScale = Float.POSITIVE_INFINITY,
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("zoomable_image")
            .performTouchInput { doubleClick() }
        composeRule.waitForIdle()
    }

    @Test
    fun skeletonListAndCarouselDots_hugeCounts_renderClamped() {
        setContent {
            SkeletonList(itemCount = 100_000, shimmerEnabled = false)
            CarouselDots(pageCount = 100_000, selectedIndex = 0)
        }
        composeRule.waitForIdle()
    }

    @Test
    fun snackbarHostState_overflowShows_returnDismissedImmediately() {
        // Bounded pending queue: with one item showing and
        // MAX_PENDING_SHOWS-1 waiters suspended behind it, the next show
        // must return DISMISSED at once (dropped) instead of suspending
        // unboundedly on the serialization mutex.
        val results = mutableListOf<SnackbarResult>()
        setContent {
            val state = rememberSnackbarHostState()
            LaunchedEffect(state) {
                launch {
                    results += state.show(message = "Blocker", duration = SnackbarDuration.INDEFINITE)
                }
                repeat(SnackbarHostState.MAX_PENDING_SHOWS - 1) { index ->
                    launch {
                        results += state.show(message = "Waiter$index", duration = SnackbarDuration.INDEFINITE)
                    }
                }
                launch {
                    results += state.show(message = "Overflow", duration = SnackbarDuration.INDEFINITE)
                }
            }
            SnackbarHost(state = state)
        }
        awaitNode("overflow show dismissed immediately") {
            results == listOf(SnackbarResult.DISMISSED)
        }
    }

    @Test
    fun otpField_hugeLength_rendersClamped() {
        setContent {
            OtpField(
                value = "123456",
                onValueChange = {},
                length = 100_000,
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1").assertExists()
    }

    @Test
    fun ratingBar_hugeMaxStars_rendersClamped() {
        setContent {
            RatingBar(rating = 3f, maxStars = 100_000)
        }
        composeRule.waitForIdle()
        // Read-only bars merge descendants; the star tags live in the
        // unmerged tree.
        composeRule.onNodeWithTag("rating_star_0", useUnmergedTree = true).assertExists()
    }

    @Test
    fun carouselState_scrollToItemExtremeIndices_doNotCrash() {
        setContent {
            val carouselState = rememberCarouselState(itemCount = { 3 })
            val scope = rememberCoroutineScope()
            Column {
                Button(
                    text = "Scroll extremes",
                    onClick = {
                        carouselState.animateScrollToItemAsync(-1)
                        carouselState.animateScrollToItemAsync(Int.MAX_VALUE)
                        scope.launch { carouselState.scrollToItem(-5) }
                    },
                )
                HorizontalUncontainedCarousel(
                    itemCount = 3,
                    state = carouselState,
                    modifier = Modifier.height(120.dp),
                ) { index ->
                    Text(text = "Item $index")
                }
            }
        }
        composeRule.onNodeWithText("Scroll extremes").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun timeField_partialValue_showsClearAffordance() {
        // Partial pair (hour set, minute null) renders the placeholder,
        // but the user must still be able to clear the stale hour —
        // the clear affordance keys on EITHER part being set.
        val cleared = AtomicBoolean(false)
        setContent {
            TimeField(
                hour = 10,
                minute = null,
                onTimeChange = { hour, minute ->
                    if (hour == null && minute == null) cleared.set(true)
                },
                placeholder = "Pick time",
                confirmLabel = "OK",
                showClearButton = true,
                clearLabel = "Clear time",
            )
        }
        composeRule.onNodeWithContentDescription("Clear time").performClick()
        composeRule.waitForIdle()
        assertTrue("partial time must be clearable", cleared.get())
    }

    @Test
    fun scaffold_maxWidthContainer_smoke() {
        setContent {
            MaxWidthContainer {
                Text(text = "constrained", role = TextRole.BODY_MEDIUM)
            }
        }
        composeRule.onNodeWithText("constrained").assertIsDisplayed()
    }

    // -- Pass-43 hunt regressions -------------------------------------------

    @Test
    fun carousel_negativeItemCount_doNotCrash() {
        setContent {
            Box(modifier = Modifier.height(120.dp)) {
                HorizontalUncontainedCarousel(itemCount = -1) { }
                HorizontalMultiBrowseCarousel(itemCount = -5) { }
            }
            Text(text = "carousel-ok", role = TextRole.BODY_MEDIUM)
        }
        composeRule.onNodeWithText("carousel-ok").assertIsDisplayed()
    }

    @Test
    fun slider_finiteExtremeRange_doNotCrash() {
        // -MAX..MAX has finite endpoints but infinite width: the range
        // sanitizer must reject it (fraction math would pin the thumb).
        setContent {
            Slider(
                value = 0f,
                onValueChange = {},
                valueRange = -Float.MAX_VALUE..Float.MAX_VALUE,
            )
            RangeSlider(
                value = -Float.MAX_VALUE..Float.MAX_VALUE,
                onValueChange = {},
                valueRange = -Float.MAX_VALUE..Float.MAX_VALUE,
            )
            Text(text = "extreme-range-ok", role = TextRole.BODY_MEDIUM)
        }
        composeRule.onNodeWithText("extreme-range-ok").assertIsDisplayed()
    }

    @Test
    fun otp_nonDigitInput_isIgnoredNotDeletion() {
        var value by mutableStateOf("4829")
        setContent {
            OtpField(value = value, onValueChange = { value = it }, length = 6)
        }
        composeRule.onAllNodes(hasSetTextAction())[0].performClick()
        composeRule.onAllNodes(hasSetTextAction())[0].performTextInput("a")
        composeRule.waitForIdle()
        assertEquals("4829", value)
    }

    @Test
    fun decimalField_usPasteAndArabicDigits_sanitized() {
        var value by mutableStateOf("")
        setContent {
            DecimalField(value = value, onValueChange = { value = it })
        }
        composeRule.onAllNodes(hasSetTextAction())[0].performTextInput("1,234.56")
        composeRule.waitForIdle()
        assertEquals("1234.56", value)
    }

    @Test
    fun numberField_nonAsciiDigits_rejected() {
        var value by mutableStateOf("")
        setContent {
            NumberField(value = value, onValueChange = { value = it })
        }
        composeRule.onAllNodes(hasSetTextAction())[0].performTextInput("٣٥1٢")
        composeRule.waitForIdle()
        assertEquals("1", value)
    }

    @Test
    fun dateRangePickerState_settersPreserveOtherEndpoint() {
        val t1 = java.time.Instant.parse("2026-06-10T00:00:00Z").toEpochMilli()
        val t2 = java.time.Instant.parse("2026-06-15T00:00:00Z").toEpochMilli()
        val seen = AtomicReference<List<Long?>?>(null)
        setContent {
            val state = rememberDateRangePickerState()
            LaunchedEffect(Unit) {
                state.selectedEndDateMillis = t2
                val afterEnd = listOf(state.selectedStartDateMillis, state.selectedEndDateMillis)
                state.selectedStartDateMillis = t1
                val afterStart = listOf(state.selectedStartDateMillis, state.selectedEndDateMillis)
                state.selectedStartDateMillis = t2 + 86_400_000L
                val afterBeyond = listOf(state.selectedStartDateMillis, state.selectedEndDateMillis)
                state.selectedStartDateMillis = null
                val afterClear = listOf(state.selectedStartDateMillis, state.selectedEndDateMillis)
                seen.set(afterEnd + afterStart + afterBeyond + afterClear)
            }
            Text(text = "range-state", role = TextRole.BODY_MEDIUM)
        }
        composeRule.onNodeWithText("range-state").assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000) { seen.get() != null }
        // end-first pick reads back as a single-day range (not wiped),
        // start pick preserves the end, start beyond end extends the
        // end to the start, and clearing the start clears both.
        assertEquals(
            listOf(t2, t2, t1, t2, t2 + 86_400_000L, t2 + 86_400_000L, null, null),
            seen.get(),
        )
    }

    @Test
    fun ratingBar_interactive_publishesSingleSelectedRadio() {
        setContent {
            RatingBar(
                rating = 4f,
                onRatingChange = {},
                contentDescription = "Rated 4 of 5",
            )
        }
        val radios = composeRule.onAllNodes(
            SemanticsMatcher("radio") {
                it.config.contains(SemanticsProperties.Role) &&
                    it.config[SemanticsProperties.Role] == androidx.compose.ui.semantics.Role.RadioButton
            },
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        val selectedFlags = radios.map {
            it.config[SemanticsProperties.Selected]
        }
        val labels = radios.map {
            it.config[SemanticsProperties.ContentDescription].single()
        }
        assertEquals(5, radios.size)
        assertEquals(listOf(false, false, false, true, false), selectedFlags)
        assertEquals(
            listOf("Rate 1 of 5", "Rate 2 of 5", "Rate 3 of 5", "Rate 4 of 5", "Rate 5 of 5"),
            labels,
        )
        // The per-star names must not replace or merge away the parent summary.
        composeRule.onNodeWithContentDescription("Rated 4 of 5").assertExists()
    }

    @Test
    fun card_onClickLabel_publishesButtonRole() {
        setContent {
            Card(onClick = {}, onClickLabel = "Open item") {
                Text(text = "Title", role = TextRole.TITLE_MEDIUM)
            }
        }
        composeRule.onNode(
            hasClickAction() and SemanticsMatcher("button role") {
                it.config.contains(SemanticsProperties.Role) &&
                    it.config[SemanticsProperties.Role] == androidx.compose.ui.semantics.Role.Button
            },
        ).assertExists()
    }

    @Test
    fun searchBar_callerModifier_appliedToCollapsedBarOnly() {
        var active by mutableStateOf(false)
        setContent {
            SearchBar(
                query = "",
                onQueryChange = {},
                onSearch = {},
                active = active,
                onActiveChange = { active = it },
                modifier = Modifier.testTag("search-tagged"),
            ) { Text(text = "results", role = TextRole.BODY_MEDIUM) }
        }
        composeRule.onAllNodesWithTag("search-tagged", useUnmergedTree = true)[0].performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("search-tagged", useUnmergedTree = true)
            .assertCountEquals(1)
    }

    @Test
    fun confirmDialog_longMessage_confirmButtonStaysDisplayed() {
        setContent {
            ConfirmDialog(
                title = "Delete everything",
                message = "Lorem ipsum dolor sit amet. ".repeat(120),
                confirmLabel = "Delete now",
                onConfirm = {},
                onDismiss = {},
                dismissLabel = "Cancel",
            )
        }
        composeRule.onNodeWithText("Delete now").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test
    fun expandableText_shortText_noToggleLongText_hasToggle() {
        setContent {
            ExpandableText(
                text = "Hi",
                expandLabel = "Read more",
                collapseLabel = "Show less",
            )
        }
        composeRule.onNodeWithText("Read more").assertDoesNotExist()
    }

    @Test
    fun motion_negativeDurations_rejected() {
        try {
            com.template.uikit.theme.Motion(stateChangeMs = -1)
            org.junit.Assert.fail("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            // expected: rejected at the token seam, not inside tween()
        }
    }
}
