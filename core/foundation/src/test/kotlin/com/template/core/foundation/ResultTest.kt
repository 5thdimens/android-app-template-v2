package com.template.core.foundation

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.Result
import com.template.core.foundation.result.orThrow
import com.template.core.foundation.result.runCatchingAppErrorAsync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResultTest {
    private val businessError = AppError.Business(
        code = "BIZ_TEST",
        message = "test failure",
        userFacingKey = "error_test",
    )

    @Test
    fun `success maps and folds`() {
        var folded: String? = null
        Result.success(2)
            .map { it * 3 }
            .fold(onSuccess = { folded = "v=$it" }, onFailure = { folded = "e" })
        assertEquals("v=6", folded)
    }

    @Test
    fun `failure propagates through map and flatMap untouched`() {
        val result: Result<Int> = Result.Failure(businessError)
        assertEquals(businessError, result.map { it + 1 }.errorOrNull())
        assertEquals(businessError, result.flatMap { Result.success(it) }.errorOrNull())
        assertNull(result.getOrNull())
    }

    @Test
    fun `orThrow unwraps success and throws failure`() {
        assertEquals(1, Result.success(1).orThrow())
        assertTrue(
            runCatching { Result.failure<Int>(businessError).orThrow() }.exceptionOrNull() is IllegalStateException,
        )
    }

    @Test
    fun `runCatchingAppErrorAsync rethrows CancellationException`() = runTest {
        var propagated = false
        try {
            runCatchingAppErrorAsync(errorFactory = { AppError.Unknown(message = "x") }) {
                throw CancellationException("cancelled")
            }
        } catch (e: CancellationException) {
            propagated = true
        }
        assertTrue(propagated)
    }

    @Test
    fun `fromThrowable classifies as System error`() {
        val error = AppError.fromThrowable(IllegalStateException("boom"), AppError.Subsystem.FILES)
        assertTrue(error is AppError.System)
        assertEquals("ERR_SYSTEM_ILLEGALSTATEEXCEPTION", error.code)
        assertEquals(AppError.Subsystem.FILES, (error as AppError.System).subsystem)
    }
}
