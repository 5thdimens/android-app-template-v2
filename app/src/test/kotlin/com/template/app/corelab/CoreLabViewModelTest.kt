package com.template.app.corelab

import com.template.core.foundation.clipboard.ClipboardPort
import com.template.core.notifications.DefaultNotificationCenter
import com.template.domain.location.model.LocationFix
import com.template.domain.location.model.LocationRequest
import com.template.domain.location.port.LocationPort
import com.template.domain.location.usecase.GetCurrentLocationUseCase
import com.template.domain.location.usecase.ObserveLocationUpdatesUseCase
import com.template.domain.network.model.NetworkState
import com.template.domain.network.port.NetworkPort
import com.template.domain.network.usecase.ObserveNetworkUseCase
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.port.PermissionPort
import com.template.domain.permission.usecase.CheckPermissionUseCase
import com.template.domain.permission.usecase.RecordPermissionOutcomeUseCase
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLabViewModelTest {

    @Test
    fun overlappingRefreshes_slowOlderRefreshCannotOverwriteNewerGrant() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            val permPort = FakeLocationPermPort(initiallyGranted = false)
            val locPort = GatedLocationPort()
            val vm = CoreLabViewModel(
                observeNetwork = ObserveNetworkUseCase(StubNetworkPort),
                getCurrentLocation = GetCurrentLocationUseCase(locPort),
                observeLocationUpdates = ObserveLocationUpdatesUseCase(locPort),
                checkPermission = CheckPermissionUseCase(permPort),
                recordPermissionOutcome = RecordPermissionOutcomeUseCase(permPort),
                clipboard = StubClipboard,
                notifier = DefaultNotificationCenter(),
            )

            // R1 (initial refresh) has already read permission=Denied and is now
            // suspended inside location isEnabled().
            assertTrue("initial refresh should reach gated isEnabled", locPort.firstIsEnabledEntered.isCompleted)

            // User grants permission: R2 arrives and would read Granted.
            permPort.granted = true
            vm.refresh()

            // Now let R1 finish. Without serialization R1 publishes its stale
            // Denied AFTER R2 already published Granted. With refreshMutex,
            // R2 runs strictly after R1 and publishes Granted last.
            locPort.releaseFirstIsEnabled.complete(Unit)
            advanceUntilIdle()

            assertEquals(PermissionState.Granted, vm.state.value.locationPermission)
        } finally {
            Dispatchers.resetMain()
        }
    }

    private class FakeLocationPermPort(initiallyGranted: Boolean) : PermissionPort {
        @Volatile var granted: Boolean = initiallyGranted
        override suspend fun check(permission: AppPermission): PermissionState =
            if (granted) PermissionState.Granted else PermissionState.Denied(canAskAgain = true)
        override fun observe(permission: AppPermission): Flow<PermissionState> =
            flowOf(if (granted) PermissionState.Granted else PermissionState.Denied(canAskAgain = true))
        override suspend fun recordRequestOutcome(permission: AppPermission, outcomeGranted: Boolean) {
            if (outcomeGranted) granted = true
        }
    }

    private class GatedLocationPort : LocationPort {
        val firstIsEnabledEntered = CompletableDeferred<Unit>()
        val releaseFirstIsEnabled = CompletableDeferred<Unit>()
        private var calls = 0

        override suspend fun isEnabled(): Boolean {
            calls++
            if (calls == 1) {
                firstIsEnabledEntered.complete(Unit)
                releaseFirstIsEnabled.await()
            }
            return true
        }

        override suspend fun current(request: LocationRequest): com.template.core.foundation.result.AppResult<LocationFix> =
            com.template.core.foundation.result.Result.Failure(
            com.template.core.foundation.error.AppError.System(
                code = "unused",
                message = "unused",
                subsystem = com.template.core.foundation.error.AppError.Subsystem.LOCATION,
            ),
        )
        override fun updates(request: LocationRequest): Flow<com.template.core.foundation.result.AppResult<LocationFix>> =
            flowOf(com.template.core.foundation.result.Result.Success(LocationFix(0.0, 0.0, capturedAtMillis = Instant.EPOCH.toEpochMilli())))
        override suspend fun lastKnown() = current(LocationRequest.BALANCED)
        override fun openLocationSettings() = Unit
    }

    private object StubNetworkPort : NetworkPort {
        override val state: Flow<NetworkState> = flowOf(NetworkState.OFFLINE)
        override suspend fun current(): NetworkState = NetworkState.OFFLINE
        override fun openNetworkSettings() = Unit
    }

    private object StubClipboard : ClipboardPort {
        override fun copyText(text: String, label: String?) = true
        override fun getText(): String? = null
        override fun hasText() = false
        override fun clear() = Unit
    }
}
