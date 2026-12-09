package com.template.domain.media.model

/**
 * A file freshly written into the app-owned file store, before it is
 * registered as a [MediaItem] (metadata row) by the repository.
 *
 * [ref] is opaque to domain code — see [MediaItem.ref]. Same invariants as
 * [MediaItem]: well-formed image MIME (case-insensitive), positive size,
 * dimensions both-present-or-both-absent.
 */
data class StoredFile(
    val ref: String,
    val mimeType: String,
    val sizeBytes: Long,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
) {
    init {
        require(ref.isNotBlank() && ref.trim() == ref) { "StoredFile ref must not be blank or padded" }
        require(mimeType.isWellFormedImageMime()) { "StoredFile mimeType must be an image type: $mimeType" }
        require(sizeBytes > 0) { "StoredFile sizeBytes must be positive" }
        require((widthPx == null) == (heightPx == null)) {
            "StoredFile dimensions must be both present or both absent"
        }
        require(widthPx == null || widthPx > 0) { "StoredFile widthPx must be positive" }
        require(heightPx == null || heightPx > 0) { "StoredFile heightPx must be positive" }
    }
}
