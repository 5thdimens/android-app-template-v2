package com.template.uikit.component

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the [LaunchInFlightGuard] state machine used by
 * [ImageField]/[FileField]. These tests cover acquire/release behavior
 * only; activity-registry wiring is covered by the composable source and
 * device interaction suites, not by this JVM test.
 */
class LaunchInFlightGuardTest {

    @Test
    fun secondAcquireBlockedWhileInFlight() {
        val guard = LaunchInFlightGuard()
        assertTrue(guard.tryAcquire())
        assertTrue(guard.inFlight)
        // Double-tap: the second launch must not start.
        assertFalse(guard.tryAcquire())
        assertTrue(guard.inFlight)
    }

    @Test
    fun releaseRearmsAfterResultOrError() {
        val guard = LaunchInFlightGuard()
        assertTrue(guard.tryAcquire())
        guard.release() // result or error callback
        assertFalse(guard.inFlight)
        assertTrue(guard.tryAcquire())
    }

    @Test
    fun releaseWithoutAcquireIsNoOp() {
        val guard = LaunchInFlightGuard()
        guard.release()
        assertFalse(guard.inFlight)
        assertTrue(guard.tryAcquire())
    }
}
