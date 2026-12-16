package com.template.domain

import com.template.domain.media.model.StoredBlob
import com.template.domain.remote.model.RemoteFileInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoredBlobTest {

    private val sha = "a".repeat(64)

    @Test
    fun validBlob_normalizesMimeCase() {
        val blob = StoredBlob(
            ref = "private://tmp/blob.bin",
            mimeType = "Application/PDF",
            sizeBytes = 42,
            sha256 = sha,
        )
        assertEquals("application/pdf", blob.normalizedMimeType)
        assertEquals(sha, blob.sha256)
    }

    @Test
    fun blob_rejectsBlankRefBadMimeNonPositiveSizeAndBadSha() {
        assertInvalid { StoredBlob(ref = " ", mimeType = "text/plain", sizeBytes = 1) }
        assertInvalid { StoredBlob(ref = " padded", mimeType = "text/plain", sizeBytes = 1) }
        assertInvalid { StoredBlob(ref = "x", mimeType = "not-a-mime", sizeBytes = 1) }
        assertInvalid { StoredBlob(ref = "x", mimeType = "text/", sizeBytes = 1) }
        assertInvalid { StoredBlob(ref = "x", mimeType = "/plain", sizeBytes = 1) }
        assertInvalid { StoredBlob(ref = "x", mimeType = "text/plain", sizeBytes = 0) }
        assertInvalid { StoredBlob(ref = "x", mimeType = "text/plain", sizeBytes = 1, sha256 = "AB12") }
        assertInvalid {
            StoredBlob(ref = "x", mimeType = "text/plain", sizeBytes = 1, sha256 = "A".repeat(64))
        }
    }

    @Test
    fun blob_acceptsCommonGenericTypes() {
        listOf("application/octet-stream", "application/pdf", "text/plain;".removeSuffix(";"))
            .forEach { mime ->
                StoredBlob(ref = "x", mimeType = mime, sizeBytes = 1)
            }
        StoredBlob(ref = "x", mimeType = "application/vnd.openxmlformats-officedocument", sizeBytes = 1)
    }

    @Test
    fun remoteFileInfo_rejectsBlankIdAndNonPositiveSize() {
        RemoteFileInfo(id = "f1", sizeBytes = 10)
        assertInvalid { RemoteFileInfo(id = " ") }
        assertInvalid { RemoteFileInfo(id = " f1") }
        assertInvalid { RemoteFileInfo(id = "f1", sizeBytes = 0) }
    }

    private fun assertInvalid(block: () -> Unit) {
        try {
            block()
            org.junit.Assert.fail("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.isNullOrBlank().not())
        }
    }
}
