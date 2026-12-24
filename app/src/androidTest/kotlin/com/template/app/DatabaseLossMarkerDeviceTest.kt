package com.template.app

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.template.core.persistence.media.MediaDatabase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * On-device verification that DB-loss knowledge persists across database
 * instances/processes on the real app filesystem (isolated cache path, so the
 * production database is untouched): header corruption or a remembered loss
 * writes `<db>.rows-lost`, and a later instance reads it back.
 */
@RunWith(AndroidJUnit4::class)
class DatabaseLossMarkerDeviceTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun rowsLostMarker_survivesNewDatabaseInstances_andCorruptHeaderCreatesIt() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(base.cacheDir, "db-loss-e2e-${System.nanoTime()}").apply { mkdirs() }
        val dbFile = File(dir, "media.db")
        // Isolate MediaDatabase.create away from the real app database.
        val isolated = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getDatabasePath(name: String): File = dbFile
        }
        val marker = File(dbFile.path + ".rows-lost")
        try {
            val fresh = MediaDatabase.create(isolated)
            try {
                assertFalse("fresh DB with no marker is not loss-flagged", fresh.recreatedAfterCorruption)
            } finally {
                fresh.close()
            }
            assertFalse(marker.exists())

            // The repository's runtime callback writes the persistent marker.
            val remembered = MediaDatabase.create(isolated)
            try {
                remembered.rememberDatabaseLoss()
                assertTrue(remembered.recreatedAfterCorruption)
            } finally {
                remembered.close()
            }
            assertTrue("rememberDatabaseLoss must create the marker file", marker.isFile)

            val nextProcess = MediaDatabase.create(isolated)
            try {
                assertTrue(
                    "a later DB instance must still know about row loss",
                    nextProcess.recreatedAfterCorruption,
                )
            } finally {
                nextProcess.close()
            }

            // Corrupt header path: marker is recreated before Room can open.
            marker.delete()
            dbFile.writeBytes(ByteArray(512) { 0x5A })
            val corrupt = MediaDatabase.create(isolated)
            try {
                assertTrue(corrupt.recreatedAfterCorruption)
            } finally {
                corrupt.close()
            }
            assertTrue("corrupt header must persist the loss marker", marker.isFile)
        } finally {
            dir.deleteRecursively()
        }
    }
}
