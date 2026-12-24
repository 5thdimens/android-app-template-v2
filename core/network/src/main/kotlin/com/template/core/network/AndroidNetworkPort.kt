package com.template.core.network

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.foundation.error.typeDisplayName
import com.template.core.foundation.log.Logger
import com.template.domain.network.model.NetworkState
import com.template.domain.network.model.NetworkTransport
import com.template.domain.network.port.NetworkPort
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [NetworkPort] backed by [ConnectivityManager] default-network callbacks.
 *
 * The manager is resolved once from the application context. Each
 * collector gets the current snapshot first, then platform-driven updates;
 * `unregisterNetworkCallback` runs in `awaitClose`, so cancelling a
 * collection never leaks a callback. Every callback/snapshot read is
 * contained: platform failures degrade to [NetworkState.OFFLINE] (the port
 * contract is never-throws, like `AndroidClipboardPort`).
 *
 * Validation semantics: `hasInternet` requires both `NET_CAPABILITY_INTERNET`
 * and `NET_CAPABILITY_VALIDATED` (the OS actually reached the internet —
 * captive portals report connected-but-unvalidated). `isMetered` is the
 * negation of `NET_CAPABILITY_NOT_METERED`.
 *
 * Callbacks arrive on the main looper, but the binder-backed snapshots
 * they trigger run on [DispatcherProvider.io] — never on the callback
 * thread. A [SnapshotGenerationGate] stamps each callback event with a
 * generation and lets only the newest, not-yet-emitted completion send,
 * so emissions stay in callback-event order (stale handover snapshots
 * are dropped) and cancellation invalidates in-flight work.
 * Registration failure closes the flow *exceptionally* with no seed
 * emission, so the retrying use case's budget counts resubscribes
 * honestly instead of resetting on a repeated seed; a transient OFFLINE between `onLost` of one
 * default network and `onAvailable` of the next is truthful platform
 * state, not flicker to suppress.
 */
class AndroidNetworkPort(
    context: Context,
    private val dispatchers: DispatcherProvider = DispatcherProvider.Default,
    private val logger: Logger? = null,
) : NetworkPort {

    private val appContext = context.applicationContext
    private val connectivity: ConnectivityManager? =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val handler = Handler(Looper.getMainLooper())

    override val state: Flow<NetworkState> = callbackFlow {
        val manager = connectivity
        if (manager == null) {
            trySend(NetworkState.OFFLINE)
            close()
            return@callbackFlow
        }
        // Default-network callbacks can overlap during a Wi-Fi<->cellular
        // handover: onAvailable(new) may arrive before onLost(old), or an
        // old network's capabilities may land after the new default is
        // active. Track the callback's current default network instead of
        // re-reading ConnectivityManager.activeNetwork (which can lag), so
        // a stale network can never overwrite the fresh state.
        val tracker = NetworkCallbackTracker()
        // Binder snapshots run on the IO dispatcher, never on the main
        // Handler the callbacks arrive on; the gate keeps emissions in
        // callback-event order and drops stale completions.
        val gate = SnapshotGenerationGate()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                tracker.onAvailable(network)
                val generation = gate.nextGeneration()
                launch(dispatchers.io) {
                    val state = snapshotFor(network, manager)
                    gate.emitIfCurrent(generation) { trySend(state) }
                }
            }

            override fun onCapabilitiesChanged(
                network: Network,
                capabilities: NetworkCapabilities,
            ) {
                if (tracker.onCapabilitiesChanged(network)) {
                    // The delivered capabilities are already parcelled, so
                    // mapping them is pure (no binder read) — but the
                    // emission still takes a generation so it cannot
                    // overtake an in-flight snapshot from an earlier event.
                    val generation = gate.nextGeneration()
                    val state = try {
                        mapCapabilities(capabilities)
                    } catch (t: Exception) {
                        logger?.warn(TAG, "Network capabilities mapping failed (${t.typeDisplayName()})")
                        NetworkState.OFFLINE
                    }
                    gate.emitIfCurrent(generation) { trySend(state) }
                }
            }

            override fun onLost(network: Network) {
                if (!tracker.onLost(network)) return
                // If activeNetwork still points at the just-lost network,
                // ignore its stale capabilities instead of reporting it as
                // connected; a new default's onAvailable will follow.
                val generation = gate.nextGeneration()
                launch(dispatchers.io) {
                    val state = snapshot(manager, excludeNetwork = network)
                    gate.emitIfCurrent(generation) { trySend(state) }
                }
            }

            override fun onUnavailable() {
                tracker.reset()
                // No binder read needed; gated so a stale in-flight
                // snapshot can never emit CONNECTED after this OFFLINE.
                val generation = gate.nextGeneration()
                gate.emitIfCurrent(generation) { trySend(NetworkState.OFFLINE) }
            }
        }
        // Reserve the seed's generation BEFORE registering. Registration can
        // replay onAvailable synchronously on the collecting thread; that
        // callback must be newer than the seed even when its IO snapshot is
        // still in flight when registration returns. Stamping the seed after
        // registration would instead let a lagging activeNetwork seed
        // invalidate that fresher callback and emit stale state (or OFFLINE).
        val seedGeneration = gate.nextGeneration()
        try {
            // minSdk 26: the Handler overload is always available.
            manager.registerDefaultNetworkCallback(callback, handler)
        } catch (t: Exception) {
            logger?.error(TAG, "registerDefaultNetworkCallback failed", t)
            // Exceptional close with NO seed emission first: a seed here
            // would reset the use-case retry budget on every resubscribe
            // and loop forever on persistent registration failure. The
            // use case degrades to OFFLINE after its retries exhaust.
            close(t)
            return@callbackFlow
        }
        // Launch the seed only after successful registration, preserving the
        // exceptional-close behavior above. Any registration replay took a
        // later generation, so this older snapshot cannot replace its fresh
        // state; without a replay the seed remains latest and emits first.
        launch(dispatchers.io) {
            val seed = snapshot(manager)
            gate.emitIfCurrent(seedGeneration) { trySend(seed) }
        }
        awaitClose {
            // Invalidate in-flight snapshot completions before
            // unregistering: a completion racing cancellation must stay
            // silent instead of sending into a closing flow.
            gate.cancel()
            try {
                manager.unregisterNetworkCallback(callback)
            } catch (t: Exception) {
                // Already unregistered / manager gone: nothing to release.
            }
        }
    }
        // Unlimited downstream buffer: callbackFlow's internal channel
        // (64) is drained by the buffer forwarder even while the collector
        // is stalled, so a callback burst can no longer trySend-drop the
        // FINAL state update (the gates advance their marks on send).
        .buffer(Channel.UNLIMITED)
        .distinctUntilChanged()

    override suspend fun current(): NetworkState {
        val manager = connectivity ?: return NetworkState.OFFLINE
        return withContext(dispatchers.io) { snapshot(manager) }
    }

    override fun openNetworkSettings() {
        val intents = listOf(
            Intent(Settings.ACTION_WIFI_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in intents) {
            try {
                appContext.startActivity(
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                return
            } catch (t: Exception) {
                // Try the next fallback; no inline activity may exist (TV etc.).
            }
        }
    }

    private fun snapshot(
        manager: ConnectivityManager,
        excludeNetwork: Network? = null,
    ): NetworkState = try {
        val network = manager.activeNetwork ?: return NetworkState.OFFLINE
        if (network == excludeNetwork) return NetworkState.OFFLINE
        val capabilities = manager.getNetworkCapabilities(network)
            ?: return NetworkState.OFFLINE
        mapCapabilities(capabilities)
    } catch (t: Exception) {
        // Fixed message + class name only via the logger's release gating:
        // binder failures must not embed platform detail in permanent logs
        // beyond the exception type. Degrades to OFFLINE per contract.
        logger?.warn(TAG, "Network snapshot failed (${t.typeDisplayName()})")
        NetworkState.OFFLINE
    }

    private fun snapshotFor(
        network: Network,
        manager: ConnectivityManager,
    ): NetworkState = try {
        val capabilities = manager.getNetworkCapabilities(network)
            ?: return NetworkState.OFFLINE
        mapCapabilities(capabilities)
    } catch (t: Exception) {
        // Capabilities changed under us; fall back to a fresh read.
        snapshot(manager)
    }

    private fun mapCapabilities(capabilities: NetworkCapabilities): NetworkState {
        val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        return NetworkState(
            isConnected = true,
            hasInternet = hasInternet,
            isMetered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            transport = mapTransport(capabilities),
        )
    }

    private fun mapTransport(capabilities: NetworkCapabilities): NetworkTransport = when {
        // VPN first: a tunneled default network reports the underlying
        // transport too on some API levels, but the truthful answer to
        // "what carries my traffic" is the tunnel. The single-transport
        // model cannot name both; isMetered still reflects the underlying
        // network via NOT_METERED.
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ->
            NetworkTransport.VPN

        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
            NetworkTransport.WIFI

        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
            NetworkTransport.CELLULAR

        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
            NetworkTransport.ETHERNET

        else -> NetworkTransport.OTHER
    }

    private companion object {
        const val TAG = "Network"
    }
}

/**
 * Orders asynchronous snapshot completions against the callback event
 * stream. Each callback event takes a monotonically increasing generation
 * via [nextGeneration]; when its off-thread snapshot completes,
 * [emitIfCurrent] runs the emission only if that generation is still the
 * newest and has not already emitted.
 *
 * Check-and-emit is atomic under one lock and generations never go
 * backwards, so emissions always land in callback-event order: an older
 * generation can never emit after a newer one, stale completions are
 * dropped, and each generation emits at most once. [cancel] (called from
 * `awaitClose`) invalidates every in-flight generation so a completion
 * racing cancellation stays silent. Android-free so the ordering rules
 * are JVM-testable.
 */
internal class SnapshotGenerationGate {
    private val lock = Any()
    private var latestGeneration = 0L
    private var lastEmitted = 0L
    private var cancelled = false

    /** Generation stamp for a new callback event (callback thread). */
    fun nextGeneration(): Long = synchronized(lock) { ++latestGeneration }

    /**
     * Runs [emit] iff [generation] is still the newest, has not already
     * emitted, and the gate is not cancelled. Returns true iff [emit] ran.
     */
    fun emitIfCurrent(generation: Long, emit: () -> Unit): Boolean = synchronized(lock) {
        if (cancelled || generation != latestGeneration || generation <= lastEmitted) {
            false
        } else {
            lastEmitted = generation
            emit()
            true
        }
    }

    /** Invalidates all in-flight generations (collection cancelled/closed). */
    fun cancel() {
        synchronized(lock) {
            cancelled = true
        }
    }
}

/**
 * Tracks which network is currently the default from the callback stream.
 * Platform callbacks can overlap during a handover; only events belonging
 * to the current default network may update the exposed state. Confined
 * to the callback (main Handler) thread — snapshot completions run on the
 * IO dispatcher and never touch it. Kept Android-free so the transition
 * rules are JVM-testable.
 */
internal class NetworkCallbackTracker {
    private var current: Any? = null

    fun onAvailable(network: Any) {
        current = network
    }

    fun onCapabilitiesChanged(network: Any): Boolean = network == current

    /** Returns true iff [network] was the current default (now cleared). */
    fun onLost(network: Any): Boolean {
        if (network != current) return false
        current = null
        return true
    }

    fun reset() {
        current = null
    }
}
