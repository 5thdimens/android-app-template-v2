package com.template.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SnapshotGenerationGateTest {

    @Test
    fun outOfOrderCompletions_emitNewestOnly_andDropStale() {
        val gate = SnapshotGenerationGate()
        val emitted = mutableListOf<Long>()
        val g1 = gate.nextGeneration()
        val g2 = gate.nextGeneration()
        val g3 = gate.nextGeneration()
        // Handover race: the newest snapshot completes first, the stale
        // ones land afterwards and must not overwrite it.
        assertTrue(gate.emitIfCurrent(g3) { emitted.add(g3) })
        assertFalse("stale completion must be dropped", gate.emitIfCurrent(g1) { emitted.add(g1) })
        assertFalse("stale completion must be dropped", gate.emitIfCurrent(g2) { emitted.add(g2) })
        assertEquals(listOf(g3), emitted)
    }

    @Test
    fun sequentialCompletions_allEmitInEventOrder() {
        val gate = SnapshotGenerationGate()
        val emitted = mutableListOf<Long>()
        val g1 = gate.nextGeneration()
        assertTrue(gate.emitIfCurrent(g1) { emitted.add(g1) })
        val g2 = gate.nextGeneration()
        assertTrue(gate.emitIfCurrent(g2) { emitted.add(g2) })
        assertEquals(listOf(g1, g2), emitted)
    }

    @Test
    fun duplicateCompletion_emitsAtMostOnce() {
        val gate = SnapshotGenerationGate()
        val emitted = mutableListOf<Long>()
        val g1 = gate.nextGeneration()
        assertTrue(gate.emitIfCurrent(g1) { emitted.add(g1) })
        assertFalse("a generation may emit at most once", gate.emitIfCurrent(g1) { emitted.add(g1) })
        assertEquals(listOf(g1), emitted)
    }

    @Test
    fun cancel_invalidatesInFlightAndRacingGenerations() {
        val gate = SnapshotGenerationGate()
        val emitted = mutableListOf<Long>()
        val g1 = gate.nextGeneration()
        gate.cancel()
        assertFalse("in-flight completion must stay silent after cancel",
            gate.emitIfCurrent(g1) { emitted.add(g1) })
        // A callback racing unregister still takes a generation, but its
        // completion must not emit into the closing flow either.
        val g2 = gate.nextGeneration()
        assertFalse(gate.emitIfCurrent(g2) { emitted.add(g2) })
        assertTrue(emitted.isEmpty())
    }

    @Test
    fun concurrentCompletions_neverEmitOutOfOrder_orTwice() {
        // Models the real wiring: one callback thread stamps generations
        // while a pool completes the snapshots in arbitrary order. The
        // invariant must hold for every interleaving: emissions strictly
        // increasing, each generation at most once.
        val gate = SnapshotGenerationGate()
        val emitted = Collections.synchronizedList(mutableListOf<Long>())
        val pool = Executors.newFixedThreadPool(4)
        val total = 200
        val done = CountDownLatch(total)
        try {
            for (i in 1..total) {
                val generation = gate.nextGeneration()
                pool.execute {
                    gate.emitIfCurrent(generation) { emitted.add(generation) }
                    done.countDown()
                }
            }
            assertTrue("completions did not finish", done.await(10, TimeUnit.SECONDS))
        } finally {
            pool.shutdown()
        }
        val snapshot = emitted.toList()
        assertTrue(
            "emissions must be strictly increasing, was $snapshot",
            snapshot.zipWithNext().all { (a, b) -> a < b },
        )
        assertEquals("no generation may emit twice", snapshot.size, snapshot.toSet().size)
    }
}
