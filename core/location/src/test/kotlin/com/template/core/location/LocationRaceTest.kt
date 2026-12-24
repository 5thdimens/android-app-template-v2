package com.template.core.location

import com.template.domain.location.model.LocationFix
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationRaceTest {

    private fun fix(lat: Double, time: Long = 1_700_000_000_000L) = LocationFix(
        latitude = lat,
        longitude = -122.0,
        capturedAtMillis = time,
    )

    @Test
    fun firstFixWins_andSilentProviderIsCancelledImmediately() = runTest {
        var slowCancelled = false
        val result = withTimeout(1_000L) {
            raceFirstFix(listOf("gps", "network")) { provider ->
                if (provider == "network") {
                    fix(45.5)
                } else {
                    try {
                        awaitCancellation()
                    } finally {
                        slowCancelled = true
                    }
                }
            }
        }
        assertEquals(45.5, result!!.latitude, 0.0)
        assertTrue("losing provider must be cancelled before the race returns", slowCancelled)
    }

    @Test
    fun preferredProviderWinsWithinItsHeadStart() = runTest {
        val result = raceFirstFix(listOf("gps", "network"), preferred = "gps", preferredWaitMs = 5_000L) { provider ->
            if (provider == "gps") delay(3_000L)
            fix(if (provider == "gps") 45.0 else 46.0)
        }
        assertEquals(45.0, result!!.latitude, 0.0)
    }

    @Test
    fun silentPreferredProviderFallsBackAfterTheHeadStart() = runTest {
        val result = withTimeout(6_000L) {
            raceFirstFix(listOf("gps", "network"), preferred = "gps", preferredWaitMs = 5_000L) { provider ->
                if (provider == "gps") awaitCancellation() else fix(46.0)
            }
        }
        assertEquals(46.0, result!!.latitude, 0.0)
        assertEquals(5_000L, testScheduler.currentTime)
    }

    @Test
    fun expiredHeadStartSignalUsesFallbackWithoutExtraDelay() = runTest {
        val expired = CompletableDeferred<Unit>().apply { complete(Unit) }
        val result = raceFirstFix(
            listOf("gps", "network"),
            preferred = "gps",
            headStartSignal = expired,
        ) { provider ->
            if (provider == "gps") awaitCancellation() else fix(46.0)
        }
        assertEquals(46.0, result!!.latitude, 0.0)
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test
    fun nullResultsAreSkippedUntilAProviderSucceeds() = runTest {
        val result = raceFirstFix(listOf("gps", "network")) { provider ->
            if (provider == "network") fix(45.6) else null
        }
        assertEquals(45.6, result!!.latitude, 0.0)
    }

    @Test
    fun allNullReturnsNull() = runTest {
        assertNull(raceFirstFix(listOf("gps", "network")) { null })
    }

    @Test
    fun futureDatedFix_isRejected_beyondTolerance_butSmallSkewAllowed() {
        val now = 1_700_000_000_000L
        assertTrue(isPlausibleFixTime(now, now))
        assertTrue(isPlausibleFixTime(now + 4_999L, now))
        assertTrue(isPlausibleFixTime(now + FUTURE_FIX_TOLERANCE_MS, now))
        assertTrue(!isPlausibleFixTime(now + FUTURE_FIX_TOLERANCE_MS + 1L, now))
        assertTrue(!isPlausibleFixTime(Long.MAX_VALUE, now))
    }

    @Test
    fun selectNewestSanitized_malformedNewestDoesNotMaskOlderValidFix() {
        // Newest raw candidate is malformed (sanitizes to null); the older
        // valid candidate must still be selected.
        val older = fix(45.5, time = 1_000L)
        val selected = selectNewestSanitized(
            items = listOf("malformed-newest", "valid-older", "valid-oldest"),
            sanitize = { raw ->
                when (raw) {
                    "malformed-newest" -> null
                    "valid-older" -> older
                    else -> fix(44.0, time = 500L)
                }
            },
            timestamp = { it.capturedAtMillis },
        )
        assertEquals(older, selected)
    }

    // -- completeLegacyOneShot (one-shot legacy fetch completion protocol) -----

    @Test
    fun legacyOneShot_unregistersBeforeResuming() {
        // Regression: fetchLegacy's onProviderDisabled resumed null WITHOUT
        // removeUpdates, leaking the requestSingleUpdate listener (it stays
        // registered until a fix arrives or removeUpdates is called). The
        // unregister must always happen before the resume.
        val events = mutableListOf<String>()
        completeLegacyOneShot(
            unregister = { events += "unregister" },
            isActive = { true },
            resume = { events += "resume" },
        )
        assertEquals(listOf("unregister", "resume"), events)
    }

    @Test
    fun legacyOneShot_doesNotResumeInactiveContinuation() {
        val events = mutableListOf<String>()
        completeLegacyOneShot(
            unregister = { events += "unregister" },
            isActive = { false },
            resume = { events += "resume" },
        )
        assertEquals(listOf("unregister"), events)
    }

    @Test
    fun legacyOneShot_throwingUnregister_stillResumes() {
        // Best-effort cleanup: a throwing removeUpdates must not block the
        // continuation from completing (the race would hang until timeout).
        val events = mutableListOf<String>()
        completeLegacyOneShot(
            unregister = {
                events += "unregister"
                throw IllegalStateException("already gone")
            },
            isActive = { true },
            resume = { events += "resume" },
        )
        assertEquals(listOf("unregister", "resume"), events)
    }

    // -- LegacyOneShotCompletion (exactly-once IO dispatch) -------------------

    /** Executor that queues work so tests can prove dispatch is deferred. */
    private class ManualExecutor : Executor {
        val tasks = mutableListOf<Runnable>()
        override fun execute(command: Runnable) {
            tasks += command
        }

        fun runAll() {
            val drained = tasks.toList()
            tasks.clear()
            drained.forEach { it.run() }
        }
    }

    @Test
    fun legacyCompletion_dispatchesToExecutor_notInline() {
        // Regression: fetchLegacy's callbacks run on the MAIN looper, and
        // removeUpdates is binder IPC that must not run there. The completion
        // must be handed to the background executor, not executed inline on
        // the callback thread.
        val executor = ManualExecutor()
        val events = mutableListOf<String>()
        val completion = LegacyOneShotCompletion(
            executor = executor,
            unregister = { events += "unregister" },
            isActive = { true },
        )
        completion.complete { events += "resume" }
        // Nothing ran inline on the calling (callback) thread.
        assertTrue(events.isEmpty())
        assertEquals(1, executor.tasks.size)
        // The executor runs unregister BEFORE resume.
        executor.runAll()
        assertEquals(listOf("unregister", "resume"), events)
    }

    @Test
    fun legacyCompletion_exactlyOnce_acrossRacingCallbacks() {
        // A fix and a provider-disabled can race; only the first may dispatch
        // a completion (a second resume would hit an already-completed
        // continuation and a second removeUpdates is wasted binder IPC).
        val executor = ManualExecutor()
        val events = mutableListOf<String>()
        val completion = LegacyOneShotCompletion(
            executor = executor,
            unregister = { events += "unregister" },
            isActive = { true },
        )
        completion.complete { events += "resumeFirst" }
        completion.complete { events += "resumeSecond" }
        completion.cancelCleanup()
        assertEquals(1, executor.tasks.size)
        executor.runAll()
        assertEquals(listOf("unregister", "resumeFirst"), events)
    }

    @Test
    fun legacyCompletion_cancelThenComplete_onlyUnregisters_noResume() {
        // Cancellation won the race: the listener is still unregistered (no
        // leak) but the continuation is never resumed.
        val executor = ManualExecutor()
        val events = mutableListOf<String>()
        val completion = LegacyOneShotCompletion(
            executor = executor,
            unregister = { events += "unregister" },
            isActive = { true },
        )
        completion.cancelCleanup()
        completion.complete { events += "resume" }
        assertEquals(1, executor.tasks.size)
        executor.runAll()
        assertEquals(listOf("unregister"), events)
    }

    @Test
    fun legacyCompletion_inactiveContinuation_unregistersButDoesNotResume() {
        // Even when the completion wins the CAS, an inactive (cancelled)
        // continuation is never resumed — but the listener is still
        // unregistered so it cannot leak.
        val executor = ManualExecutor()
        val events = mutableListOf<String>()
        val completion = LegacyOneShotCompletion(
            executor = executor,
            unregister = { events += "unregister" },
            isActive = { false },
        )
        completion.complete { events += "resume" }
        executor.runAll()
        assertEquals(listOf("unregister"), events)
    }

    @Test
    fun legacyCompletion_rejectingExecutor_resumesAndDoesNotThrow() {
        val rejecting = Executor { throw java.util.concurrent.RejectedExecutionException("shutdown") }
        val events = mutableListOf<String>()
        val completion = LegacyOneShotCompletion(
            executor = rejecting,
            unregister = { events += "unregister" },
            isActive = { true },
        )
        completion.complete { events += "resume" }
        assertEquals(listOf("resume"), events)

        val cancelCompletion = LegacyOneShotCompletion(
            executor = rejecting,
            unregister = { events += "unregister" },
            isActive = { true },
        )
        cancelCompletion.cancelCleanup()
        assertEquals(listOf("resume"), events)
    }
}
