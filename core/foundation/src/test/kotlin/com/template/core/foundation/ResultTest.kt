package com.template.core.foundation

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.Result
import com.template.core.foundation.result.orThrow
import com.template.core.foundation.result.runCatchingAppError
import com.template.core.foundation.result.runCatchingAppErrorAsync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
    fun `runCatchingAppError maps exception, success and cancellation`() {
        val ok = runCatchingAppError(errorFactory = { AppError.Unknown(message = "x") }) { 42 }
        assertEquals(42, (ok as Result.Success).value)

        val failed = runCatchingAppError(errorFactory = {
            AppError.Unknown(code = "ERR_X", message = "mapped")
        }) { throw IllegalStateException("boom") }
        assertEquals("ERR_X", (failed as Result.Failure).error.code)

        var propagated = false
        try {
            runCatchingAppError(errorFactory = { AppError.Unknown(message = "x") }) {
                throw CancellationException("cancelled")
            }
        } catch (e: CancellationException) {
            propagated = true
        }
        assertTrue(propagated)
    }

    @Test
    fun `map transform exceptions propagate as programming errors`() {
        // Documented contract: transforms are programmer code; a throwing
        // transform is a bug, not a domain failure (boundaries wrap with
        // runCatchingAppError*).
        val thrown = runCatching {
            Result.success(1).map { throw IllegalArgumentException("bad transform") }
        }.exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException)
    }

    @Test
    fun `equal errors compare equal despite random correlation ids`() {
        val a = AppError.Business(code = "B", message = "m", userFacingKey = "k")
        val b = AppError.Business(code = "B", message = "m", userFacingKey = "k")
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
    }

    @Test
    fun `fromThrowable sanitizes message to class name only`() {
        val error = AppError.fromThrowable(
            IllegalStateException("secret /data/user/0/com.template path"),
            AppError.Subsystem.FILES,
        )
        assertEquals("IllegalStateException", error.message)
    }

    @Test
    fun `dispatcher default is constructible on pure JVM without Main`() {
        // This suite runs on the JVM (no Dispatchers.Main service): merely
        // touching DispatcherProvider.Default must not poison the provider.
        // Only accessing `main` itself may fail here; io/default/unconfined
        // are provided by coroutines-core.
        val provider = com.template.core.foundation.dispatch.DispatcherProvider.Default
        assertNotNull(provider.io)
        assertNotNull(provider.default)
        assertNotNull(provider.unconfined)
    }

    @Test
    fun `fromThrowable handles anonymous throwable subclass`() {
        // Anonymous subclasses have an empty simpleName; the error must
        // still carry a usable class-derived code/message (superclass name).
        val anonymous = object : IllegalStateException("boom") {}
        val error = AppError.fromThrowable(anonymous, AppError.Subsystem.FILES)
        assertEquals("IllegalStateException", error.message)
        assertEquals("ERR_SYSTEM_ILLEGALSTATEEXCEPTION", error.code)
    }

    @Test
    fun `fromThrowable classifies as System error`() {
        val error = AppError.fromThrowable(IllegalStateException("boom"), AppError.Subsystem.FILES)
        assertTrue(error is AppError.System)
        assertEquals("ERR_SYSTEM_ILLEGALSTATEEXCEPTION", error.code)
        assertEquals(AppError.Subsystem.FILES, (error as AppError.System).subsystem)
    }
}
