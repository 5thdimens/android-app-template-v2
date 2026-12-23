package com.template.domain

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.Result
import com.template.domain.media.model.StoredBlob
import com.template.domain.remote.port.RemoteFilePort
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source-compatibility and fail-closed defaults for the file-store port. */
class FileStorePortContractTest {

    @Test
    fun capAwarePromotion_defaultCapDelegatesToLegacyTwoArgImplementer() = runTest {
        val expected = StoredBlob(
            ref = "private://media/promoted.bin",
            mimeType = "application/octet-stream",
            sizeBytes = 42,
        )
        val store = FakeFileStorePort().apply {
            promoteBlobResult = Result.Success(expected)
        }

        val result = store.promoteTempBlob(
            "private://tmp/blob.bin",
            "application/octet-stream",
            maxBytes = RemoteFilePort.DEFAULT_MAX_BYTES,
        )

        assertTrue(result is Result.Success)
        assertEquals(expected, (result as Result.Success).value)
        assertEquals("the compatibility default must call the legacy override", 1, store.promoteBlobCalls)
    }

    @Test
    fun capAwarePromotion_legacyImplementerRejectsUnsupportedCustomCap() = runTest {
        val store = FakeFileStorePort().apply {
            promoteBlobResult = Result.Success(
                StoredBlob(
                    ref = "private://media/promoted.bin",
                    mimeType = "application/octet-stream",
                    sizeBytes = 42,
                ),
            )
        }

        val result = store.promoteTempBlob(
            "private://tmp/blob.bin",
            "application/octet-stream",
            maxBytes = 42,
        )

        assertTrue(result is Result.Failure)
        assertEquals("ERR_FILE_CAP_UNSUPPORTED", (result as Result.Failure).error.code)
        assertEquals("an unenforceable cap must not reach legacy promotion", 0, store.promoteBlobCalls)
    }

    @Suppress("DEPRECATION")
    @Test
    fun legacyExists_defaultKeepsListingAnswerAndFailsClosedOnFailure() = runTest {
        val store = FakeFileStorePort()
        assertFalse(store.exists("private://media/missing.jpg"))

        store.listResult = Result.Failure(
            AppError.System(
                code = "ERR_FILE_IO_FAILED",
                message = "listing failed",
                subsystem = AppError.Subsystem.FILES,
            ),
        )

        assertTrue("listing uncertainty must not become proven absence", store.exists("private://media/missing.jpg"))
    }

    @Test
    fun sameFile_defaultIsReflexiveAndFailClosedForDifferentRefs() = runTest {
        val store = FakeFileStorePort()

        assertTrue(store.sameFile("private://media/a.jpg", "private://media/a.jpg") is Result.Success)
        assertTrue(store.sameFile("private://media/a.jpg", "private://media/b.jpg") is Result.Failure)
    }

    @Test
    fun existsResult_defaultListingMissIsUnknownNotProvenAbsence() = runTest {
        val result = FakeFileStorePort().existsResult("private://media/missing.jpg")

        assertTrue(result is Result.Failure)
        assertEquals("ERR_FILE_EXISTENCE_UNKNOWN", (result as Result.Failure).error.code)
    }

    @Test
    fun existsResult_defaultListingFailureIsPropagated() = runTest {
        val store = FakeFileStorePort().apply {
            listResult = Result.Failure(
                AppError.System(
                    code = "ERR_FILE_IO_FAILED",
                    message = "listing failed",
                    subsystem = AppError.Subsystem.FILES,
                ),
            )
        }

        val result = store.existsResult("private://media/missing.jpg")

        assertTrue(result is Result.Failure)
        assertEquals("ERR_FILE_IO_FAILED", (result as Result.Failure).error.code)
    }
}
