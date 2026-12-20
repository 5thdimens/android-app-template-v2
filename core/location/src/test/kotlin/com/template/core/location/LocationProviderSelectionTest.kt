package com.template.core.location

import android.location.LocationManager
import com.template.domain.location.model.LocationPriority
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationProviderSelectionTest {

    @Test
    fun coarseGrant_excludesGps_forEveryPriority() {
        for (priority in LocationPriority.entries) {
            val providers = eligibleLocationProviders(priority, fineGranted = false)
            assertFalse(
                "GPS must be ineligible without FINE permission ($priority)",
                LocationManager.GPS_PROVIDER in providers,
            )
            assertTrue(providers.isNotEmpty())
        }
    }

    @Test
    fun priorityOrdering_matchesContract() {
        assertEquals(
            listOf("gps", "network", "passive"),
            eligibleLocationProviders(LocationPriority.HIGH_ACCURACY, fineGranted = true),
        )
        assertEquals(
            listOf("network", "gps", "passive"),
            eligibleLocationProviders(LocationPriority.BALANCED, fineGranted = true),
        )
        assertEquals(
            listOf("passive", "network", "gps"),
            eligibleLocationProviders(LocationPriority.PASSIVE, fineGranted = true),
        )
    }

    @Test
    fun rotation_skipsDisabledAndExhausts_thenResetRecovers() {
        val rotation = LocationProviderRotation(listOf("gps", "network", "passive"))
        var enabled = setOf("network")
        assertEquals("network", rotation.next { it in enabled })
        assertNull(rotation.next { it in enabled })

        rotation.reset()
        enabled = setOf("gps", "network")
        assertEquals("gps", rotation.next { it in enabled })
        assertEquals("network", rotation.next { it in enabled })
        assertNull(rotation.next { it in enabled })
    }

    @Test
    fun rotation_skipExcludesJustDisabledProvider() {
        val rotation = LocationProviderRotation(listOf("gps", "network", "passive"))
        // Both gps and network report enabled (platform lag); skip must still
        // avoid re-registering the provider that just fired onProviderDisabled.
        assertEquals("network", rotation.next(skip = "gps") { true })
        assertEquals("passive", rotation.next(skip = "gps") { true })
        assertNull(rotation.next(skip = "gps") { true })
    }

    // -- streamActionFor (failover terminal-failure contract) -----------------

    @Test
    fun failover_exhaustion_isTerminal_whenNoListenerRemains() {
        // Regression: mid-stream full provider exhaustion removed the last
        // listener, then stayed open waiting for an onProviderEnabled that
        // can never arrive (no listener is registered to receive it). The
        // stream must emit provider-off and complete instead.
        assertEquals(
            StreamAction.EMIT_PROVIDER_OFF_AND_CLOSE,
            streamActionFor(RegisterOutcome.EXHAUSTED, listenerRegisteredAfter = false),
        )
        assertEquals(
            StreamAction.EMIT_PROVIDER_OFF_AND_CLOSE,
            streamActionFor(RegisterOutcome.VANISHED, listenerRegisteredAfter = false),
        )
    }

    @Test
    fun failover_exhaustion_staysOpen_whenListenerStillRegistered() {
        // onProviderEnabled arrives ON the listener: exhaustion there must
        // stay open so a later provider-enabled callback can recover.
        assertEquals(
            StreamAction.CONTINUE,
            streamActionFor(RegisterOutcome.EXHAUSTED, listenerRegisteredAfter = true),
        )
        assertEquals(
            StreamAction.CONTINUE,
            streamActionFor(RegisterOutcome.VANISHED, listenerRegisteredAfter = true),
        )
    }

    @Test
    fun failover_outcomeMapping_matchesContract() {
        assertEquals(
            StreamAction.CONTINUE,
            streamActionFor(RegisterOutcome.OK, listenerRegisteredAfter = false),
        )
        assertEquals(
            StreamAction.CONTINUE,
            streamActionFor(RegisterOutcome.OK, listenerRegisteredAfter = true),
        )
        assertEquals(
            StreamAction.EMIT_PERMISSION_DENIED_AND_CLOSE,
            streamActionFor(RegisterOutcome.PERMISSION_DENIED, listenerRegisteredAfter = false),
        )
        assertEquals(
            StreamAction.EMIT_PERMISSION_DENIED_AND_CLOSE,
            streamActionFor(RegisterOutcome.PERMISSION_DENIED, listenerRegisteredAfter = true),
        )
    }
}
