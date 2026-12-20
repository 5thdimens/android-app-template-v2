package com.template.core.clipboard

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Hosts the clipboard tests in a resumed activity (Android 10+ read-focus rule). */
class ClipboardTestActivity : Activity()

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class AndroidClipboardPortTest {

    @Test
    fun copy_get_has_clear_roundTrip() {
        ActivityScenario.launch(ClipboardTestActivity::class.java).use {
            val port = AndroidClipboardPort(ApplicationProvider.getApplicationContext())

            // Isolate from whatever the device clipboard currently holds.
            port.clear()
            assertFalse(port.hasText())
            assertNull(port.getText())

            assertTrue(port.copyText("hello clipboard", label = "test"))
            assertTrue(port.hasText())
            assertEquals("hello clipboard", port.getText())

            // A second copy replaces the first.
            assertTrue(port.copyText("second"))
            assertEquals("second", port.getText())

            port.clear()
            assertFalse(port.hasText())
            assertNull(port.getText())
        }
    }

    @Test
    fun unicodeWhitespaceAndNewlines_roundTripExactly() {
        ActivityScenario.launch(ClipboardTestActivity::class.java).use {
            val port = AndroidClipboardPort(ApplicationProvider.getApplicationContext())
            val samples = listOf(
                "emoji \uD83D\uDE00\uD83C\uDF89 accents café",
                "line one\nline two\r\nline three",
                "tabs\tand  double  spaces ",
                "RTL مرحبا بالعالم",
            )
            for (sample in samples) {
                assertTrue(port.copyText(sample))
                assertTrue(port.hasText())
                assertEquals(sample, port.getText())
            }
            port.clear()
        }
    }

    @Test
    fun emptyCopy_isTreatedAsNoText() {
        ActivityScenario.launch(ClipboardTestActivity::class.java).use {
            val port = AndroidClipboardPort(ApplicationProvider.getApplicationContext())
            port.clear()
            // copyText of "" must never throw; an empty clip carries no text,
            // so hasText/getText must agree with clear() (no text present).
            port.copyText("")
            assertFalse(port.hasText())
            assertNull(port.getText())
        }
    }

    @Test
    fun textAndUriItem_readsDirectTextOnly() {
        ActivityScenario.launch(ClipboardTestActivity::class.java).use {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val port = AndroidClipboardPort(context)
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            port.clear()
            // An item carrying both direct text and a content:// URI (the
            // shape other apps place): the direct text is returned
            // verbatim and the provider is never resolved for it.
            val item = ClipData.Item("direct text", null, null, Uri.parse("content://settings/system"))
            manager.setPrimaryClip(ClipData(ClipDescription("mixed", arrayOf("text/plain")), item))
            assertTrue(port.hasText())
            assertEquals("direct text", port.getText())
            port.clear()
        }
    }

    @Test
    fun uriOnlyClip_readsAsNoText_andNeverResolvesTheProvider() {
        ActivityScenario.launch(ClipboardTestActivity::class.java).use {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val port = AndroidClipboardPort(context)
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            port.clear()
            // content://settings/system exists on every device but serves
            // no text: coerceToText would fall back to the URI string
            // itself and report hasText() == true. Direct-text reads must
            // report no text instead, without opening the provider.
            manager.setPrimaryClip(
                ClipData.newUri(context.contentResolver, "uri", Uri.parse("content://settings/system")),
            )
            assertFalse(port.hasText())
            assertNull(port.getText())
            port.clear()
        }
    }

    @Test
    fun largeCopy_roundTripsExactly() {
        ActivityScenario.launch(ClipboardTestActivity::class.java).use {
            val port = AndroidClipboardPort(ApplicationProvider.getApplicationContext())
            val large = "a".repeat(100_000)
            assertTrue(port.copyText(large))
            assertEquals(large, port.getText())
            port.clear()
        }
    }

    @Test
    fun oversizedCopy_neverThrows() {
        ActivityScenario.launch(ClipboardTestActivity::class.java).use {
            val port = AndroidClipboardPort(ApplicationProvider.getApplicationContext())
            port.clear()
            // 2M chars exceeds what the platform clipboard can faithfully
            // parcel back on the SM-A015F (accepted on write, unreadable on
            // read); the port contract only promises never-throws, for the
            // copy and for every subsequent read.
            port.copyText("a".repeat(2_000_000))
            port.hasText()
            port.getText()
            port.clear()
            assertFalse(port.hasText())
            assertNull(port.getText())
        }
    }
}
