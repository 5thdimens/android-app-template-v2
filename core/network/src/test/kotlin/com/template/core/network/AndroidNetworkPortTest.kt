package com.template.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.template.domain.network.model.NetworkState
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real time (`runBlocking`), not `runTest`: the port's callbacks land on
 * the main looper, and virtual-time timeouts would skip ahead of them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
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

    @Test
    fun state_cancelRacingInFlightSnapshot_isSafe_andRecollectEmits() = runBlocking {
        // Cancellation can land while a callback's snapshot is still
        // running on the IO dispatcher; the generation gate must keep that
        // completion silent and later collectors must still work.
        repeat(5) {
            val collecting = async { port.state.first() }
            // Let the collection start (callback registers, seed/replay
            // snapshots go out to the IO dispatcher) before cancelling, so
            // cancellation genuinely races in-flight snapshot work.
            yield()
            collecting.cancel()
            withTimeout(10_000L) { collecting.join() }
            val again = withTimeout(10_000L) { port.state.first() }
            assertTrue(!again.isOnline || again.isConnected)
            if (again.isConnected) {
                assertTrue("connected state must name a transport: $again", again.transport != null)
            }
        }
    }

    @Test
    fun state_emissionsStayInternallyConsistent() = runBlocking {
        // Collect whatever the device reports during a short window (seed
        // snapshot, replayed onAvailable via the IO dispatcher, capability
        // updates); every emission must satisfy the domain invariants.
        val emissions = mutableListOf<NetworkState>()
        withTimeoutOrNull(5_000L) {
            port.state.take(3).collect { emissions.add(it) }
        }
        assertTrue("at least the seed snapshot must arrive", emissions.isNotEmpty())
        for (state in emissions) {
            assertTrue("isOnline implies isConnected: $state", !state.isOnline || state.isConnected)
            if (state.isConnected) {
                assertTrue("connected state must name a transport: $state", state.transport != null)
            } else {
                assertTrue("offline state has no internet: $state", !state.hasInternet)
            }
        }
    }
}
