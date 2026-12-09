package com.template.domain.media.model

import java.time.Instant

/** How a media item entered the app-owned (private) library. */
enum class MediaSource {
    /** Produced by the in-app CameraX camera. */
    CAMERA,

    /** Imported by copying bytes out of the system Photo Picker. */
    PICKED,
}

/**
 * A picture owned by the app, stored in private internal storage only.
 *
 * [ref] is an opaque store reference produced by the file store (absolute
 * paths are an implementation detail of `:core:files`; domain code must treat
 * it as an opaque token and pass it back to the file store for operations).
 * The UI layer may hand it to an image loader as a file path.
 */
data class MediaItem(
    val id: String,
    val ref: String,
    val mimeType: String,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val sizeBytes: Long,
    val createdAt: Instant,
    val source: MediaSource,
) {
    init {
        require(id.isNotBlank()) { "MediaItem id must not be blank" }
        require(ref.isNotBlank()) { "MediaItem ref must not be blank" }
        require(mimeType.startsWith("image/")) { "MediaItem mimeType must be an image type: $mimeType" }
        require(sizeBytes >= 0) { "MediaItem sizeBytes must not be negative" }
        require(widthPx == null || widthPx > 0) { "MediaItem widthPx must be positive" }
        require(heightPx == null || heightPx > 0) { "MediaItem heightPx must be positive" }
    }

    val isLandscape: Boolean get() = widthPx != null && heightPx != null && widthPx >= heightPx
}
