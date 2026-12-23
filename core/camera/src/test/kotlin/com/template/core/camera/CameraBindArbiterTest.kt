package com.template.core.camera

import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.FlashMode
import com.template.domain.camera.model.LensFacing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * JVM tests for [CameraBindArbiter] — the CameraX-free owner of the
 * controller's config slots, capture busy-flag, and close-vs-bind
 * publication. These pin the contracts the controller delegates to it.
 */
class CameraBindArbiterTest {

    private val backOff = CameraConfig(LensFacing.BACK, FlashMode.OFF)
    private val frontOn = CameraConfig(LensFacing.FRONT, FlashMode.ON)

    // -- contract 1: two separate config slots --------------------------------

    @Test
    fun capturePath_neverWritesDesiredSlot() {
        // Regression: capture() used to overwrite desiredConfig with its
        // one-shot shoot config, losing a config request that arrived
        // mid-capture. The capture path (beginCapture/endCapture) takes no
        // config and must leave the desired slot untouched.
        val arbiter = CameraBindArbiter()
        arbiter.requestConfig(frontOn)
        assertTrue(arbiter.beginCapture())
        arbiter.endCapture()
        assertEquals(frontOn, arbiter.desiredConfig())
    }

    @Test
    fun requestConfig_duringCapture_isRecordedAndVisibleImmediately() {
        // A config requested mid-capture is recorded in the desired slot
        // right away (so the post-capture rebind sees the latest request),
        // independent of the busy flag.
        val arbiter = CameraBindArbiter()
        assertTrue(arbiter.beginCapture())
        arbiter.requestConfig(frontOn)
        assertEquals(frontOn, arbiter.desiredConfig())
        arbiter.endCapture()
        assertEquals(frontOn, arbiter.desiredConfig())
    }

    @Test
    fun boundSlot_isIndependentOfDesiredSlot() {
        // A capture-style bind records the BOUND slot only; the desired
        // slot keeps the user's request (the post-capture rebind restores
        // it). Writing one slot must never clobber the other.
        val arbiter = CameraBindArbiter()
        arbiter.requestConfig(frontOn)
        arbiter.recordBound(backOff)
        assertEquals(frontOn, arbiter.desiredConfig())
        assertEquals(backOff, arbiter.boundConfig())
    }

    @Test
    fun captureInFlight_andMidCaptureRequest_andOneShotBind_leaveDesiredIntact() {
        // Deterministic interleaving of the fix-1 hazard: a capture is in
        // flight (busy flag held), the capture's bind-if-needed publishes
        // its ONE-SHOT config to the bound slot, and a config request is
        // recorded mid-capture. The desired slot must keep the user's
        // request — never the capture's one-shot config (capture() used to
        // overwrite desiredConfig here, losing the deferred request).
        val arbiter = CameraBindArbiter()
        arbiter.requestConfig(frontOn)          // user's desired config
        assertTrue(arbiter.beginCapture())      // capture starts (one-shot config never enters the arbiter)
        assertTrue(arbiter.tryPublishBound(backOff) { }) // capture's bind publishes the one-shot config
        arbiter.requestConfig(frontOn)          // request recorded mid-capture
        arbiter.endCapture()
        assertEquals(
            "desired slot must keep the user's request, not the capture config",
            frontOn,
            arbiter.desiredConfig(),
        )
        assertEquals(
            "bound slot reflects the one-shot capture config (restored post-capture)",
            backOff,
            arbiter.boundConfig(),
        )
    }

    // -- contract 2: busy is CAS-acquired ------------------------------------

    @Test
    fun beginCapture_casRejectsSecondCapture_untilReleased() {
        val arbiter = CameraBindArbiter()
        assertTrue(arbiter.beginCapture())
        assertFalse("second capture must be rejected while one is in flight", arbiter.beginCapture())
        arbiter.endCapture()
        assertTrue("busy flag released for the next capture", arbiter.beginCapture())
    }

    // -- contract 3: close vs bind publication is atomic ----------------------

    @Test
    fun tryPublishBound_afterClose_isRefused_andPublishLambdaNeverRuns() {
        val arbiter = CameraBindArbiter()
        assertTrue(arbiter.markClosed { })
        var published = false
        assertFalse(arbiter.tryPublishBound(backOff) { published = true })
        assertFalse("publish lambda must not run once closed", published)
        assertNull(arbiter.boundConfig())
        assertTrue(arbiter.isClosed())
    }

    @Test
    fun markClosed_afterPublish_clearsBoundSlot() {
        val arbiter = CameraBindArbiter()
        assertTrue(arbiter.tryPublishBound(backOff) { })
        assertEquals(backOff, arbiter.boundConfig())
        assertTrue(arbiter.markClosed { })
        assertNull("close tears down the bound slot", arbiter.boundConfig())
        assertTrue(arbiter.isClosed())
    }

    @Test
    fun markClosed_isIdempotent_teardownRunsOnce() {
        val arbiter = CameraBindArbiter()
        var teardowns = 0
        assertTrue(arbiter.markClosed { teardowns++ })
        assertFalse("second close must be a no-op", arbiter.markClosed { teardowns++ })
        assertEquals(1, teardowns)
    }

    @Test
    fun closeRacingPublish_isSerialized_publishWins_thenTeardownClears() {
        // Deterministic interleaving: the bind's publish lambda holds the
        // arbiter lock (blocked on a latch) while close() runs on another
        // thread. close()'s teardown must not run until the publication
        // completes — the two sides never interleave.
        val arbiter = CameraBindArbiter()
        val events = Collections.synchronizedList(mutableListOf<String>())
        val publishEntered = CountDownLatch(1)
        val releasePublish = CountDownLatch(1)

        val bindThread = thread {
            arbiter.tryPublishBound(backOff) {
                events += "publish"
                publishEntered.countDown()
                releasePublish.await(5, TimeUnit.SECONDS)
            }
        }
        assertTrue("publish never started", publishEntered.await(5, TimeUnit.SECONDS))

        val closeStarted = CountDownLatch(1)
        val closeDone = CountDownLatch(1)
        val closeThread = thread {
            closeStarted.countDown()
            arbiter.markClosed { events += "teardown" }
            closeDone.countDown()
        }
        assertTrue("close thread never started", closeStarted.await(5, TimeUnit.SECONDS))
        // close() is running but must be blocked on the publication lock
        // while the publish lambda holds it: no teardown yet.
        assertFalse("teardown interleaved into the publication", closeDone.await(200, TimeUnit.MILLISECONDS))
        assertEquals(listOf("publish"), events)

        releasePublish.countDown()
        assertTrue("close never completed", closeDone.await(5, TimeUnit.SECONDS))
        bindThread.join(5_000L)
        closeThread.join(5_000L)
        // Publish completed entirely before the teardown ran; the teardown
        // then cleared the bound slot — final state is consistently closed.
        assertEquals(listOf("publish", "teardown"), events)
        assertTrue(arbiter.isClosed())
        assertNull(arbiter.boundConfig())
    }

    @Test
    fun closeRacingPublish_closeWins_publishRefused() {
        // Reverse order: close() completes first; a bind finishing its
        // platform call afterwards must be refused (never resurrect Bound).
        val arbiter = CameraBindArbiter()
        val events = Collections.synchronizedList(mutableListOf<String>())
        assertTrue(arbiter.markClosed { events += "teardown" })
        assertFalse(arbiter.tryPublishBound(backOff) { events += "publish" })
        assertEquals(listOf("teardown"), events)
        assertTrue(arbiter.isClosed())
        assertNull(arbiter.boundConfig())
    }

    // -- contract 4: every state publication is close-aware -------------------

    @Test
    fun publishIfActive_runsPublication_whenNotClosed() {
        val arbiter = CameraBindArbiter()
        var published = false
        assertTrue(arbiter.publishIfActive { published = true })
        assertTrue(published)
        assertFalse(arbiter.isClosed())
    }

    @Test
    fun publishIfActive_skipsPublication_whenClosed() {
        // Regression: raw Bound/Capturing/Failed writes in the identity/flash
        // bind paths and the capture/shoot/cancel/restore/failure paths used
        // to resurrect a non-terminal state after close(). The general funnel
        // must skip the publication once closed.
        val arbiter = CameraBindArbiter()
        assertTrue(arbiter.markClosed { })
        var published = false
        assertFalse(arbiter.publishIfActive { published = true })
        assertFalse("publication must be skipped once closed", published)
    }

    @Test
    fun recordBound_skipsWhenClosed_butClearsWhenActive() {
        val arbiter = CameraBindArbiter()
        arbiter.recordBound(backOff)
        assertEquals(backOff, arbiter.boundConfig())
        assertTrue(arbiter.markClosed { })
        // A bound-slot publication after close must not repopulate the slot.
        arbiter.recordBound(frontOn)
        assertNull("bound slot must stay cleared after close", arbiter.boundConfig())
        // Clearing with null is always safe.
        arbiter.recordBound(null)
        assertNull(arbiter.boundConfig())
    }

    @Test
    fun publishIfActive_closeRacingPublish_isSerialized() {
        // Deterministic interleaving for the general funnel: the publication
        // holds the arbiter lock (blocked on a latch) while close() runs on
        // another thread. close()'s teardown must not run until the
        // publication completes — the two never interleave, so no
        // non-terminal state can be written after the terminal teardown.
        val arbiter = CameraBindArbiter()
        val events = Collections.synchronizedList(mutableListOf<String>())
        val publishEntered = CountDownLatch(1)
        val releasePublish = CountDownLatch(1)

        val publishThread = thread {
            arbiter.publishIfActive {
                events += "publish"
                publishEntered.countDown()
                releasePublish.await(5, TimeUnit.SECONDS)
            }
        }
        assertTrue("publish never started", publishEntered.await(5, TimeUnit.SECONDS))

        val closeDone = CountDownLatch(1)
        val closeThread = thread {
            arbiter.markClosed { events += "teardown" }
            closeDone.countDown()
        }
        // close() must be blocked on the publication lock while the
        // publication holds it: no teardown yet.
        assertFalse("teardown interleaved into the publication", closeDone.await(200, TimeUnit.MILLISECONDS))
        assertEquals(listOf("publish"), events)

        releasePublish.countDown()
        assertTrue("close never completed", closeDone.await(5, TimeUnit.SECONDS))
        publishThread.join(5_000L)
        closeThread.join(5_000L)
        // Publication completed entirely before the teardown; final state is
        // consistently closed with no bound slot.
        assertEquals(listOf("publish", "teardown"), events)
        assertTrue(arbiter.isClosed())
        assertNull(arbiter.boundConfig())
    }

    @Test
    fun publishIfActive_afterClose_isRefused_evenMidCapture() {
        // The capture/shoot paths publish Capturing/Bound through this funnel;
        // once closed, those publications are refused (no resurrection).
        val arbiter = CameraBindArbiter()
        assertTrue(arbiter.beginCapture())
        assertTrue(arbiter.markClosed { })
        var published = false
        assertFalse(arbiter.publishIfActive { published = true })
        assertFalse(published)
        arbiter.endCapture()
        assertTrue(arbiter.isClosed())
    }

    @Test
    fun attachPublication_racingClose_isSerialized_thenRefused() {
        val arbiter = CameraBindArbiter()
        val events = Collections.synchronizedList(mutableListOf<String>())
        val publishEntered = CountDownLatch(1)
        val releasePublish = CountDownLatch(1)
        val attachDone = CountDownLatch(1)
        val attachThread = thread {
            arbiter.tryPublishAttachment {
                events += "attach"
                publishEntered.countDown()
                releasePublish.await(5, TimeUnit.SECONDS)
                1
            }
            attachDone.countDown()
        }
        assertTrue("attach never started", publishEntered.await(5, TimeUnit.SECONDS))

        val closeStarted = CountDownLatch(1)
        val closeDone = CountDownLatch(1)
        val closeThread = thread {
            closeStarted.countDown()
            arbiter.markClosed { events += "close" }
            closeDone.countDown()
        }
        assertTrue(closeStarted.await(5, TimeUnit.SECONDS))
        assertFalse("close interleaved into attach publication", closeDone.await(200, TimeUnit.MILLISECONDS))
        releasePublish.countDown()
        assertTrue("attach never completed", attachDone.await(5, TimeUnit.SECONDS))
        assertTrue("close never completed", closeDone.await(5, TimeUnit.SECONDS))
        attachThread.join(5_000L)
        closeThread.join(5_000L)

        assertEquals(listOf("attach", "close"), events)
        assertTrue(arbiter.isClosed())
        assertNull("attach after terminal close must be refused", arbiter.tryPublishAttachment { 2 })
    }

    @Test
    fun requestConfigAnd_afterClose_doesNotMutateOrRunAction() {
        val arbiter = CameraBindArbiter()
        arbiter.requestConfig(backOff)
        assertTrue(arbiter.markClosed { })
        var actionRan = false

        assertFalse(arbiter.requestConfigAnd(frontOn) { actionRan = true })
        assertFalse("closed config mutation ran its attachment snapshot", actionRan)
        assertEquals("closed config mutation changed the desired slot", backOff, arbiter.desiredConfig())
    }
}
