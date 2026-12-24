package com.template.core.persistence.media

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.template.core.foundation.log.Logger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Corrupt-DB policy lock-in (pass 36): a bad SQLite header is logged
 * LOUDLY at create time (support-visible) without throwing (a throwing
 * DI singleton would crash-loop startup), and the corrupt file is
 * left untouched by the guard itself. File preservation after any
 * platform recreation is enforced by the repository sweep guard
 * (see MediaRepositoryImplTest in :data).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class MediaDatabaseCorruptionTest {

    private class RecordingLogger : Logger {
        val errors = mutableListOf<String>()

        override fun verbose(tag: String, message: String, throwable: Throwable?) = Unit
        override fun debug(tag: String, message: String, throwable: Throwable?) = Unit
        override fun info(tag: String, message: String, throwable: Throwable?) = Unit
        override fun warn(tag: String, message: String, throwable: Throwable?) = Unit

        override fun error(tag: String, message: String, throwable: Throwable?) {
            errors.add(message)
        }
    }

    private lateinit var context: Context
    private lateinit var dbFile: File

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        dbFile = context.getDatabasePath("media.db")
        dbFile.parentFile?.mkdirs()
        File(dbFile.path + "-wal").delete()
        File(dbFile.path + "-shm").delete()
        File(dbFile.path + "-journal").delete()
    }

    @After
    fun teardown() {
        dbFile.delete()
        File(dbFile.path + "-wal").delete()
        File(dbFile.path + "-shm").delete()
        File(dbFile.path + "-journal").delete()
    }

    @Test
    fun corruptHeader_logsErrorLoudlyAndLeavesFileUntouched() {
        dbFile.writeBytes(ByteArray(512) { 0x5A })
        val logger = RecordingLogger()

        val db = MediaDatabase.create(context, logger)
        try {
            assertTrue(
                "expected a loud corrupt-header log, got ${logger.errors}",
                logger.errors.any { it.contains("corrupt", ignoreCase = true) },
            )
            assertTrue("corrupt file must be preserved by the guard", dbFile.isFile)
            assertTrue(
                "guard must not modify the corrupt file",
                dbFile.readBytes().all { it == 0x5A.toByte() },
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun rowLoss_isStillKnownToTheNextInstance() {
        dbFile.writeBytes(ByteArray(512) { 0x5A })
        MediaDatabase.create(context).close()
        dbFile.delete()

        val next = MediaDatabase.create(context)
        try {
            assertTrue(next.recreatedAfterCorruption)
        } finally {
            next.close()
        }
    }

    @Test
    fun validHeader_logsNoCorruptionError() {
        // A real SQLite file header (created by Room itself on first
        // open — Room is lazy, so force a query) must not trip the
        // guard on the next create.
        val logger = RecordingLogger()
        val db = MediaDatabase.create(context, logger)
        runBlocking { db.mediaDao().observeAll().first() }
        db.close()
        logger.errors.clear()

        assertTrue(dbFile.isFile)
        MediaDatabase.create(context, logger).close()
        assertTrue(
            "valid header must not log corruption, got ${logger.errors}",
            logger.errors.none { it.contains("corrupt", ignoreCase = true) },
        )
    }
}
