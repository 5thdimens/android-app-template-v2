package com.template.core.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkCallbackTrackerTest {

    @Test
    fun capabilitiesForCurrentNetworkAreAccepted_oldNetworkIgnored() {
        val tracker = NetworkCallbackTracker()
        tracker.onAvailable("wifi")
        assertTrue(tracker.onCapabilitiesChanged("wifi"))

        // Handover: new default arrives before old one is reported lost.
        tracker.onAvailable("cell")
        assertTrue(tracker.onCapabilitiesChanged("cell"))
        assertFalse(
            "late capabilities from the previous default must be ignored",
            tracker.onCapabilitiesChanged("wifi"),
        )
        assertFalse(
            "onLost for the previous default must not clear the new one",
            tracker.onLost("wifi"),
        )
        assertTrue(tracker.onCapabilitiesChanged("cell"))
    }

    @Test
    fun lostCurrentNetwork_isReportedOnce_andClearsState() {
        val tracker = NetworkCallbackTracker()
        tracker.onAvailable("wifi")

        assertTrue(tracker.onLost("wifi"))
        assertFalse(tracker.onLost("wifi"))
        assertFalse(tracker.onCapabilitiesChanged("wifi"))
    }

    @Test
    fun reset_dropsCurrentNetwork() {
        val tracker = NetworkCallbackTracker()
        tracker.onAvailable("wifi")
        tracker.reset()
        assertFalse(tracker.onCapabilitiesChanged("wifi"))
    }
}
