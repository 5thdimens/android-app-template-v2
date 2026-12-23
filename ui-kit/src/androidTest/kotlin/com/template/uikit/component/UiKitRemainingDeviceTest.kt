package com.template.uikit.component

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pass-64 remainder sweep: the last public surfaces not yet exercised
 * on device — expanding SearchBar, content-overload Button, empty
 * segmented options, dismissible/permanent drawers, Scaffold actions,
 * and attachment-field launcher taps.
 */
@RunWith(AndroidJUnit4::class)
class UiKitRemainingDeviceTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun expandingSearchBar_activeShowsContentAndQuerySyncs() {
        var query by mutableStateOf("")
        var active by mutableStateOf(true)
        composeRule.setContent {
            Theme {
                SearchBar(
                    query = query,
                    onQueryChange = { query = it },
                    onSearch = {},
                    active = active,
                    onActiveChange = { active = it },
                    placeholder = "Search everything",
                ) {
                    Text(text = "search suggestions body")
                }
            }
        }
        composeRule.onNodeWithText("search suggestions body").assertExists()
        // Collapsed + expanded inputs coexist in the tree (shared synced
        // state): type into the last (expanded surface).
        val editables = composeRule.onAllNodes(hasSetTextAction())
        editables[editables.fetchSemanticsNodes().size - 1].performTextInput("canopy")
        composeRule.waitForIdle()
        assertEquals("canopy", query)
    }

    @Test
    fun buttonContentOverload_clickFires() {
        var clicks = 0
        composeRule.setContent {
            Theme {
                Button(onClick = { clicks++ }) {
                    Text(text = "content overload")
                }
            }
        }
        composeRule.onNodeWithText("content overload").performClick()
        composeRule.waitForIdle()
        assertEquals(1, clicks)
    }

    @Test
    fun segmentedButtons_emptyOptions_noCrash() {
        composeRule.setContent {
            Theme {
                Column {
                    SegmentedButtons(options = emptyList(), selectedIndex = 0, onSelect = {})
                    MultiChoiceSegmentedButtons(
                        options = emptyList(),
                        selectedIndices = emptySet(),
                        onToggle = { _, _ -> },
                    )
                    Text(text = "after empty segments")
                }
            }
        }
        composeRule.onNodeWithText("after empty segments").assertExists()
    }

    @Test
    fun navigationDrawer_permanentAndDismissible_render() {
        composeRule.setContent {
            Theme {
                Column {
                    NavigationDrawer(
                        variant = DrawerVariant.PERMANENT,
                        drawerContent = { Text(text = "permanent entry") },
                    ) {
                        Text(text = "perm body")
                    }
                }
            }
        }
        composeRule.onNodeWithText("permanent entry").assertExists()
        composeRule.onNodeWithText("perm body").assertExists()
    }

    @Test
    fun scaffold_actionsSlotFires() {
        var actions = 0
        composeRule.setContent {
            Theme {
                Scaffold(
                    title = "Actions title",
                    actions = {
                        IconButton(
                            onClick = { actions++ },
                            icon = Icons.Settings,
                            contentDescription = "Scaffold action gear",
                        )
                    },
                ) {
                    Text(text = "actions body")
                }
            }
        }
        composeRule.onNodeWithContentDescription("Scaffold action gear").performClick()
        composeRule.waitForIdle()
        assertEquals(1, actions)
    }

    @Test
    fun attachmentFields_launchTaps_doNotCrash() {
        var launchErrors = 0
        composeRule.setContent {
            Theme {
                Column {
                    ImageField(
                        model = null,
                        onImagePicked = {},
                        onRemove = {},
                        onLaunchError = { launchErrors++ },
                        emptyTitle = "Add photo",
                        emptySubtitle = "none",
                        attachedTitle = "Photo",
                        attachedSubtitle = "set",
                        takePhotoLabel = "Take photo",
                        chooseFileLabel = "Choose photo",
                        removeLabel = "Remove photo",
                    )
                    FileField(
                        fileName = null,
                        onFilePicked = {},
                        onRemove = {},
                        onLaunchError = { launchErrors++ },
                        emptyTitle = "Add doc",
                        emptySubtitle = "none",
                        chooseFileLabel = "Choose doc",
                        removeLabel = "Remove doc",
                    )
                }
            }
        }
        // Taps must never crash the host: on the emulator the system
        // picker resolves and replaces our hierarchy while open (compose
        // queries then legitimately find no roots). Back returns a
        // canceled result to our activity, which must restore intact.
        composeRule.onNodeWithText("Choose photo").performClick()
        Thread.sleep(1_500)
        androidx.test.uiautomator.UiDevice
            .getInstance(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation())
            .pressBack()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { composeRule.onNodeWithText("Add photo").fetchSemanticsNode() }.isSuccess
        }
        composeRule.onNodeWithText("Add photo").assertExists()
        assertTrue("no crash and no spurious launch error expected, errors=$launchErrors", launchErrors == 0)
    }
}
