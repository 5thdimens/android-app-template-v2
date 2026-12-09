package com.template.core.persistence.media

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Room row for one app-owned media item.
 *
 * [ref] is the opaque private-storage reference from `:core:files`
 * (absolute path under `filesDir`); the photo bytes never enter the DB.
 * [source] stores [com.template.domain.media.model.MediaSource] by name.
 */
@Entity(tableName = "media_items")
data class MediaEntity(
    @PrimaryKey val id: String,
    val ref: String,
    val mimeType: String,
    val widthPx: Int?,
    val heightPx: Int?,
    val sizeBytes: Long,
    /** Epoch milliseconds (UTC). Newest-first ordering is by this column. */
    val createdAtEpochMs: Long,
    val source: String,
)
