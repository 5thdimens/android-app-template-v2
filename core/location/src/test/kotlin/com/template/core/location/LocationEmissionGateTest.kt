package com.template.core.location

import com.template.domain.location.model.LocationFix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * JVM tests for [LocationEmissionGate] — the update stream's atomic
 * seed-vs-live emission gate. The gate makes the check / high-water-mark
 * update / send atomic under one lock, so an older seed can never be
 * emitted after a live fix and the mark can never regress.
 */
class LocationEmissionGateTest {

    private fun fix(time: Long) = LocationFix(
        latitude = 45.5,
        longitude = -122.0,
        capturedAtMillis = time,
    )

    @Test
    fun seed_emitted_whenFresh_andNoLiveFix() {
        val gate = LocationEmissionGate()
        val emitted = mutableListOf<LocationFix>()
        val seed = fix(1_000L)
        assertTrue(gate.tryAcceptSeed(seed, seedElapsedMs = 1_000L, nowElapsedMs = 2_000L, maxAgeMs = 10_000L) { emitted += it })
        assertEquals(listOf(seed), emitted)
    }

    @Test
    fun seed_rejected_whenStale() {
        val gate = LocationEmissionGate()
        assertFalse(gate.tryAcceptSeed(fix(1_000L), seedElapsedMs = 1_000L, nowElapsedMs = 100_000L, maxAgeMs = 10_000L) { })
    }

    @Test
    fun seed_rejected_whenFutureDated() {
        // Negative age: a future-dated cached fix must not pose as fresh.
        val gate = LocationEmissionGate()
        assertFalse(gate.tryAcceptSeed(fix(10_000L), seedElapsedMs = 10_000L, nowElapsedMs = 2_000L, maxAgeMs = 10_000L) { })
    }

    @Test
    fun seed_rejected_afterLiveFix_evenWhenSeedIsNewer() {
        val gate = LocationEmissionGate()
        val emitted = mutableListOf<LocationFix>()
        assertTrue(gate.tryAcceptLive(fix(2_000L), elapsedMs = 2_000L, nowElapsedMs = 2_000L) { emitted += it })
        // A seed captured later than the live fix must still not emit: the
        // live fix already won the stream.
        assertFalse(gate.tryAcceptSeed(fix(3_000L), seedElapsedMs = 3_000L, nowElapsedMs = 3_000L, maxAgeMs = 10_000L) { emitted += it })
        assertEquals(1, emitted.size)
    }

    @Test
    fun liveFix_olderThanHighWaterMark_isDropped() {
        val gate = LocationEmissionGate()
        val emitted = mutableListOf<LocationFix>()
        assertTrue(gate.tryAcceptLive(fix(5_000L), elapsedMs = 5_000L, nowElapsedMs = 5_000L) { emitted += it })
        assertFalse(gate.tryAcceptLive(fix(4_000L), elapsedMs = 4_000L, nowElapsedMs = 6_000L) { emitted += it })
        assertEquals(1, emitted.size)
    }

    @Test
    fun futureSkewedLiveFix_clampsMarkToNow_soTruthfulFixesPass() {
        val gate = LocationEmissionGate()
        // Slightly future-skewed fix (within the caller's tolerance): the
        // mark clamps to now instead of the fix's future timestamp...
        assertTrue(gate.tryAcceptLive(fix(5_500L), elapsedMs = 5_500L, nowElapsedMs = 5_000L) { })
        // ...so a truthful fix stamped after `now` but before the skewed
        // timestamp is still accepted (it would be dropped had the mark
        // been set to 5_500).
        assertTrue(gate.tryAcceptLive(fix(5_200L), elapsedMs = 5_200L, nowElapsedMs = 5_100L) { })
    }

    @Test
    fun seedEmit_andLiveEmit_areSerialized_neverInterleaved() {
        // Deterministic interleaving: the seed's emit holds the gate lock
        // (blocked on a latch) while a live fix arrives on another thread.
        // The live emission cannot run until the seed emission completes —
        // check/mark/send are one atomic section.
        val gate = LocationEmissionGate()
        val emissions = Collections.synchronizedList(mutableListOf<String>())
        val seedEmitEntered = CountDownLatch(1)
        val releaseSeedEmit = CountDownLatch(1)

        val seedThread = thread {
            gate.tryAcceptSeed(fix(1_000L), seedElapsedMs = 1_000L, nowElapsedMs = 1_000L, maxAgeMs = 10_000L) {
                emissions += "seed"
                seedEmitEntered.countDown()
                releaseSeedEmit.await(5, TimeUnit.SECONDS)
            }
        }
        assertTrue("seed emit never started", seedEmitEntered.await(5, TimeUnit.SECONDS))

        val liveStarted = CountDownLatch(1)
        val liveDone = CountDownLatch(1)
        val liveThread = thread {
            liveStarted.countDown()
            gate.tryAcceptLive(fix(2_000L), elapsedMs = 2_000L, nowElapsedMs = 2_000L) { emissions += "live" }
            liveDone.countDown()
        }
        assertTrue("live thread never started", liveStarted.await(5, TimeUnit.SECONDS))
        // The live thread is running but must be blocked on the gate lock
        // while the seed emit holds it: no live emission may appear yet.
        assertFalse("live emit interleaved into the seed emit", liveDone.await(200, TimeUnit.MILLISECONDS))
        assertEquals(listOf("seed"), emissions)

        releaseSeedEmit.countDown()
        assertTrue("live emit never completed", liveDone.await(5, TimeUnit.SECONDS))
        seedThread.join(5_000L)
        liveThread.join(5_000L)
        // Chronological order preserved: the older seed first, then the fix.
        assertEquals(listOf("seed", "live"), emissions)
    }

    @Test
    fun liveFixFirst_makesSeedRejected_neverEmittedAfterLive() {
        // Reverse order: the live fix wins first; a later seed attempt must
        // be rejected (never emitted after the live fix, never regressing
        // the high-water mark).
        val gate = LocationEmissionGate()
        val emissions = Collections.synchronizedList(mutableListOf<String>())
        assertTrue(gate.tryAcceptLive(fix(2_000L), elapsedMs = 2_000L, nowElapsedMs = 2_000L) { emissions += "live" })
        assertFalse(gate.tryAcceptSeed(fix(1_000L), seedElapsedMs = 1_000L, nowElapsedMs = 2_000L, maxAgeMs = 10_000L) { emissions += "seed" })
        assertEquals(listOf("live"), emissions)
    }

    @Test
    fun backwardWallClockStep_withMonotonicProgression_stillEmitsLiveFixes() {
        val gate = LocationEmissionGate()
        val emitted = mutableListOf<LocationFix>()
        // Epoch `capturedAtMillis` steps BACK 10 minutes (NTP/manual wall-clock
        // correction) while monotonic elapsedMs advances normally: must emit.
        val epoch0 = 1_700_000_000_000L
        assertTrue(
            gate.tryAcceptLive(fix(epoch0), elapsedMs = 10_000L, nowElapsedMs = 10_000L) { emitted += it },
        )
        assertTrue(
            gate.tryAcceptLive(fix(epoch0 - 600_000L), elapsedMs = 14_000L, nowElapsedMs = 14_000L) { emitted += it },
        )
        assertEquals(2, emitted.size)
    }
}
