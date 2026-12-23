package com.template.uikit.component

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.template.uikit.theme.Theme
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pass-64 exhaustive on-device sweep, part B: controlled selection
 * sync (external value changes land per input properties), standalone
 * pickers, pager/carousel gestures, pull-to-refresh, progress/state
 * families, attachment fields, and content containers. Assertion
 * target throughout: internal state follows the caller's properties —
 * never stale, never stuck, never crashing on degenerate input.
 */
@RunWith(AndroidJUnit4::class)
class UiKitAllComponentsStateDeviceTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun toggleableStateOf(tag: String): ToggleableState =
        composeRule.onNodeWithTag(tag).fetchSemanticsNode()
            .config[SemanticsProperties.ToggleableState]

    @Test
    fun switch_checkedFollowsPropertyAndToggles() {
        var checked by mutableStateOf(false)
        composeRule.setContent {
            Theme {
                Switch(
                    checked = checked,
                    onCheckedChange = { checked = it },
                    modifier = Modifier.testTag("switch"),
                )
            }
        }
        assertEquals(ToggleableState.Off, toggleableStateOf("switch"))
        composeRule.onNodeWithTag("switch").performClick()
        composeRule.waitForIdle()
        assertTrue(checked)
        assertEquals(ToggleableState.On, toggleableStateOf("switch"))
        // External property change lands on the same instance.
        composeRule.runOnIdle { checked = false }
        composeRule.waitForIdle()
        assertEquals(ToggleableState.Off, toggleableStateOf("switch"))
    }

    @Test
    fun checkboxAndTriState_semanticsAndToggle() {
        var box by mutableStateOf(true)
        var tri: Boolean? = null
        composeRule.setContent {
            Theme {
                Column {
                    Checkbox(
                        checked = box,
                        onCheckedChange = { box = it },
                        modifier = Modifier.testTag("box"),
                    )
                    TriStateCheckbox(
                        state = ToggleState.INDETERMINATE,
                        onCheckedChange = { tri = it },
                        modifier = Modifier.testTag("tri"),
                    )
                }
            }
        }
        assertEquals(ToggleableState.On, toggleableStateOf("box"))
        assertEquals(ToggleableState.Indeterminate, toggleableStateOf("tri"))
        composeRule.onNodeWithTag("box").performClick()
        composeRule.waitForIdle()
        assertFalse(box)
    }

    @Test
    fun radioAndTiles_selectionContracts() {
        var radioClicks = 0
        var tileClicks = 0
        var checkTile: Boolean? = null
        composeRule.setContent {
            Theme {
                Column {
                    RadioButton(
                        selected = true,
                        onClick = { radioClicks++ },
                        modifier = Modifier.testTag("radioOn"),
                    )
                    RadioTileOption(
                        label = "Tile radio",
                        selected = false,
                        onClick = { tileClicks++ },
                    )
                    CheckboxTileOption(
                        label = "Tile check",
                        checked = false,
                        onCheckedChange = { checkTile = it },
                    )
                    CheckboxTileOption(
                        label = "Tile locked",
                        checked = false,
                        onCheckedChange = { checkTile = it },
                        enabled = false,
                    )
                }
            }
        }
        composeRule.onNodeWithTag("radioOn").performClick()
        composeRule.onNodeWithText("Tile radio").performClick()
        composeRule.onNodeWithText("Tile check").performClick()
        composeRule.onNodeWithText("Tile locked").performClick()
        composeRule.waitForIdle()
        assertEquals(1, radioClicks)
        assertEquals(1, tileClicks)
        assertEquals(true, checkTile)
    }

    @Test
    fun slider_externalValueSyncsAndDegenerateRangeNoCrash() {
        var value by mutableStateOf(0.2f)
        composeRule.setContent {
            Theme {
                Column {
                    Slider(
                        value = value,
                        onValueChange = { value = it },
                        modifier = Modifier.testTag("slider"),
                    )
                    Slider(
                        value = 0.5f,
                        onValueChange = {},
                        valueRange = 1f..0f,
                        modifier = Modifier.testTag("sliderInverted"),
                    )
                }
            }
        }
        fun progressOf(tag: String): Float =
            composeRule.onNodeWithTag(tag).fetchSemanticsNode()
                .config[SemanticsProperties.ProgressBarRangeInfo].current
        assertEquals(0.2f, progressOf("slider"), 0.001f)
        composeRule.runOnIdle { value = 0.8f }
        composeRule.waitForIdle()
        assertEquals(
            "external value must sync into internal state",
            0.8f,
            progressOf("slider"),
            0.001f,
        )
        composeRule.onNodeWithTag("sliderInverted").assertExists()
    }

    @Test
    fun datePickerStandalone_stateSeedsAndDialogConfirmsSeed() {
        val seed = LocalDate.of(2026, 5, 10).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        var confirmed: Long? = null
        var showDialog by mutableStateOf(false)
        composeRule.setContent {
            Theme {
                Column {
                    val state = rememberDatePickerState(initialSelectedDateMillis = seed)
                    DatePicker(state = state, modifier = Modifier.testTag("datePicker"))
                    Text(text = "seed open", modifier = Modifier.testTag("openDateDialog"))
                    if (showDialog) {
                        DatePickerDialog(
                            confirmLabel = "Set date",
                            onConfirm = { confirmed = it; showDialog = false },
                            onDismiss = { showDialog = false },
                            state = state,
                        )
                    }
                }
            }
        }
        composeRule.onNodeWithTag("datePicker").assertExists()
        composeRule.runOnIdle { showDialog = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Set date").performClick()
        composeRule.waitForIdle()
        assertEquals("dialog confirm returns the seeded selection", seed, confirmed)
    }

    @Test
    fun timePickerStandalone_stateClampsOutOfRangeSeeds() {
        var capturedHour = -1
        var capturedMinute = -1
        composeRule.setContent {
            Theme {
                val state = rememberTimePickerState(initialHour = 25, initialMinute = 99)
                capturedHour = state.hour
                capturedMinute = state.minute
                TimePicker(state = state, modifier = Modifier.testTag("timePicker"))
            }
        }
        composeRule.waitForIdle()
        assertEquals(23, capturedHour)
        assertEquals(59, capturedMinute)
        composeRule.onNodeWithTag("timePicker").assertExists()
    }

    @Test
    fun pagers_swipeChangesPageBothAxes() {
        composeRule.setContent {
            Theme {
                Column {
                    HorizontalPager(pageCount = 3, modifier = Modifier.testTag("hpager")) { page ->
                        Text(text = "hpage $page")
                    }
                    VerticalPager(pageCount = 3, modifier = Modifier.testTag("vpager")) { page ->
                        Text(text = "vpage $page")
                    }
                }
            }
        }
        composeRule.onNodeWithText("hpage 0").assertExists()
        composeRule.onNodeWithTag("hpager").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("hpage 1").assertExists()
        composeRule.onNodeWithTag("vpager").performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("vpage 1").assertExists()
    }

    @Test
    fun expressiveCarousels_renderFirstItems() {
        composeRule.setContent {
            Theme {
                Column {
                    HorizontalMultiBrowseCarousel(itemCount = 5) { index ->
                        Text(text = "multi $index")
                    }
                    HorizontalUncontainedCarousel(itemCount = 5) { index ->
                        Text(text = "plain $index")
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("multi 0").assertExists()
        composeRule.onNodeWithText("plain 0").assertExists()
    }

    @Test
    fun pullToRefresh_swipeDownTriggersRefresh() {
        var refreshes = 0
        composeRule.setContent {
            Theme {
                PullToRefreshBox(
                    isRefreshing = false,
                    onRefresh = { refreshes++ },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    // PTR engages on nested-scroll overscroll: content must
                    // be scrollable (a plain Box never triggers it — by
                    // Material contract, not a wrapper defect).
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())
                            .testTag("ptrContent"),
                    ) {
                        repeat(20) { i -> Text(text = "pull row $i") }
                    }
                }
            }
        }
        // Slow drag from the top edge: the default swipeDown() flings too
        // fast on a real vsync for the nested-scroll pull to engage.
        composeRule.onNodeWithTag("ptrContent").performTouchInput {
            swipe(
                start = androidx.compose.ui.geometry.Offset(center.x, 8f),
                end = androidx.compose.ui.geometry.Offset(center.x, 800f),
                durationMillis = 900,
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000) { refreshes > 0 }
        assertTrue("pull-to-refresh must fire onRefresh, saw $refreshes", refreshes > 0)
    }

    @Test
    fun progressIndicators_nanAndOutOfRange_noCrash() {
        composeRule.setContent {
            Theme {
                Column {
                    CircularProgressIndicator(progress = Float.NaN)
                    LinearProgressIndicator(progress = 2f)
                    WavyCircularProgressIndicator(progress = 1.5f)
                    WavyLinearProgressIndicator(progress = -1f)
                    LoadingIndicator()
                    ContainedLoadingIndicator()
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().assertExists()
    }

    @Test
    fun loadingState_messageRenders() {
        composeRule.setContent {
            Theme {
                LoadingState(message = "Loading things")
            }
        }
        composeRule.onNodeWithText("Loading things").assertExists()
    }

    @Test
    fun errorCardsAndBanner_retryCallbacks() {
        var retries = 0
        composeRule.setContent {
            Theme {
                Column {
                    ErrorCard(
                        message = "Card failed",
                        onRetry = { retries++ },
                        retryLabel = "Retry card",
                    )
                    ErrorCard(
                        message = "Card locked",
                        onRetry = { retries++ },
                        retryLabel = "Retry locked",
                        retryEnabled = false,
                    )
                    ErrorBanner(
                        message = "Banner failed",
                        retryLabel = "Retry banner",
                        onRetry = { retries++ },
                    )
                }
            }
        }
        composeRule.onNodeWithText("Retry card").performClick()
        composeRule.onNodeWithText("Retry locked").performClick()
        composeRule.onNodeWithText("Retry banner").performClick()
        composeRule.waitForIdle()
        assertEquals("only enabled retries fire (card + banner)", 2, retries)
    }

    @Test
    fun locationStatusCard_availableAndLoadingActionContracts() {
        var primary = 0
        var state by mutableStateOf<LocationUiState>(
            LocationUiState.Available(coordinateText = "12.34, 56.78"),
        )
        composeRule.setContent {
            Theme {
                LocationStatusCard(
                    title = "GPS fix",
                    state = state,
                    primaryActionLabel = "Refresh fix",
                    onPrimaryAction = { primary++ },
                )
            }
        }
        composeRule.onNodeWithText("12.34, 56.78").assertExists()
        composeRule.onNodeWithText("Refresh fix").performClick()
        composeRule.waitForIdle()
        assertEquals(1, primary)
        // While Loading, actions auto-disable (pass-18 contract).
        composeRule.runOnIdle { state = LocationUiState.Loading }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Refresh fix").performClick()
        composeRule.waitForIdle()
        assertEquals("loading must freeze the action", 1, primary)
    }

    @Test
    fun metricTileAvatarStackSkeleton_render() {
        composeRule.setContent {
            Theme {
                Column {
                    MetricTile(
                        label = "Rainfall",
                        value = "12 mm",
                        supportingText = "last 24h",
                        progress = 0.5f,
                    )
                    AvatarStack(
                        names = listOf("Ann A", "Bob B", "Cid C", "Dee D"),
                        maxVisible = 2,
                    )
                    SkeletonBox(modifier = Modifier.testTag("skelBox"))
                    SkeletonListItem()
                }
            }
        }
        composeRule.onNodeWithText("Rainfall").assertExists()
        composeRule.onNodeWithText("12 mm").assertExists()
        composeRule.onNodeWithText("+2").assertExists()
        composeRule.onNodeWithTag("skelBox").assertExists()
    }

    @Test
    fun paginationFooter_stateTransitions() {
        var state by mutableStateOf<LoadMoreUiState>(LoadMoreUiState.Loading)
        var retries = 0
        composeRule.setContent {
            Theme {
                LoadMoreFooter(
                    state = state,
                    retryLabel = "Retry page",
                    onRetry = { retries++ },
                    loadingLabel = "Loading more",
                )
            }
        }
        composeRule.onNodeWithText("Loading more").assertExists()
        composeRule.runOnIdle { state = LoadMoreUiState.Error("page failed") }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Retry page").performClick()
        composeRule.waitForIdle()
        assertEquals(1, retries)
        composeRule.runOnIdle { state = LoadMoreUiState.Hidden }
        composeRule.waitForIdle()
        val left = composeRule.onAllNodesWithText("Retry page").fetchSemanticsNodes().size
        assertEquals("hidden footer renders nothing", 0, left)
    }

    @Test
    fun formFieldAndContainers_render() {
        composeRule.setContent {
            Theme {
                Column {
                    FormField(
                        label = "Field label",
                        helperText = "field helper",
                        optionalLabel = "Optional",
                    ) {
                        TextField(value = "", onValueChange = {})
                    }
                    SectionHeader(
                        title = "Section title",
                        supportingText = "section sub",
                        actionLabel = "See all",
                        onAction = {},
                    )
                    MaxWidthContainer {
                        Text(text = "contained body")
                    }
                }
            }
        }
        composeRule.onNodeWithText("Field label").assertExists()
        composeRule.onNodeWithText("field helper").assertExists()
        composeRule.onNodeWithText("Section title").assertExists()
        composeRule.onNodeWithText("contained body").assertExists()
    }

    @Test
    fun sectionHeader_actionFires() {
        var taps = 0
        composeRule.setContent {
            Theme {
                SectionHeader(
                    title = "Updates",
                    actionLabel = "See all",
                    onAction = { taps++ },
                )
            }
        }
        composeRule.onNodeWithText("See all").performClick()
        composeRule.waitForIdle()
        assertEquals(1, taps)
    }

    @Test
    fun attachmentFields_renderAndNoModelNoCrash() {
        composeRule.setContent {
            Theme {
                Column {
                    ImageField(
                        model = null,
                        onImagePicked = {},
                        onRemove = {},
                        emptyTitle = "Add photo",
                        emptySubtitle = "no photo yet",
                        attachedTitle = "Photo set",
                        attachedSubtitle = "ready",
                        takePhotoLabel = "Take photo",
                        chooseFileLabel = "Choose photo",
                        removeLabel = "Remove photo",
                    )
                    FileField(
                        fileName = null,
                        onFilePicked = {},
                        onRemove = {},
                        emptyTitle = "Add document",
                        emptySubtitle = "no file yet",
                        chooseFileLabel = "Choose file",
                        removeLabel = "Remove file",
                    )
                }
            }
        }
        composeRule.onNodeWithText("Add photo").assertExists()
        composeRule.onNodeWithText("Add document").assertExists()
        composeRule.onRoot().assertExists()
        assertFalse(composeRule.onAllNodesWithText("Remove photo").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun colorField_typingUpdatesValue() {
        var value by mutableStateOf("")
        composeRule.setContent {
            Theme {
                ColorField(
                    value = value,
                    onValueChange = { value = it },
                    label = "Marker color",
                )
            }
        }
        composeRule.onNode(hasSetTextAction()).performTextInput("#A1B2C3")
        composeRule.waitForIdle()
        assertEquals("#A1B2C3", value)
    }
}
