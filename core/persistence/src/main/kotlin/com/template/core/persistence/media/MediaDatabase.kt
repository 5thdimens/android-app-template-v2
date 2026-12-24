package com.template.core.persistence.media

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.template.core.foundation.log.Logger

/**
 * App database (v1). Lives in private internal storage
 * (`databases/media.db`) — metadata never leaves the sandbox.
 *
 * WAL journal mode lets background writes (imports, prune) proceed while the
 * grid reads. Schema is exported to `schemas/` (see `room.schemaLocation`)
 * so future migrations are versioned and testable; v1 has none yet.
 *
 * **Corruption policy (pass 36, resolves the pass-8 deferral):
 * fail loud, preserve files.** The platform SQLite open path DELETEs
 * a corrupt file and recreates an empty database (verified: garbage
 * in, valid empty DB out) — a fresh empty DB would then make the
 * repository's orphan sweep delete every user photo as an "orphan".
 * Two defenses: (1) [create] validates the SQLite header BEFORE Room
 * opens anything and logs a loud ERROR on mismatch (it does not
 * throw — a throwing DI singleton would crash-loop the app at
 * startup instead of surfacing a typed library failure); (2) the
 * repository sweep refuses mass orphan deletion against an empty
 * row set. Mid-file corruption with a valid header throws at query
 * time and surfaces typed (`ERR_MEDIA_OBSERVE_FAILED`) after retries.
 * Recovery is support-side (the corrupt file was preserved until the
 * platform replaced it; index rebuild from files is a future
 * feature, not silent policy).
 */
@Database(
    entities = [MediaEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class MediaDatabase : RoomDatabase() {

    abstract fun mediaDao(): MediaDao

    /**
     * True once this install has lost database rows (bad header, or
     * [rememberDatabaseLoss]). Persisted, because files that lost their rows
     * stay unowned after new rows arrive; the orphan sweep must never
     * delete them.
     */
    var recreatedAfterCorruption: Boolean = false
        internal set

    private var lossMarker: java.io.File? = null

    fun rememberDatabaseLoss() {
        recreatedAfterCorruption = true
        lossMarker?.let { marker ->
            runCatching {
                marker.parentFile?.mkdirs()
                marker.createNewFile()
            }
        }
    }

    companion object {

        private const val DATABASE_NAME = "media.db"
        private const val TAG = "MediaDatabase"
        private val SQLITE_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

        /**
         * Builds the database. A bad SQLite header is logged at ERROR
         * (loud, support-visible) but does not throw here: throwing
         * from the Koin singleton would crash-loop at startup
         * instead of surfacing a typed repository failure. File
         * preservation after a platform recreation is the sweep
         * mass-orphan guard's job (see class KDoc).
         * The header probe is a single 16-byte read (the Koin singleton
         * resolves lazily on first repository use, off the launch path).
         */
        fun create(context: Context, logger: Logger? = null): MediaDatabase {
            val appContext = context.applicationContext
            val dbFile = appContext.getDatabasePath(DATABASE_NAME)
            val headerCorrupt =
                dbFile.isFile && dbFile.length() > 0L && !hasSqliteHeader(dbFile)
            if (headerCorrupt) {
                logger?.error(
                    TAG,
                    "Media database file is corrupt (bad SQLite header): $DATABASE_NAME; " +
                        "library files are preserved by the sweep guard",
                )
            }
            return Room.databaseBuilder(
                appContext,
                MediaDatabase::class.java,
                DATABASE_NAME,
            )
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
                .also {
                    val marker = java.io.File(dbFile.path + ".rows-lost")
                    it.lossMarker = marker
                    it.recreatedAfterCorruption = marker.exists()
                    if (headerCorrupt) it.rememberDatabaseLoss()
                }
        }

        private fun hasSqliteHeader(file: java.io.File): Boolean = runCatching {
            file.inputStream().use { input ->
                val header = ByteArray(SQLITE_HEADER.size)
                input.read(header) == SQLITE_HEADER.size &&
                    header.contentEquals(SQLITE_HEADER)
            }
        }.getOrDefault(false)
    }
}
