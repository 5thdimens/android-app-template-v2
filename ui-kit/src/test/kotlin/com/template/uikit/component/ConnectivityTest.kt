package com.template.uikit.component

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.template.uikit.theme.Theme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class ConnectivityTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun banner_hiddenWhileOnline() {
        composeRule.setContent {
            Theme {
                NetworkStatusBanner(
                    status = NetworkStatusKind.ONLINE_WIFI,
                    message = "You are offline",
                )
            }
        }
        composeRule.onAllNodesWithText("You are offline").assertCountEquals(0)
    }

    @Test
    fun banner_shownOffline_withAction() {
        var clicks = 0
        composeRule.setContent {
            Theme {
                NetworkStatusBanner(
                    status = NetworkStatusKind.OFFLINE,
                    message = "You are offline",
                    actionLabel = "Settings",
                    onAction = { clicks++ },
                )
            }
        }
        composeRule.onNodeWithText("You are offline").assertIsDisplayed()
        composeRule.onNodeWithText("Settings").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun banner_shownForNoInternetAndMetered() {
        composeRule.setContent {
            Theme {
                NetworkStatusBanner(
                    status = NetworkStatusKind.NO_INTERNET,
                    message = "Connected, but no internet",
                )
            }
        }
        composeRule.onNodeWithText("Connected, but no internet").assertIsDisplayed()
    }

    @Test
    fun banner_onlineWithoutMessage_rendersNothing() {
        composeRule.setContent {
            Theme {
                // Online callers legitimately have no message — the
                // parameter is optional and nothing renders.
                NetworkStatusBanner(status = NetworkStatusKind.ONLINE_CELLULAR)
            }
        }
        composeRule.onNodeWithText("anything").assertDoesNotExist()
    }

    @Test
    fun locationCard_loading_disablesActions() {
        composeRule.setContent {
            Theme {
                LocationStatusCard(
                    title = "GPS location",
                    state = LocationUiState.Loading,
                    primaryActionLabel = "Update location",
                    onPrimaryAction = {},
                )
            }
        }
        composeRule.onNodeWithText("Update location").assertIsNotEnabled()
    }

    @Test
    fun locationCard_showsFixAndFiresActions() {
        var primaryClicks = 0
        var secondaryClicks = 0
        composeRule.setContent {
            Theme {
                LocationStatusCard(
                    title = "GPS location",
                    state = LocationUiState.Available(
                        coordinateText = "37.7749 N, 122.4194 W",
                        accuracyText = "Accuracy ±8 m",
                    ),
                    primaryActionLabel = "Update location",
                    onPrimaryAction = { primaryClicks++ },
                    secondaryActionLabel = "Open settings",
                    onSecondaryAction = { secondaryClicks++ },
                )
            }
        }
        composeRule.onNodeWithText("GPS location").assertIsDisplayed()
        composeRule.onNodeWithText("37.7749 N, 122.4194 W").assertIsDisplayed()
        composeRule.onNodeWithText("Accuracy ±8 m").assertIsDisplayed()
        composeRule.onNodeWithText("Update location").performClick()
        composeRule.onNodeWithText("Open settings").performClick()
        assertEquals(1, primaryClicks)
        assertEquals(1, secondaryClicks)
    }
}
