package com.template.core.files

import android.system.ErrnoException
import android.system.OsConstants
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class NoSpaceLeftTest {

    @Test
    fun errnoEnospc_isNoSpace() {
        assertTrue(ErrnoException("write", OsConstants.ENOSPC).isNoSpaceLeft())
    }

    @Test
    fun ioMessageFromFileOutputStream_isNoSpace() {
        assertTrue(IOException("write failed: No space left on device").isNoSpaceLeft())
    }

    @Test
    fun noSpaceDeepInTheCauseChain_isNoSpace() {
        val wrapped = RuntimeException(IOException("No space left on device"))
        assertTrue(wrapped.isNoSpaceLeft())
    }

    @Test
    fun unrelatedIoFailure_isNotNoSpace() {
        assertFalse(IOException("Permission denied").isNoSpaceLeft())
    }

    @Test
    fun cyclicCauseChain_terminates() {
        val cyclic = object : RuntimeException("loop") {
            override val cause: Throwable get() = this
        }
        assertFalse(cyclic.isNoSpaceLeft())
    }
}
