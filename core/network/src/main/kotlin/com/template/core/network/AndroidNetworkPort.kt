package com.template.core.network

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.foundation.log.Logger
import com.template.domain.network.model.NetworkState
import com.template.domain.network.model.NetworkTransport
import com.template.domain.network.port.NetworkPort
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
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
 * Runs callbacks on the main looper so `trySend` ordering vs collectors on
 * Main is deterministic; snapshots are cheap binder reads. Registration
 * failure closes the flow *exceptionally* (after the OFFLINE snapshot) so
 * the retrying use case can resubscribe instead of parking on a dead
 * stream; a transient OFFLINE between `onLost` of one default network and
 * `onAvailable` of the next is truthful platform state, not flicker to
 * suppress.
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
        // Seed before registering: registration replays onAvailable for the
        // current default network, distinctUntilChanged drops the dupe.
        trySend(snapshot(manager))
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(snapshot(manager))
            }

            override fun onCapabilitiesChanged(
                network: Network,
                capabilities: NetworkCapabilities,
            ) {
                // Only the *default* network drives the state (the callback
                // is default-network-scoped, but stay defensive).
                if (network == manager.activeNetwork) trySend(snapshot(manager, capabilities))
            }

            override fun onLost(network: Network) {
                trySend(snapshot(manager))
            }

            override fun onUnavailable() {
                trySend(NetworkState.OFFLINE)
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.registerDefaultNetworkCallback(callback, handler)
            } else {
                @Suppress("DEPRECATION")
                manager.registerDefaultNetworkCallback(callback)
            }
        } catch (t: Exception) {
            logger?.error(TAG, "registerDefaultNetworkCallback failed", t)
            trySend(NetworkState.OFFLINE)
            // Exceptional close (not a plain complete): the buffered
            // OFFLINE is still delivered first, then the collector sees
            // the failure and the use-case retry can resubscribe.
            close(t)
            return@callbackFlow
        }
        awaitClose {
            try {
                manager.unregisterNetworkCallback(callback)
            } catch (t: Exception) {
                // Already unregistered / manager gone: nothing to release.
            }
        }
    }.distinctUntilChanged()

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

    private fun snapshot(manager: ConnectivityManager): NetworkState = try {
        val network = manager.activeNetwork ?: return NetworkState.OFFLINE
        val capabilities = manager.getNetworkCapabilities(network)
            ?: return NetworkState.OFFLINE
        mapCapabilities(capabilities)
    } catch (t: Exception) {
        // Fixed message + class name only via the logger's release gating:
        // binder failures must not embed platform detail in permanent logs
        // beyond the exception type. Degrades to OFFLINE per contract.
        logger?.warn(TAG, "Network snapshot failed (${t.javaClass.simpleName})")
        NetworkState.OFFLINE
    }

    private fun snapshot(
        manager: ConnectivityManager,
        capabilities: NetworkCapabilities,
    ): NetworkState = try {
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
