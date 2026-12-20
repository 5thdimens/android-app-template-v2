package com.template.core.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for [ProviderRegistrationController] — the update stream's
 * provider registration / failover bookkeeping, extracted so the
 * serialized registration-vs-callback ordering is deterministically
 * testable.
 *
 * The controller is deliberately single-threaded (the port confines every
 * call to the per-collection callback HandlerThread: the initial walk is
 * posted onto it and listener callbacks arrive on it). These tests drive it
 * on one thread — the same total order the callback thread enforces — which
 * is exactly the ordering that used to race when the initial walk published
 * `currentProvider` on a binder thread while callbacks ran on the callback
 * thread.
 */
class ProviderRegistrationControllerTest {

    /** Scriptable platform fake: enabled-set, vanished-set, permission flag. */
    private class Fake(
        candidates: List<String>,
        initiallyEnabled: Set<String>,
    ) {
        val enabled = initiallyEnabled.toMutableSet()
        val vanished = mutableSetOf<String>()
        var permissionDenied = false
        val registered = mutableListOf<String>()
        var unregisterCount = 0

        val controller = ProviderRegistrationController(
            candidates = candidates,
            isEnabled = { it in enabled },
            register = { provider ->
                when {
                    permissionDenied -> RegisterOutcome.PERMISSION_DENIED
                    provider in vanished -> RegisterOutcome.VANISHED
                    else -> {
                        registered += provider
                        RegisterOutcome.OK
                    }
                }
            },
            unregister = { unregisterCount++ },
        )
    }

    // -- initial walk ---------------------------------------------------------

    @Test
    fun initialWalk_registersFirstEnabledProvider() {
        val fake = Fake(listOf("gps", "network", "passive"), initiallyEnabled = setOf("network"))
        val action = fake.controller.initialWalk()
        assertEquals(StreamAction.CONTINUE, action)
        assertEquals("network", fake.controller.currentProvider())
        assertEquals(listOf("network"), fake.registered)
    }

    @Test
    fun initialWalk_skipsDisabled_andVanishedProviders() {
        val fake = Fake(
            listOf("gps", "network", "passive"),
            initiallyEnabled = setOf("gps", "network"),
        )
        fake.vanished += "gps" // enabled at check time but gone at registration
        val action = fake.controller.initialWalk()
        assertEquals(StreamAction.CONTINUE, action)
        assertEquals("network", fake.controller.currentProvider())
        assertEquals(listOf("network"), fake.registered)
    }

    @Test
    fun initialWalk_noProviderEnabled_emitsProviderOffAndClose() {
        val fake = Fake(listOf("gps", "network"), initiallyEnabled = emptySet())
        val action = fake.controller.initialWalk()
        assertEquals(StreamAction.EMIT_PROVIDER_OFF_AND_CLOSE, action)
        assertNull(fake.controller.currentProvider())
        assertTrue(fake.registered.isEmpty())
    }

    @Test
    fun initialWalk_permissionDenied_emitsPermissionDeniedAndClose() {
        val fake = Fake(listOf("gps", "network"), initiallyEnabled = setOf("gps"))
        fake.permissionDenied = true
        val action = fake.controller.initialWalk()
        assertEquals(StreamAction.EMIT_PERMISSION_DENIED_AND_CLOSE, action)
        assertNull(fake.controller.currentProvider())
    }

    // -- serialized registration/event ordering (the race fix) ----------------

    @Test
    fun disableOfCurrent_afterRegistration_failsOver_notLost() {
        // Regression: the initial walk used to publish currentProvider on a
        // binder thread AFTER requestLocationUpdates while callbacks ran on
        // the callback thread, so a disable delivered around registration was
        // compared against a not-yet-published provider and dropped. With the
        // walk and callbacks serialized on one thread, a disable arriving
        // after registration observes the published provider and fails over.
        val fake = Fake(
            listOf("gps", "network", "passive"),
            initiallyEnabled = setOf("gps", "network"),
        )
        assertEquals(StreamAction.CONTINUE, fake.controller.initialWalk())
        assertEquals("gps", fake.controller.currentProvider())

        fake.enabled -= "gps" // gps disabled mid-stream; network still enabled
        val action = fake.controller.onProviderDisabled("gps")
        assertEquals(StreamAction.CONTINUE, action)
        assertEquals(1, fake.unregisterCount)
        assertEquals("network", fake.controller.currentProvider())
        assertEquals(listOf("gps", "network"), fake.registered)
    }

    @Test
    fun disableOfUnrelatedProvider_isIgnored() {
        val fake = Fake(listOf("gps", "network", "passive"), initiallyEnabled = setOf("gps"))
        fake.controller.initialWalk()
        assertEquals("gps", fake.controller.currentProvider())

        // An event for a provider that is not the active one must not tear
        // down the current registration.
        assertNull(fake.controller.onProviderDisabled("network"))
        assertNull(fake.controller.onProviderDisabled("passive"))
        assertEquals(0, fake.unregisterCount)
        assertEquals("gps", fake.controller.currentProvider())
        assertEquals(listOf("gps"), fake.registered)
    }

    @Test
    fun disableOfCurrent_withNoFallback_emitsProviderOffAndClose() {
        // Full exhaustion after unregistering the last listener is terminal:
        // no listener remains to deliver a recovery callback.
        val fake = Fake(listOf("gps", "network"), initiallyEnabled = setOf("gps"))
        fake.controller.initialWalk()
        fake.enabled -= "gps"
        val action = fake.controller.onProviderDisabled("gps")
        assertEquals(StreamAction.EMIT_PROVIDER_OFF_AND_CLOSE, action)
        assertNull(fake.controller.currentProvider())
    }

    @Test
    fun enableWhileRegistered_isIgnored_noDoubleRegister() {
        // Regression: an enable event racing the initial registration used to
        // observe currentProvider==null (not yet published) and register a
        // second listener. Serialized on one thread, the enable observes the
        // active provider and is ignored.
        val fake = Fake(listOf("gps", "network"), initiallyEnabled = setOf("gps"))
        fake.controller.initialWalk()
        assertEquals("gps", fake.controller.currentProvider())

        fake.enabled += "network"
        assertNull(fake.controller.onProviderEnabled("network"))
        assertEquals(listOf("gps"), fake.registered) // no second registration
        assertEquals("gps", fake.controller.currentProvider())
    }

    @Test
    fun enableWhenNoneRegistered_recoversAndRegisters() {
        val fake = Fake(listOf("gps", "network"), initiallyEnabled = emptySet())
        fake.controller.initialWalk()
        assertNull(fake.controller.currentProvider())

        fake.enabled += "network"
        val action = fake.controller.onProviderEnabled("network")
        assertEquals(StreamAction.CONTINUE, action)
        assertEquals("network", fake.controller.currentProvider())
        assertEquals(listOf("network"), fake.registered)
    }

    @Test
    fun enableOfNonCandidate_isIgnored() {
        val fake = Fake(listOf("gps", "network"), initiallyEnabled = emptySet())
        fake.controller.initialWalk()
        assertNull(fake.controller.onProviderEnabled("fused"))
        assertTrue(fake.registered.isEmpty())
        assertNull(fake.controller.currentProvider())
    }

    @Test
    fun enableRescan_exhaustionStaysOpen_unlikeDisableFailover() {
        // Mapping contract: the onProviderEnabled re-scan arrives ON a
        // still-registered listener, so exhaustion there stays open
        // (CONTINUE) for a later recovery — in contrast to the
        // onProviderDisabled failover, which unregisters first and is
        // terminal on exhaustion. (Defensive path: fired here directly to
        // pin the mapping.)
        val fake = Fake(listOf("gps", "network"), initiallyEnabled = setOf("gps"))
        fake.controller.initialWalk()
        fake.enabled -= "gps"
        // Disable failover: unregisters, re-scan exhausts -> terminal.
        assertEquals(
            StreamAction.EMIT_PROVIDER_OFF_AND_CLOSE,
            fake.controller.onProviderDisabled("gps"),
        )
        // Enable re-scan with nothing enabled (check-use race): exhausts but
        // stays open because this path arrives on a registered listener.
        assertEquals(
            StreamAction.CONTINUE,
            fake.controller.onProviderEnabled("gps"),
        )
        assertNull(fake.controller.currentProvider())
    }
}
