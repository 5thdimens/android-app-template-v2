package com.template.domain.network.model

/**
 * Transport of the active network (domain vocabulary — no Android types).
 * The Android capability constants (`TRANSPORT_WIFI`, …) are mapped to this
 * enum once, inside `:core:network`.
 */
enum class NetworkTransport {
    WIFI, CELLULAR, ETHERNET, VPN, OTHER,
}

/**
 * Snapshot of the device's default network, as reported by the OS.
 *
 * [isConnected] says a default network exists; [hasInternet] additionally
 * requires the platform to have *validated* internet reachability
 * (`NET_CAPABILITY_VALIDATED`), so a captive-portal / no-uplink Wi-Fi is
 * connected-but-offline. [isMetered] mirrors the platform per-network
 * metered flag (mobile data, or Wi-Fi the OS treats as metered) so callers
 * can defer large syncs. [transport] is null when there is no default
 * network.
 *
 * This is observation only: an app cannot toggle radios (Android 10+), so
 * "control" is reacting to this state and deep-linking to system Settings.
 */
data class NetworkState(
    val isConnected: Boolean,
    val hasInternet: Boolean,
    val isMetered: Boolean,
    val transport: NetworkTransport? = null,
) {
    /** True iff traffic can actually reach the internet right now. */
    val isOnline: Boolean get() = isConnected && hasInternet

    companion object {
        /** No default network at all. */
        val OFFLINE = NetworkState(
            isConnected = false,
            hasInternet = false,
            isMetered = false,
            transport = null,
        )
    }
}
