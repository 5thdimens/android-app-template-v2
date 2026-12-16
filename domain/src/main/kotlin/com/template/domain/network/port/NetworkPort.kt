package com.template.domain.network.port

import com.template.domain.network.model.NetworkState
import kotlinx.coroutines.flow.Flow

/**
 * Network-connectivity port (infrastructure like `:domain`'s
 * `PermissionPort`): implementations (`:core:network`) report OS network
 * state; they never perform I/O themselves and never throw.
 *
 * Contract differences from connectivity *transport*: this port does not
 * send/receive anything (no `INTERNET` permission here — the HTTP client
 * lives in `:core:remote` and *consumes* this port) — it tells callers
 * whether/when traffic *can* flow so sync/jobs/UI can react.
 */
interface NetworkPort {

    /**
     * Hot-ish observation stream: each collector first receives a snapshot
     * of the current default network, then one emission per OS-reported
     * change, de-duplicated (`distinctUntilChanged` over [NetworkState]).
     * Cancelling the collection unregisters that collector's callback.
     */
    val state: Flow<NetworkState>

    /** One-shot snapshot of the current default network. Never throws. */
    suspend fun current(): NetworkState

    /**
     * Opens the system wireless/network Settings screen (the only legal way
     * to "control" the radio from an app). Best-effort: implementations
     * swallow platform failures (no resolvable activity) silently.
     */
    fun openNetworkSettings()
}
