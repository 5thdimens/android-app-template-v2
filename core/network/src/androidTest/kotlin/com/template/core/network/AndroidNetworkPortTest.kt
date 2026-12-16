package com.template.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.template.domain.network.model.NetworkState
import kotlinx.coroutines.async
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

    @Test
    fun current_matchesPlatformCapabilities() = runBlocking {
        // Independent oracle: read ConnectivityManager directly and require
        // every mapped field to agree (validated/metered/transport).
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork
        val caps = network?.let { manager.getNetworkCapabilities(it) }
        val snapshot = port.current()
        if (network == null || caps == null) {
            assertEquals(NetworkState.OFFLINE, snapshot)
        } else {
            assertTrue(snapshot.isConnected)
            assertEquals(
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                snapshot.hasInternet,
            )
            assertEquals(
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
                snapshot.isMetered,
            )
            assertTrue("transport must be named: $snapshot", snapshot.transport != null)
        }
    }

    @Test
    fun state_cancelThenRecollect_stillEmits() = runBlocking {
        // Cancelling must unregister the callback (awaitClose) without
        // poisoning later collectors of the same port instance.
        val collecting = async { port.state.first() }
        collecting.cancel()
        withTimeout(10_000L) { collecting.join() }
        val again = withTimeout(10_000L) { port.state.first() }
        assertTrue(again.isConnected == (again.transport != null) || !again.isConnected)
    }
}
