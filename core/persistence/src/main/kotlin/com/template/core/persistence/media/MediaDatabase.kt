package com.template.core.persistence.media

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * App database (v1). Lives in private internal storage
 * (`databases/media.db`) — metadata never leaves the sandbox.
 *
 * WAL journal mode lets background writes (imports, prune) proceed while the
 * grid reads. Schema is exported to `schemas/` (see `room.schemaLocation`)
 * so future migrations are versioned and testable; v1 has none yet.
 */
@Database(
    entities = [MediaEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class MediaDatabase : RoomDatabase() {

    abstract fun mediaDao(): MediaDao

    companion object {
        fun create(context: Context): MediaDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                MediaDatabase::class.java,
                "media.db",
            )
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}
