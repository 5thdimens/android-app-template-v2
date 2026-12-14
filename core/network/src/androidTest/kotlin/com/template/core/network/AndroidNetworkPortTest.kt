package com.template.core.network

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.template.domain.network.model.NetworkState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real time (`runBlocking`), not `runTest`: the port's callbacks land on
 * the main looper, and virtual-time timeouts would skip ahead of them.
 */
@RunWith(AndroidJUnit4::class)
class AndroidNetworkPortTest {

    private val port = AndroidNetworkPort(ApplicationProvider.getApplicationContext())

    @Test
    fun current_doesNotThrow_andStateIsInternallyConsistent() = runBlocking {
        val snapshot = port.current()
        // Device-dependent: emulator may be offline, a phone usually online.
        // The invariant that must always hold: connected <=> transport known,
        // and isOnline implies connected.
        if (snapshot.isConnected) {
            assertTrue(
                "connected state must name a transport, was $snapshot",
                snapshot.transport != null,
            )
        } else {
            assertEquals(NetworkState.OFFLINE.transport, snapshot.transport)
            assertTrue(!snapshot.hasInternet)
        }
        assertTrue(!snapshot.isOnline || snapshot.isConnected)
    }

    @Test
    fun state_firstEmission_arrivesPromptly() = runBlocking {
        val first = withTimeout(10_000L) { port.state.first() }
        assertTrue(first.isConnected == (first.transport != null) || !first.isConnected)
    }
}
