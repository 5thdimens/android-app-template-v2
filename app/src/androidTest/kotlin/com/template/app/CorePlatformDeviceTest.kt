package com.template.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.template.core.foundation.clipboard.ClipboardPort
import com.template.core.foundation.result.Result
import com.template.core.notifications.DialogActionRole
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.PendingDialogAction
import com.template.core.notifications.SnackbarAction
import com.template.core.notifications.SnackbarDuration
import com.template.core.notifications.UiText
import com.template.core.telemetry.RotatingFileSink
import com.template.core.telemetry.TelemetryLogger
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.FlashMode
import com.template.domain.camera.model.LensFacing
import com.template.domain.camera.port.CameraPreferencesPort
import com.template.domain.media.port.FileStorePort
import com.template.domain.remote.port.SessionTokenStore
import com.template.domain.settings.model.ThemeMode
import com.template.domain.settings.port.UserPreferencesPort
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Real-platform device coverage for core modules that are not all reachable
 * through a production screen: real ClipboardManager, AppFileStore
 * boundaries/traversal on the actual filesystem, rotating telemetry file sink
 * with PII scrubbing, real DataStore/token persistence, and the on-window
 * NotificationHost queue (FIFO, action once, non-dismissible back press).
 */
@RunWith(AndroidJUnit4::class)
class CorePlatformDeviceTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val koin get() = GlobalContext.get()

    @Before
    fun setUp() {
        runBlocking { koin.get<NotificationCenter>().clear() }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            koin.get<NotificationCenter>().hasActiveHost.value
        }
    }

    @After
    fun tearDown() {
        runBlocking { koin.get<NotificationCenter>().clear() }
        runBlocking { koin.get<ClipboardPort>().clear() }
    }

    private fun waitForText(text: String, timeoutMillis: Long = 10_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun clipboard_realManager_plainTextUnicodeLargeEmptyAndUriIntentNotCoerced() {
        val clipboard = koin.get<ClipboardPort>()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = context.getSystemService(ClipboardManager::class.java)

        assertTrue(clipboard.copyText("Hello 🌿", "e2e"))
        assertEquals("Hello 🌿", clipboard.getText())
        assertTrue(clipboard.hasText())
        val copiedItem = manager.primaryClip!!.getItemAt(0)
        assertNull(copiedItem.uri)
        assertNull(copiedItem.intent)

        val large = "外".repeat(50_000) + "x".repeat(50_000)
        assertTrue(clipboard.copyText(large, "large"))
        assertEquals(large, clipboard.getText())
        assertTrue(clipboard.hasText())

        assertTrue(clipboard.copyText("", "empty"))
        assertNull(clipboard.getText())
        assertFalse(clipboard.hasText())

        // URI-only and intent-only clips carry no direct text: never coerced.
        manager.setPrimaryClip(
            ClipData.newUri(
                context.contentResolver,
                "uri",
                Uri.parse("content://com.template.app.e2e.missing/document/1"),
            ),
        )
        assertNull(clipboard.getText())
        assertFalse(clipboard.hasText())

        manager.setPrimaryClip(
            ClipData.newIntent("intent", Intent("com.template.app.e2e.ACTION")),
        )
        assertNull(clipboard.getText())
        assertFalse(clipboard.hasText())

        clipboard.clear()
        assertNull(clipboard.getText())
        assertFalse(clipboard.hasText())
    }

    @Test
    fun fileStore_realFilesystem_imageImport_tempCapBoundaries_andPathConfinement() {
        val store = koin.get<FileStorePort>()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val filesDir = context.filesDir
        val tmpDir = File(filesDir, "tmp")
        val mediaDir = File(filesDir, "media")
        fun tempCount() = tmpDir.listFiles()?.size ?: 0
        val outsideMarker = File(filesDir, "outside-e2e-${System.nanoTime()}.txt")
            .apply { writeText("keep") }
        var tempBlobRef: String? = null
        var promotedRef: String? = null
        var storedImageRef: String? = null
        try {
            runBlocking {
                // Real image import + metadata inference.
                val bitmap = Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888)
                val png = ByteArrayOutputStream().use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    bitmap.recycle()
                    out.toByteArray()
                }
                val stored = (store.saveImageStream(
                    ByteArrayInputStream(png),
                    "image/png",
                ) as Result.Success).value
                storedImageRef = stored.ref
                assertEquals("image/png", stored.mimeType)
                assertEquals(4, stored.widthPx)
                assertEquals(3, stored.heightPx)
                val imageFile = File(stored.ref)
                assertTrue(imageFile.isFile)
                assertTrue(imageFile.canonicalPath.startsWith(mediaDir.canonicalPath))

                // Exact cap accepted, cap+1 rejected with no partial temp left.
                val exact = (store.saveStreamToTemp(
                    ByteArrayInputStream(ByteArray(16) { 7 }),
                    maxBytes = 16,
                ) as Result.Success).value
                tempBlobRef = exact.ref
                assertEquals(16L, exact.sizeBytes)
                assertNotNull(exact.sha256)
                assertTrue(File(exact.ref).canonicalPath.startsWith(tmpDir.canonicalPath))

                val beforeOver = tempCount()
                val over = store.saveStreamToTemp(
                    ByteArrayInputStream(ByteArray(17) { 7 }),
                    maxBytes = 16,
                )
                assertTrue(over is Result.Failure)
                assertEquals(beforeOver, tempCount())

                // Cap-aware promotion rejects a smaller caller cap, then the
                // originating cap (inclusive) succeeds into private media.
                assertTrue(
                    store.promoteTempBlob(exact.ref, "application/octet-stream", maxBytes = 15)
                        is Result.Failure,
                )
                val promoted = (store.promoteTempBlob(
                    exact.ref,
                    "application/octet-stream",
                    maxBytes = 16,
                ) as Result.Success).value
                promotedRef = promoted.ref
                assertEquals(16L, promoted.sizeBytes)
                assertTrue(File(promoted.ref).canonicalPath.startsWith(mediaDir.canonicalPath))

                // Paths outside media/tmp/survey are refused: reads fail typed,
                // deletes are idempotent no-ops and never touch the file.
                assertTrue(store.openReadStream(outsideMarker.absolutePath) is Result.Failure)
                assertTrue(store.openReadStream("$mediaDir/../${outsideMarker.name}") is Result.Failure)
                assertTrue(store.delete(outsideMarker.absolutePath) is Result.Success)
                assertTrue(store.delete("$mediaDir/../${outsideMarker.name}") is Result.Success)
                assertTrue(outsideMarker.exists())
            }
        } finally {
            runBlocking {
                promotedRef?.let { store.delete(it) }
                storedImageRef?.let { store.delete(it) }
                tempBlobRef?.let { store.delete(it) }
            }
            outsideMarker.delete()
            assertTrue(promotedRef == null || !File(promotedRef!!).exists())
            assertTrue(storedImageRef == null || !File(storedImageRef!!).exists())
        }
    }

    @Test
    fun telemetry_realRotatingFileSink_rotatesAndScrubsSecretsOnDevice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "telemetry-e2e-${System.nanoTime()}")
        val sink = RotatingFileSink(directory = dir, maxBytesPerFile = 320, maxFiles = 2)
        val logger = TelemetryLogger(sinks = listOf(sink), debuggable = true)
        try {
            repeat(8) { index ->
                logger.warn(
                    "CoreE2E",
                    "line $index email alice$index@example.com token=secret$index " +
                        "coord=45.5152, -122.6784 path=${context.filesDir}/media/photo.jpg",
                )
            }
            logger.error(
                "CoreE2E",
                "failure at 2026-12-09",
                IllegalStateException("password=hunter2"),
            )
            assertTrue(sink.flush())
            val files = sink.readAll()
            assertEquals("rotation should keep the configured max files", 2, files.size)
            val combined = files.joinToString("\n") { it.readText() }
            assertTrue(combined.contains("CoreE2E"))
            assertTrue(combined.contains("***"))
            assertTrue(combined.contains("java.lang.IllegalStateException"))
            assertFalse(combined.contains("alice0@example.com"))
            assertFalse(combined.contains("secret0"))
            assertFalse(combined.contains("45.5152, -122.6784"))
            assertFalse(combined.contains("photo.jpg"))
            assertFalse(combined.contains("hunter2"))
        } finally {
            sink.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun persistence_realDataStores_roundTripAndPersistFilesInsideSandbox() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = koin.get<UserPreferencesPort>()
        val cameraPrefs = koin.get<CameraPreferencesPort>()
        val tokens = koin.get<SessionTokenStore>()

        runBlocking {
            val originalPrefs = prefs.preferences.first()
            val originalCamera = cameraPrefs.config.first()
            val originalAccess = tokens.readAccessToken()
            val originalRefresh = tokens.readRefreshToken()
            try {
                assertTrue(prefs.setThemeMode(ThemeMode.DARK) is Result.Success)
                assertTrue(prefs.setOnboardingCompleted(true) is Result.Success)
                val loaded = prefs.preferences.first()
                assertEquals(ThemeMode.DARK, loaded.themeMode)
                assertTrue(loaded.onboardingCompleted)
                val prefsFile = File(context.filesDir, "datastore/user_prefs.preferences_pb")
                assertTrue(prefsFile.isFile)
                assertTrue(prefsFile.canonicalPath.startsWith(context.filesDir.canonicalPath))

                val targetCamera = CameraConfig(LensFacing.BACK, FlashMode.AUTO)
                assertTrue(cameraPrefs.updateConfig(targetCamera) is Result.Success)
                assertEquals(targetCamera, cameraPrefs.config.first())

                assertTrue(tokens.saveTokens("access-e2e-1", "refresh-e2e-1"))
                assertEquals("access-e2e-1", tokens.readAccessToken())
                assertEquals("refresh-e2e-1", tokens.readRefreshToken())
                assertTrue(tokens.saveTokens("access-e2e-2", null))
                assertEquals("access-e2e-2", tokens.readAccessToken())
                assertEquals("refresh-e2e-1", tokens.readRefreshToken())
                val tokensFile = File(context.filesDir, "datastore/session_tokens.preferences_pb")
                assertTrue(tokensFile.isFile)
                tokens.clearTokens()
                assertNull(tokens.readAccessToken())
                assertNull(tokens.readRefreshToken())
            } finally {
                prefs.setThemeMode(originalPrefs.themeMode)
                prefs.setOnboardingCompleted(originalPrefs.onboardingCompleted)
                cameraPrefs.updateConfig(originalCamera)
                if (originalAccess != null) {
                    tokens.saveTokens(originalAccess, originalRefresh)
                } else {
                    tokens.clearTokens()
                }
            }
        }
    }

    @Test
    fun notificationHost_realWindow_dialogFifoNonDismissibleBackAndSnackbarActionOnce() {
        val center = koin.get<NotificationCenter>()
        val clicked = mutableListOf<String>()

        center.dialog(
            title = UiText.Raw("First dialog"),
            message = UiText.Raw("One"),
            actions = listOf(
                PendingDialogAction(
                    id = "confirm-1",
                    label = UiText.Raw("Confirm one"),
                    role = DialogActionRole.CONFIRM,
                    onClick = { clicked += "confirm-1" },
                ),
                PendingDialogAction(
                    id = "dismiss-1",
                    label = UiText.Raw("Dismiss one"),
                    role = DialogActionRole.DISMISS,
                ),
            ),
            severity = NotificationSeverity.WARNING,
        )
        center.dialog(
            title = UiText.Raw("Second dialog"),
            message = UiText.Raw("Two"),
            actions = listOf(
                PendingDialogAction(
                    id = "confirm-2",
                    label = UiText.Raw("Confirm two"),
                    role = DialogActionRole.CONFIRM,
                    onClick = { clicked += "confirm-2" },
                ),
            ),
            dismissible = false,
        )

        waitForText("First dialog")
        assertTrue(composeRule.onAllNodesWithText("Second dialog").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("Confirm one").performClick()
        waitForText("Second dialog")
        assertEquals(listOf("confirm-1"), clicked)

        // Non-dismissible dialog ignores system back.
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        composeRule.waitForIdle()
        Thread.sleep(300)
        assertTrue(composeRule.onAllNodesWithText("Second dialog").fetchSemanticsNodes().isNotEmpty())
        composeRule.onNodeWithText("Confirm two").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Second dialog").fetchSemanticsNodes().isEmpty()
        }
        assertEquals(listOf("confirm-1", "confirm-2"), clicked)

        // Snackbars render strictly FIFO; the action callback fires once.
        var undoCount = 0
        center.snackbar(
            message = UiText.Raw("First snack"),
            action = SnackbarAction(UiText.Raw("Undo")) { undoCount++ },
            duration = SnackbarDuration.INDEFINITE,
            severity = NotificationSeverity.SUCCESS,
        )
        center.snackbar(
            message = UiText.Raw("Second snack"),
            duration = SnackbarDuration.SHORT,
        )
        waitForText("First snack")
        assertTrue(composeRule.onAllNodesWithText("Second snack").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("Undo").performClick()
        waitForText("Second snack")
        assertEquals(1, undoCount)
        assertTrue(composeRule.onAllNodesWithText("First snack").fetchSemanticsNodes().isEmpty())
    }
}
