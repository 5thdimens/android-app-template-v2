package com.template.core.clipboard

import android.app.Activity
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Hosts the clipboard tests in a resumed activity (Android 10+ read-focus rule). */
class ClipboardTestActivity : Activity()

@RunWith(AndroidJUnit4::class)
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
}
