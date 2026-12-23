package com.template.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import androidx.test.core.app.ApplicationProvider
import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.domain.network.model.NetworkState
import com.template.domain.network.model.NetworkTransport
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowConnectivityManager
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import kotlin.coroutines.CoroutineContext

/** Deterministic registration-replay races; real time because collection is off-main. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], shadows = [RegistrationReplayConnectivityManagerShadow::class])
class AndroidNetworkPortRegistrationRaceTest {

    @Test
    fun registrationReplay_cannotBeSupersededByLaggingSeed_whenCollectedOffMain() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadow = shadowOf(manager) as RegistrationReplayConnectivityManagerShadow
        val freshNetwork = ShadowNetwork.newInstance(41)
        val freshCapabilities = ShadowNetworkCapabilities.newInstance()
        val capabilitiesShadow = shadowOf(freshCapabilities)
        capabilitiesShadow.addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        capabilitiesShadow.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        capabilitiesShadow.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        capabilitiesShadow.addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        shadow.replayNetwork = freshNetwork
        shadow.replayCapabilities = freshCapabilities
        // The platform's activeNetwork read still lags the replayed callback.
        shadow.laggingActiveNetwork = null
        shadow.activeNetworkReads.set(0)
        shadow.replayCapabilitiesReads.set(0)

        val io = GatedIoDispatcher()
        val collectorExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "network-race-collector").apply { isDaemon = true }
        }
        val collectorDispatcher = collectorExecutor.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + collectorDispatcher)
        val emissions = Channel<NetworkState>(Channel.UNLIMITED)
        val port = AndroidNetworkPort(
            context,
            object : DispatcherProvider {
                override val main: CoroutineDispatcher = Dispatchers.Unconfined
                override val io: CoroutineDispatcher = io
                override val default: CoroutineDispatcher = Dispatchers.Unconfined
                override val unconfined: CoroutineDispatcher = Dispatchers.Unconfined
            },
        )

        try {
            scope.launch {
                port.state.collect { state -> emissions.trySend(state).getOrThrow() }
            }

            // The replay's onAvailable has submitted its snapshot, and the IO
            // thread is holding it before the binder read. Let registration
            // return and submit the seed before releasing the callback. Before
            // the fix, this also gives the seed a newer generation.
            assertTrue(
                "registration replay did not submit its snapshot",
                io.firstTaskStarted.await(5, TimeUnit.SECONDS),
            )
            assertTrue(
                "registration did not return and submit the seed",
                io.secondTaskSubmitted.await(5, TimeUnit.SECONDS),
            )
            assertNotSame(
                "the collection/registration replay must run off the test main thread",
                Thread.currentThread(),
                shadow.registrationThread,
            )

            io.releaseFirstTask.countDown()
            assertTrue(
                "callback and seed snapshots did not complete",
                io.secondTaskCompleted.await(5, TimeUnit.SECONDS),
            )

            // Before the fix the replay was generation 1 and the seed became
            // generation 2 while the replay was gated: the replay was dropped
            // and this receive returned OFFLINE from lagging activeNetwork.
            // Reserving the seed generation first makes the replay generation
            // 2, so the fresh callback wins and the older seed is dropped.
            val emitted = withTimeout(5_000L) { emissions.receive() }
            assertEquals(
                NetworkState(
                    isConnected = true,
                    hasInternet = true,
                    isMetered = false,
                    transport = NetworkTransport.WIFI,
                ),
                emitted,
            )
            assertEquals(
                "the lagging seed snapshot must actually have run",
                1,
                shadow.activeNetworkReads.get(),
            )
            assertEquals(
                "the replayed network's fresh capabilities must actually have run",
                1,
                shadow.replayCapabilitiesReads.get(),
            )
        } finally {
            io.releaseFirstTask.countDown()
            scope.cancel()
            emissions.close()
            collectorDispatcher.close()
            io.close()
        }
    }
}

/** Delivers onAvailable inline from registration and keeps activeNetwork lagging. */
@Implements(ConnectivityManager::class)
class RegistrationReplayConnectivityManagerShadow : ShadowConnectivityManager() {
    @Volatile var replayNetwork: Network? = null
    @Volatile var replayCapabilities: NetworkCapabilities? = null
    @Volatile var laggingActiveNetwork: Network? = null
    @Volatile var registrationThread: Thread? = null
    val activeNetworkReads = AtomicInteger()
    val replayCapabilitiesReads = AtomicInteger()

    @Implementation
    override fun registerDefaultNetworkCallback(
        callback: ConnectivityManager.NetworkCallback,
        handler: Handler,
    ) {
        registrationThread = Thread.currentThread()
        callback.onAvailable(checkNotNull(replayNetwork))
    }

    @Implementation
    override fun getActiveNetwork(): Network? {
        activeNetworkReads.incrementAndGet()
        return laggingActiveNetwork
    }

    @Implementation
    override fun getNetworkCapabilities(network: Network): NetworkCapabilities? {
        if (network != replayNetwork) return null
        replayCapabilitiesReads.incrementAndGet()
        return replayCapabilities
    }

    @Implementation
    override fun unregisterNetworkCallback(callback: ConnectivityManager.NetworkCallback) = Unit
}

/**
 * Runs snapshot work serially on IO, holding task 1 until task 2 (the seed)
 * has been submitted. Latches make the generation race independent of timing.
 */
private class GatedIoDispatcher : CoroutineDispatcher() {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "network-race-io").apply { isDaemon = true }
    }
    private val submissions = AtomicInteger()
    val firstTaskStarted = CountDownLatch(1)
    val secondTaskSubmitted = CountDownLatch(1)
    val secondTaskCompleted = CountDownLatch(1)
    val releaseFirstTask = CountDownLatch(1)

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        val submission = submissions.incrementAndGet()
        if (submission == 2) secondTaskSubmitted.countDown()
        executor.execute {
            if (submission == 1) {
                firstTaskStarted.countDown()
                // The test's bounded awaits and finally block always release
                // this gate; avoid a second, independent timeout in the IO thread.
                releaseFirstTask.await()
            }
            try {
                block.run()
            } finally {
                if (submission == 2) secondTaskCompleted.countDown()
            }
        }
    }

    fun close() {
        releaseFirstTask.countDown()
        executor.shutdownNow()
    }
}
