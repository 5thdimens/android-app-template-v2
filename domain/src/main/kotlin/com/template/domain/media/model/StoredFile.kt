package com.template.domain.media.model

/**
 * A file freshly written into the app-owned file store, before it is
 * registered as a [MediaItem] (metadata row) by the repository.
 *
 * [ref] is opaque to domain code — see [MediaItem.ref].
 */
data class StoredFile(
    val ref: String,
    val mimeType: String,
    val sizeBytes: Long,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
) {
    init {
        require(ref.isNotBlank()) { "StoredFile ref must not be blank" }
        require(mimeType.startsWith("image/")) { "StoredFile mimeType must be an image type: $mimeType" }
        require(sizeBytes >= 0) { "StoredFile sizeBytes must not be negative" }
        require(widthPx == null || widthPx > 0) { "StoredFile widthPx must be positive" }
        require(heightPx == null || heightPx > 0) { "StoredFile heightPx must be positive" }
    }
}
