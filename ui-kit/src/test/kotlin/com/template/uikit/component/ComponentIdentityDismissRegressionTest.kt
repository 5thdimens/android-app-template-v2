package com.template.uikit.component

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Size
import com.template.uikit.theme.Theme
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Regressions for identity-scoped state and host-level dismissal behavior. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class ComponentIdentityDismissRegressionTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun expandableText_restoreDoesNotCarryExpansionToAnotherRecord() {
        val first = ("First record with enough copy to overflow the collapsed layout. " +
            "Alpha bravo charlie delta echo foxtrot. ").repeat(30)
        val second = ("Second record with enough copy to overflow the collapsed layout. " +
            "Golf hotel india juliet kilo lima mike. ").repeat(30)
        // Deliberately not Compose state: changing it must not recompose the
        // old slot before StateRestorationTester saves and restores it.
        var recordText = first
        val tester = StateRestorationTester(composeRule)
        tester.setContent {
            Theme {
                ExpandableText(
                    text = recordText,
                    expandLabel = "Read more",
                    collapseLabel = "Show less",
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
        composeRule.onNodeWithText("Read more").performClick()
        composeRule.onNodeWithText("Show less").assertExists()

        recordText = second
        tester.emulateSavedInstanceStateRestore()

        composeRule.onNodeWithText("Read more").assertExists()
        composeRule.onNodeWithText("Show less").assertDoesNotExist()
    }

    @Test
    fun snackbarIndefiniteNoAction_dismissControlCompletesShowAsDismissed() {
        val results = mutableListOf<SnackbarResult>()
        composeRule.setContent {
            Theme {
                val state = rememberSnackbarHostState()
                LaunchedEffect(state) {
                    results += state.show(
                        message = "Indefinite without action",
                        duration = SnackbarDuration.INDEFINITE,
                    )
                }
                SnackbarHost(state = state)
            }
        }

        composeRule.onAllNodesWithContentDescription("Dismiss")[0]
            .assertIsDisplayed()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            results == listOf(SnackbarResult.DISMISSED)
        }
        assertEquals(listOf(SnackbarResult.DISMISSED), results)
    }

    @Test
    fun snackbarExplicitDismissOptOut_isHonored() {
        val results = mutableListOf<SnackbarResult>()
        lateinit var state: SnackbarHostState
        composeRule.setContent {
            Theme {
                state = rememberSnackbarHostState()
                LaunchedEffect(state) {
                    results += state.show(
                        message = "Caller opted out",
                        duration = SnackbarDuration.INDEFINITE,
                        withDismissAction = false,
                    )
                }
                SnackbarHost(state = state)
            }
        }

        composeRule.onNodeWithText("Caller opted out").assertIsDisplayed()
        composeRule.onAllNodesWithContentDescription("Dismiss").assertCountEquals(0)
        composeRule.runOnIdle { state.dismissCurrent() }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            results == listOf(SnackbarResult.DISMISSED)
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun imageExistingRequestWithSizeCap_preservesOptionsAndDecodesRealPixels() {
        val context = composeRule.activity
        val request = ImageRequest.Builder(context)
            .data(com.template.uikit.R.drawable.generic_info_light)
            .memoryCacheKey("original-request-key")
            .memoryCachePolicy(CachePolicy.DISABLED)
            .diskCachePolicy(CachePolicy.DISABLED)
            .crossfade(false)
            .build()
        val capped = imageModelWithSizeCap(context, request, 64) as ImageRequest
        assertSame(request.context, capped.context)
        assertEquals(request.data, capped.data)
        assertEquals("original-request-key", capped.memoryCacheKey)
        assertEquals(CachePolicy.DISABLED, capped.memoryCachePolicy)
        assertEquals(CachePolicy.DISABLED, capped.diskCachePolicy)
        assertEquals(request.extras, capped.extras)
        assertEquals(Size(64, 64), runBlocking { capped.sizeResolver.size() })
        assertSame(request, imageModelWithSizeCap(context, request, 0))

        composeRule.setContent {
            Theme {
                Image(
                    model = request,
                    contentDescription = "Bounded existing request",
                    maxDimensionPx = 64,
                    modifier = Modifier.size(48.dp).testTag("bounded_existing_request"),
                )
            }
        }

        assertDecodedPixels("bounded_existing_request")
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [37], qualifiers = "w500dp-h500dp")
    @Test
    fun zoomableImage_restorePreservesSameModelButNotAnotherModel() {
        val first = stripeBitmap(Color.RED, Color.GREEN, Color.BLUE)
        val second = stripeBitmap(Color.YELLOW, Color.CYAN, Color.MAGENTA)
        // As in the text regression, this plain variable changes only while
        // the old composition is being disposed for restoration. Creating a
        // fresh ImageBitmap wrapper on every composition also verifies that
        // same-bitmap recreation retains its legitimate saved zoom.
        var modelBitmap = first
        val tester = StateRestorationTester(composeRule)
        tester.setContent {
            Theme {
                Row {
                    ZoomableImage(
                        model = modelBitmap.asImageBitmap(),
                        contentDescription = null,
                        doubleTapScale = 4f,
                        modifier = Modifier.size(120.dp).testTag("zoom_target"),
                    )
                    // A fresh, always-fit instance of the second model is a
                    // pixel reference for the cross-model restoration below.
                    ZoomableImage(
                        model = second.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.size(120.dp).testTag("zoom_control"),
                    )
                }
            }
        }
        val initial = capturePixels("zoom_target")
        composeRule.onNodeWithTag("zoom_target").performTouchInput { doubleClick() }
        composeRule.waitForIdle()
        val zoomed = capturePixels("zoom_target")
        assertTrue("double tap must change the rendered pixels", initial != zoomed)

        tester.emulateSavedInstanceStateRestore()
        assertEquals("same-model zoom must restore", zoomed, capturePixels("zoom_target"))

        modelBitmap = second
        tester.emulateSavedInstanceStateRestore()
        assertEquals(
            "a different model must start at fit, not inherit the first model's zoom",
            capturePixels("zoom_control"),
            capturePixels("zoom_target"),
        )
    }

    @Test
    fun swipeToDismiss_latestEnabledGateSuppressesAndReenableDoesNotRelease() {
        var enabled by mutableStateOf(true)
        val dismissed = AtomicInteger(0)
        composeRule.setContent {
            Theme {
                SwipeToDismissBox(
                    onDismissed = { dismissed.incrementAndGet() },
                    enabled = enabled,
                    // Material confirms the threshold before the wrapper's
                    // effect runs. Close the gate in that interval.
                    confirmOnDismiss = {
                        enabled = false
                        true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .testTag("latest_gate_row"),
                    ) {
                        Text(text = "Swipe me", role = TextRole.BODY_LARGE)
                    }
                }
            }
        }

        composeRule.onNodeWithTag("latest_gate_row").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertEquals(0, dismissed.get())

        composeRule.runOnIdle { enabled = true }
        composeRule.waitForIdle()
        assertEquals(0, dismissed.get())
    }

    private fun stripeBitmap(left: Int, center: Int, right: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        for (x in 0 until bitmap.width) {
            val color = when (x) {
                in 0..39 -> left
                in 40..79 -> center
                else -> right
            }
            for (y in 0 until bitmap.height) bitmap.setPixel(x, y, color)
        }
        return bitmap
    }

    /** A small deterministic signature, avoiding unrelated root-pixel noise. */
    private fun capturePixels(tag: String): List<Int> {
        val bitmap = composeRule.onNodeWithTag(tag)
            .captureNodeBitmap(captureComposeRoot(composeRule.activity))
        val xs = listOf(0, bitmap.width / 4, bitmap.width / 2, bitmap.width * 3 / 4, bitmap.width - 1)
        val ys = listOf(0, bitmap.height / 4, bitmap.height / 2, bitmap.height * 3 / 4, bitmap.height - 1)
        return xs.flatMap { x -> ys.map { y -> bitmap.getPixel(x, y) } }
    }

    private fun assertDecodedPixels(tag: String) {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                val bitmap = composeRule.onNodeWithTag(tag)
                    .captureNodeBitmap(captureComposeRoot(composeRule.activity))
                val xs = listOf(0, bitmap.width / 2, bitmap.width - 1)
                val ys = listOf(0, bitmap.height / 2, bitmap.height - 1)
                xs.flatMap { x -> ys.map { y -> bitmap.getPixel(x, y) } }.toSet().size > 1
            }.getOrDefault(false)
        }
    }
}
