package com.template.uikit.component

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.core.app.ActivityOptionsCompat
import com.template.uikit.theme.Theme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class FieldInputsRegressionTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun setContent(content: @Composable () -> Unit) {
        composeRule.setContent {
            Theme { content() }
        }
    }

    private fun setRegistryContent(
        owner: ActivityResultRegistryOwner,
        content: @Composable () -> Unit,
    ) {
        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner.provides(owner)) {
                Theme { content() }
            }
        }
    }

    private fun dispatchResult(
        registry: RecordingActivityResultRegistry,
        launchIndex: Int,
        result: Any,
    ) {
        val requestCode = registry.launches[launchIndex].requestCode
        composeRule.runOnIdle {
            assertTrue(registry.dispatchResult(requestCode, result))
        }
    }

    @Test
    fun imagePhotoPicker_lateResultWhileDisabled_isIgnoredAndGuardRearms() {
        val owner = RecordingRegistryOwner()
        var enabled by mutableStateOf(true)
        val picked = mutableListOf<Any>()
        setRegistryContent(owner) {
            ImageField(
                model = null,
                onImagePicked = { picked += it },
                onRemove = {},
                enabled = enabled,
                emptyTitle = "No photo",
                emptySubtitle = "JPEG",
                attachedTitle = "Photo",
                attachedSubtitle = "Attached",
                takePhotoLabel = "Take photo",
                chooseFileLabel = "Choose photo",
                removeLabel = "Remove photo",
            )
        }

        composeRule.onNodeWithText("Choose photo").performClick()
        assertEquals(1, owner.registry.launches.size)
        assertTrue(owner.registry.launches[0].contract is ActivityResultContracts.PickVisualMedia)
        val late = Uri.parse("content://media/late-image")
        composeRule.runOnIdle { enabled = false }
        dispatchResult(owner.registry, launchIndex = 0, result = late)
        assertTrue("disabled result must not mutate the image", picked.isEmpty())

        composeRule.runOnIdle { enabled = true }
        composeRule.onNodeWithText("Choose photo").performClick()
        assertEquals("late result must release the launch guard", 2, owner.registry.launches.size)
        val accepted = Uri.parse("content://media/accepted-image")
        dispatchResult(owner.registry, launchIndex = 1, result = accepted)
        assertEquals(listOf<Any>(accepted), picked)
    }

    @Test
    fun imageCamera_lateResultWhileDisabled_isIgnoredAndGuardRearms() {
        val owner = RecordingRegistryOwner()
        var enabled by mutableStateOf(true)
        val picked = mutableListOf<Any>()
        setRegistryContent(owner) {
            ImageField(
                model = null,
                onImagePicked = { picked += it },
                onRemove = {},
                enabled = enabled,
                emptyTitle = "No photo",
                emptySubtitle = "JPEG",
                attachedTitle = "Photo",
                attachedSubtitle = "Attached",
                takePhotoLabel = "Take photo",
                chooseFileLabel = "Choose photo",
                removeLabel = "Remove photo",
            )
        }

        composeRule.onNodeWithText("Take photo").performClick()
        assertEquals(1, owner.registry.launches.size)
        assertTrue(owner.registry.launches[0].contract is ActivityResultContracts.TakePicturePreview)
        val late = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        composeRule.runOnIdle { enabled = false }
        dispatchResult(owner.registry, launchIndex = 0, result = late)
        assertTrue("disabled result must not mutate the image", picked.isEmpty())

        composeRule.runOnIdle { enabled = true }
        // Use the other launcher to prove the single shared guard was released.
        composeRule.onNodeWithText("Choose photo").performClick()
        assertEquals(2, owner.registry.launches.size)
        val accepted = Uri.parse("content://media/accepted-after-camera")
        dispatchResult(owner.registry, launchIndex = 1, result = accepted)
        assertEquals(listOf<Any>(accepted), picked)
    }

    @Test
    fun imageCamera_declaredButNotGranted_asksBeforeCapture() {
        val owner = RecordingRegistryOwner()
        var denied = 0
        setRegistryContent(owner) {
            ImageField(
                model = null,
                onImagePicked = {},
                onRemove = {},
                onCameraPermissionDenied = { denied++ },
                emptyTitle = "No photo",
                emptySubtitle = "JPEG",
                attachedTitle = "Photo",
                attachedSubtitle = "Attached",
                takePhotoLabel = "Take photo",
                chooseFileLabel = "Choose photo",
                removeLabel = "Remove photo",
            )
        }
        composeRule.runOnIdle {
            val app = composeRule.activity
            shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName)
                .requestedPermissions = arrayOf(Manifest.permission.CAMERA)
        }

        composeRule.onNodeWithText("Take photo").performClick()
        assertTrue(owner.registry.launches[0].contract is ActivityResultContracts.RequestPermission)
        dispatchResult(owner.registry, launchIndex = 0, result = false)
        composeRule.runOnIdle { assertEquals(1, denied) }

        composeRule.onNodeWithText("Take photo").performClick()
        dispatchResult(owner.registry, launchIndex = 1, result = true)
        composeRule.runOnIdle {
            assertTrue(owner.registry.launches[2].contract is ActivityResultContracts.TakePicturePreview)
        }
    }

    @Test
    fun imageCamera_permissionLaunchFailure_surfacesErrorAndRearmsGuard() {
        val owner = RecordingRegistryOwner()
        var launchErrors = 0
        setRegistryContent(owner) {
            ImageField(
                model = null,
                onImagePicked = {},
                onRemove = {},
                onLaunchError = { launchErrors++ },
                emptyTitle = "No photo",
                emptySubtitle = "JPEG",
                attachedTitle = "Photo",
                attachedSubtitle = "Attached",
                takePhotoLabel = "Take photo",
                chooseFileLabel = "Choose photo",
                removeLabel = "Remove photo",
            )
        }
        composeRule.runOnIdle {
            val app = composeRule.activity
            shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName)
                .requestedPermissions = arrayOf(Manifest.permission.CAMERA)
        }

        owner.registry.launchThrowable = IllegalStateException("launcher unavailable")
        composeRule.onNodeWithText("Take photo").performClick()
        assertEquals(1, launchErrors)

        owner.registry.launchThrowable = null
        composeRule.onNodeWithText("Choose photo").performClick()
        assertEquals(1, owner.registry.launches.size)
        assertTrue(owner.registry.launches[0].contract is ActivityResultContracts.PickVisualMedia)
    }

    @Test
    fun fileField_lateResultWhileDisabled_skipsCallbackAndUriPermissionThenRearms() {
        val owner = RecordingRegistryOwner()
        var enabled by mutableStateOf(true)
        val picked = mutableListOf<Uri>()
        lateinit var context: Context
        setRegistryContent(owner) {
            context = LocalContext.current
            FileField(
                fileName = null,
                onFilePicked = { picked += it },
                onRemove = {},
                enabled = enabled,
                emptyTitle = "No document",
                emptySubtitle = "PDF",
                chooseFileLabel = "Choose document",
                removeLabel = "Remove document",
            )
        }

        composeRule.onNodeWithText("Choose document").performClick()
        assertEquals(1, owner.registry.launches.size)
        assertTrue(owner.registry.launches[0].contract is ActivityResultContracts.OpenDocument)
        val late = Uri.parse("content://documents/late")
        composeRule.runOnIdle { enabled = false }
        dispatchResult(owner.registry, launchIndex = 0, result = late)
        assertTrue("disabled result must not mutate the file", picked.isEmpty())
        assertTrue(
            "disabled result must not persist a URI grant",
            context.contentResolver.persistedUriPermissions.none { it.uri == late },
        )

        composeRule.runOnIdle { enabled = true }
        composeRule.onNodeWithText("Choose document").performClick()
        assertEquals("late result must release the launch guard", 2, owner.registry.launches.size)
        val accepted = Uri.parse("content://documents/accepted")
        dispatchResult(owner.registry, launchIndex = 1, result = accepted)
        assertEquals(listOf(accepted), picked)
        val permissions = context.contentResolver.persistedUriPermissions
        assertTrue(permissions.none { it.uri == late })
        assertTrue(permissions.any { it.uri == accepted && it.isReadPermission })
    }

    @Test
    fun otpImeNext_movesExactlyOneBox() {
        setContent {
            OtpField(value = "", onValueChange = {}, length = 4, label = "Code")
        }
        val boxes = composeRule.onAllNodes(hasSetTextAction())
        assertEquals(4, boxes.fetchSemanticsNodes().size)
        boxes[0].performClick()
        boxes[0].performImeAction()
        composeRule.waitForIdle()
        assertOnlyFocused(boxes, expectedIndex = 1)
    }

    @Test
    fun keyboardHandler_defaultRetainsCallbackAndDefaultAction() {
        verifyKeyboardHandler(runDefaultAction = null, expectedDefaultCalls = 1)
    }

    @Test
    fun keyboardHandler_optOutRetainsCallbackButSkipsDefaultAction() {
        verifyKeyboardHandler(runDefaultAction = false, expectedDefaultCalls = 0)
    }

    @Test
    fun otpDeleteFirstOccupiedBox_keepsFocusOnFirst() {
        verifyOccupiedDeletion(startIndex = 0, expectedFocusIndex = 0, expectedValue = "234")
    }

    @Test
    fun otpDeleteMiddleOccupiedBox_retreatsOneBox() {
        verifyOccupiedDeletion(startIndex = 1, expectedFocusIndex = 0, expectedValue = "134")
    }

    @Test
    fun otpDeleteLastOccupiedBox_retreatsOneBox() {
        verifyOccupiedDeletion(startIndex = 3, expectedFocusIndex = 2, expectedValue = "123")
    }

    @Test
    fun otpBoxes_exposePositionalNamesAndKeepEditableValueSemantics() {
        setContent {
            OtpField(value = "12", onValueChange = {}, length = 3, label = "Verification")
        }
        val nodes = composeRule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
        assertEquals(
            listOf(
                listOf("Verification, digit 1 of 3"),
                listOf("Verification, digit 2 of 3"),
                listOf("Verification, digit 3 of 3"),
            ),
            nodes.map { it.config[SemanticsProperties.ContentDescription] },
        )
        nodes.forEach { assertTrue(it.config.contains(SemanticsProperties.EditableText)) }
    }

    @Test
    fun otpBoxes_withoutLabel_exposePositionalNames() {
        setContent {
            OtpField(value = "", onValueChange = {}, length = 2)
        }
        assertEquals(
            listOf(listOf("Digit 1 of 2"), listOf("Digit 2 of 2")),
            composeRule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
                .map { it.config[SemanticsProperties.ContentDescription] },
        )
    }

    @Test
    fun tagInput_visibleLabelAndPlaceholder_shareInputSemantics() {
        setContent {
            TagInput(
                tags = emptyList(),
                onTagsChange = {},
                text = "",
                onTextChange = {},
                label = "Tags",
                placeholder = "Add tag",
                removeTagContentDescription = "Remove tag",
            )
        }
        val input = composeRule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().single()
        assertEquals(listOf("Tags"), input.config[SemanticsProperties.ContentDescription])
        assertEquals("Add tag", input.config[SemanticsProperties.HintText])
        assertTrue(input.config.contains(SemanticsProperties.EditableText))
    }

    @Test
    fun attachmentPillLabels_areNamesOnTheActualClickableNodes() {
        setContent {
            Column {
                ImageField(
                    model = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888),
                    onImagePicked = {},
                    onRemove = {},
                    emptyTitle = "No photo",
                    emptySubtitle = "JPEG",
                    attachedTitle = "Photo",
                    attachedSubtitle = "Attached",
                    takePhotoLabel = "Take photo",
                    chooseFileLabel = "Choose photo",
                    removeLabel = "Remove photo",
                )
                FileField(
                    fileName = "notes.pdf",
                    onFilePicked = {},
                    onRemove = {},
                    emptyTitle = "No document",
                    emptySubtitle = "PDF",
                    chooseFileLabel = "Choose document",
                    removeLabel = "Remove document",
                )
            }
        }
        listOf(
            "Take photo",
            "Choose photo",
            "Remove photo",
            "Choose document",
            "Remove document",
        ).forEach { label ->
            val node = composeRule.onAllNodes(hasClickAction() and hasText(label))
                .fetchSemanticsNodes().single()
            assertEquals(Role.Button, node.config[SemanticsProperties.Role])
            assertEquals(
                listOf(label),
                node.config[SemanticsProperties.Text].map { it.text },
            )
        }
    }

    @Test
    fun parseHexColor_rejectsNonAsciiDigits() {
        assertNull(parseHexColor("#１２３"))
        assertNull(parseHexColor("#１２３ABC"))
        assertNull(parseHexColor("#١٢٣"))
        assertNull(parseHexColor("#١٢٣ABC"))
        assertNull(parseHexColor("#１２٣ABC"))
    }

    private fun verifyKeyboardHandler(
        runDefaultAction: Boolean?,
        expectedDefaultCalls: Int,
    ) {
        var handler: KeyboardActionHandler? = null
        var callbackCalls = 0
        var defaultCalls = 0
        setContent {
            handler = if (runDefaultAction == null) {
                // Deliberately omit the flag: this locks the shared default.
                rememberKeyboardActionHandler(onImeAction = { callbackCalls++ })
            } else {
                rememberKeyboardActionHandler(
                    onImeAction = { callbackCalls++ },
                    runDefaultAction = runDefaultAction,
                )
            }
        }
        composeRule.runOnIdle {
            handler!!.onKeyboardAction { defaultCalls++ }
        }
        assertEquals(1, callbackCalls)
        assertEquals(expectedDefaultCalls, defaultCalls)
    }

    private fun verifyOccupiedDeletion(
        startIndex: Int,
        expectedFocusIndex: Int,
        expectedValue: String,
    ) {
        var value by mutableStateOf("1234")
        setContent {
            OtpField(
                value = value,
                onValueChange = { value = it },
                length = 4,
                label = "Code",
            )
        }
        val boxes = composeRule.onAllNodes(hasSetTextAction())
        assertEquals(4, boxes.fetchSemanticsNodes().size)
        boxes[startIndex].performClick()
        boxes[startIndex].assertIsFocused()
        boxes[startIndex].performTextClearance()
        composeRule.waitUntil(timeoutMillis = 5_000) { value == expectedValue }
        composeRule.waitForIdle()
        assertEquals(expectedValue, value)
        assertOnlyFocused(boxes, expectedFocusIndex)
    }

    private fun assertOnlyFocused(
        boxes: androidx.compose.ui.test.SemanticsNodeInteractionCollection,
        expectedIndex: Int,
    ) {
        val count = boxes.fetchSemanticsNodes().size
        for (index in 0 until count) {
            if (index == expectedIndex) {
                boxes[index].assertIsFocused()
            } else {
                boxes[index].assertIsNotFocused()
            }
        }
    }
}

private data class RecordedLaunch(
    val requestCode: Int,
    val contract: ActivityResultContract<*, *>,
    val input: Any?,
)

private class RecordingActivityResultRegistry : ActivityResultRegistry() {
    val launches = mutableListOf<RecordedLaunch>()
    var launchThrowable: Throwable? = null

    override fun <I, O> onLaunch(
        requestCode: Int,
        contract: ActivityResultContract<I, O>,
        input: I,
        options: ActivityOptionsCompat?,
    ) {
        launchThrowable?.let { throw it }
        launches += RecordedLaunch(requestCode, contract, input)
    }
}

private class RecordingRegistryOwner : ActivityResultRegistryOwner {
    val registry = RecordingActivityResultRegistry()

    override val activityResultRegistry: ActivityResultRegistry
        get() = registry
}
