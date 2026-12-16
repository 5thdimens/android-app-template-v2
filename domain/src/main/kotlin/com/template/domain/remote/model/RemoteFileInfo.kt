package com.template.domain.remote.model

/**
 * Server-side description of an uploaded file, as mapped from the wire DTO
 * by `:data`. All fields except [id] are optional because upload responses
 * vary by backend; [downloadUrl] is an opaque server URL (never logged —
 * it may carry signed query parameters).
 */
data class RemoteFileInfo(
    val id: String,
    val name: String? = null,
    val sizeBytes: Long? = null,
    val mimeType: String? = null,
    val downloadUrl: String? = null,
) {
    init {
        require(id.isNotBlank() && id.trim() == id) { "RemoteFileInfo id must not be blank or padded" }
        require(sizeBytes == null || sizeBytes > 0) { "RemoteFileInfo sizeBytes must be positive" }
    }
}
