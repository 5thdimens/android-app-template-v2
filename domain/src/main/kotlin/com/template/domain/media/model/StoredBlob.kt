package com.template.domain.media.model

import java.util.Locale

/**
 * A generic (non-image) private-store blob, e.g. a downloaded file waiting
 * for the caller to promote/register it. Unlike [StoredFile] this imposes no
 * image semantics: any well-formed MIME type is accepted and dimensions do
 * not apply. [mimeType] is normalised to lower case (locale-independent) so
 * downstream comparisons never depend on caller casing.
 *
 * [sha256] is the lower-case hex SHA-256 of the contents when the writer
 * computed one (the file store does for generic saves); null when unknown.
 */
data class StoredBlob(
    val ref: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String? = null,
) {
    init {
        require(ref.isNotBlank() && ref.trim() == ref) { "StoredBlob ref must not be blank or padded" }
        require(mimeType.isWellFormedMimeType()) { "StoredBlob mimeType must be well-formed: $mimeType" }
        require(sizeBytes > 0) { "StoredBlob sizeBytes must be positive" }
        require(sha256 == null || SHA256_REGEX.matches(sha256)) {
            "StoredBlob sha256 must be 64 lower-case hex chars"
        }
    }

    /** Normalised MIME type (construction guarantees well-formedness). */
    val normalizedMimeType: String = mimeType.trim().lowercase(Locale.ROOT)

    private companion object {
        val SHA256_REGEX = Regex("[0-9a-f]{64}")
    }
}

/**
 * Generic well-formed MIME check shared by blob validation and promotion:
 * `type/subtype` with token characters only (no parameters — callers pass
 * the bare media type). Bare `"application/"` and junk are rejected.
 */
internal fun String.isWellFormedMimeType(): Boolean {
    val normalized = trim().lowercase(Locale.ROOT)
    val slash = normalized.indexOf('/')
    if (slash <= 0 || slash != normalized.lastIndexOf('/') || slash == normalized.length - 1) {
        return false
    }
    fun String.isToken(): Boolean =
        isNotEmpty() && all { it.isLetterOrDigit() || it in "!#$%&'*+-.^_`|~" } &&
            any { it.isLetterOrDigit() }
    val subtype = normalized.substring(slash + 1)
    return normalized.substring(0, slash).isToken() && subtype.isToken()
}
