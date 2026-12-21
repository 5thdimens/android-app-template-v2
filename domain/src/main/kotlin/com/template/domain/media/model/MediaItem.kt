package com.template.domain.media.model

import java.time.Instant
import java.util.Locale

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
 *
 * Invariants are enforced at construction so corrupt persistence rows are
 * quarantined by callers (`mapNotNull` on `toDomain()`) instead of reaching
 * the UI as broken images: [mimeType] must be a well-formed image type
 * (case-insensitive — some OEM pickers return `IMAGE/JPEG`), [sizeBytes]
 * must be positive, dimensions are both-present-or-both-absent, and
 * [createdAt] must not precede the epoch.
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
        require(id.isNotBlank() && id.trim() == id) { "MediaItem id must not be blank or padded" }
        require(ref.isNotBlank() && ref.trim() == ref) { "MediaItem ref must not be blank or padded" }
        require(mimeType.isWellFormedImageMime()) { "MediaItem mimeType must be an image type: $mimeType" }
        require(sizeBytes > 0) { "MediaItem sizeBytes must be positive" }
        require((widthPx == null) == (heightPx == null)) {
            "MediaItem dimensions must be both present or both absent"
        }
        require(widthPx == null || widthPx > 0) { "MediaItem widthPx must be positive" }
        require(heightPx == null || heightPx > 0) { "MediaItem heightPx must be positive" }
        require(!createdAt.isBefore(Instant.EPOCH)) { "MediaItem createdAt must not precede the epoch" }
    }

    val isLandscape: Boolean get() = widthPx != null && heightPx != null && widthPx >= heightPx
}

/**
 * Strict image-MIME check shared by the media models and import validation:
 * trims, lower-cases (locale-independent) and requires a non-empty subtype
 * (`image/jpeg`, `image/heic`, `image/x-icon`, …). Bare `"image/"` and
 * trailing junk are rejected. Internal to `:domain` model validation.
 */
internal fun String.isWellFormedImageMime(): Boolean {
    val normalized = trim().lowercase(Locale.ROOT)
    if (!normalized.startsWith("image/")) return false
    val subtype = normalized.removePrefix("image/")
    return subtype.isNotEmpty() &&
        subtype.all { it.isLetterOrDigit() || it == '.' || it == '+' || it == '-' } &&
        subtype.any { it.isLetterOrDigit() }
}
