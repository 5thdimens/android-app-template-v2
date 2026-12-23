package com.template.domain

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.location.model.LocationFix
import com.template.domain.location.model.LocationPriority
import com.template.domain.location.model.LocationRequest
import com.template.domain.location.usecase.GetCurrentLocationUseCase
import com.template.domain.location.usecase.ObserveLocationUpdatesUseCase
import com.template.domain.network.model.NetworkState
import com.template.domain.network.model.NetworkTransport
import com.template.domain.network.port.NetworkPort
import com.template.domain.network.usecase.ObserveNetworkUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class NetworkLocationTest {

    // -- NetworkState -------------------------------------------------------

    @Test
    fun online_requiresConnectedAndValidated() {
        assertTrue(
            NetworkState(
                isConnected = true,
                hasInternet = true,
                isMetered = false,
                transport = NetworkTransport.WIFI,
            ).isOnline,
        )
        // Captive portal: connected but unvalidated -> not online.
        assertFalse(
            NetworkState(
                isConnected = true,
                hasInternet = false,
                isMetered = false,
                transport = NetworkTransport.WIFI,
            ).isOnline,
        )
        assertFalse(NetworkState.OFFLINE.isOnline)
        assertEquals(null, NetworkState.OFFLINE.transport)
    }

    // -- Location models ------------------------------------------------------

    @Test
    fun locationFix_validatesCoordinatesLikeSurvey() {
        LocationFix(latitude = 90.0, longitude = 180.0, capturedAtMillis = 0L)
        LocationFix(latitude = -90.0, longitude = -180.0, capturedAtMillis = 1L)
        expectIllegalArgument("latitude 91") {
            LocationFix(latitude = 91.0, longitude = 0.0, capturedAtMillis = 0L)
        }
        expectIllegalArgument("longitude -181") {
            LocationFix(latitude = 0.0, longitude = -181.0, capturedAtMillis = 0L)
        }
        expectIllegalArgument("negative accuracy") {
            LocationFix(
                latitude = 0.0, longitude = 0.0,
                accuracyMeters = -1f, capturedAtMillis = 0L,
            )
        }
        expectIllegalArgument("negative timestamp") {
            LocationFix(latitude = 0.0, longitude = 0.0, capturedAtMillis = -1L)
        }
    }

    @Test
    fun locationFix_rejectsNonFiniteOptionalsAndOutOfRangeBearing() {
        // Negative altitude is legitimate (below sea level); non-finite is not.
        LocationFix(
            latitude = 31.0, longitude = 35.0,
            altitudeMeters = -400.0, bearingDegrees = 360f, capturedAtMillis = 0L,
        )
        expectIllegalArgument("NaN altitude") {
            LocationFix(latitude = 0.0, longitude = 0.0, altitudeMeters = Double.NaN, capturedAtMillis = 0L)
        }
        expectIllegalArgument("infinite altitude") {
            LocationFix(
                latitude = 0.0, longitude = 0.0,
                altitudeMeters = Double.POSITIVE_INFINITY, capturedAtMillis = 0L,
            )
        }
        expectIllegalArgument("NaN bearing") {
            LocationFix(latitude = 0.0, longitude = 0.0, bearingDegrees = Float.NaN, capturedAtMillis = 0L)
        }
        expectIllegalArgument("negative bearing") {
            LocationFix(latitude = 0.0, longitude = 0.0, bearingDegrees = -1f, capturedAtMillis = 0L)
        }
        expectIllegalArgument("bearing over 360") {
            LocationFix(latitude = 0.0, longitude = 0.0, bearingDegrees = 360.1f, capturedAtMillis = 0L)
        }
        expectIllegalArgument("infinite accuracy") {
            LocationFix(
                latitude = 0.0, longitude = 0.0,
                accuracyMeters = Float.POSITIVE_INFINITY, capturedAtMillis = 0L,
            )
        }
        expectIllegalArgument("NaN latitude") {
            LocationFix(latitude = Double.NaN, longitude = 0.0, capturedAtMillis = 0L)
        }
    }

    @Test
    fun locationRequest_validatesAndPresets() {
        expectIllegalArgument("interval 0") { LocationRequest(intervalMs = 0) }
        expectIllegalArgument("timeout 0") { LocationRequest(timeoutMs = 0) }
        expectIllegalArgument("distance -1") { LocationRequest(minDistanceMeters = -1f) }
        expectIllegalArgument("distance NaN") { LocationRequest(minDistanceMeters = Float.NaN) }
        expectIllegalArgument("distance +Inf") {
            LocationRequest(minDistanceMeters = Float.POSITIVE_INFINITY)
        }

        assertEquals(LocationPriority.HIGH_ACCURACY, LocationRequest.HIGH_ACCURACY.priority)
        assertEquals(LocationPriority.BALANCED, LocationRequest.BALANCED.priority)
        assertEquals(
            LocationRequest.BALANCED.priority,
            LocationRequest().priority,
        )
    }

    // -- ObserveNetworkUseCase --------------------------------------------------

    @Test
    fun observeNetwork_emitsPortStates() = runTest {
        val port = FakeNetworkPort(NetworkState.OFFLINE)
        val useCase = ObserveNetworkUseCase(port)
        val online = NetworkState(
            isConnected = true,
            hasInternet = true,
            isMetered = true,
            transport = NetworkTransport.CELLULAR,
        )

        val first = useCase().take(1).first()
        assertEquals(NetworkState.OFFLINE, first)

        port.set(online)
        assertEquals(online, useCase.current().getOrNull())
    }

    @Test
    fun observeNetwork_throwingPort_degradesToOfflineEmission() = runTest {
        val port = FakeNetworkPort().apply {
            stateThrowable = IllegalStateException("binder died")
        }
        val emissions = ObserveNetworkUseCase(port)().toList()
        assertEquals(listOf(NetworkState.OFFLINE), emissions)
    }

    @Test
    fun observeNetwork_transientThrow_retriesAndEmits() = runTest {
        // First collection throws (e.g. exceptional close from a failed
        // platform registration); the use-case retry must resubscribe and
        // surface the recovered emission instead of degrading forever.
        var collections = 0
        val port = object : NetworkPort {
            override val state: Flow<NetworkState>
                get() = flow {
                    collections++
                    if (collections == 1) throw IllegalStateException("binder died")
                    emit(NetworkState.OFFLINE)
                }

            override suspend fun current(): NetworkState = NetworkState.OFFLINE

            override fun openNetworkSettings() = Unit
        }
        val first = ObserveNetworkUseCase(port)().first()
        assertEquals(NetworkState.OFFLINE, first)
        assertEquals(2, collections)
    }

    @Test
    fun observeNetwork_synchronousGetterFailure_isRetriedAndContained() = runTest {
        var acquisitions = 0
        val port = object : NetworkPort {
            override val state: Flow<NetworkState>
                get() {
                    acquisitions++
                    throw IllegalStateException("getter died")
                }

            override suspend fun current(): NetworkState = NetworkState.OFFLINE
            override fun openNetworkSettings() = Unit
        }

        val emissions = ObserveNetworkUseCase(port)().toList()

        assertEquals(listOf(NetworkState.OFFLINE), emissions)
        assertEquals(4, acquisitions) // initial acquisition + three retries
    }

    @Test
    fun observeNetwork_persistentFailureAfterSeed_degradesInsteadOfLooping() = runTest {
        // Port re-emits its OFFLINE seed before EVERY failed registration.
        // The seed must not reset the retry budget per resubscribe, or
        // collection loops forever (~100ms cycle + log churn). Expect:
        // initial + 3 retries = 4 collections, then terminal OFFLINE.
        var collections = 0
        val port = object : NetworkPort {
            override val state: Flow<NetworkState>
                get() = flow {
                    collections++
                    emit(NetworkState.OFFLINE)
                    throw SecurityException("register failed")
                }

            override suspend fun current(): NetworkState = NetworkState.OFFLINE

            override fun openNetworkSettings() = Unit
        }
        val emissions = ObserveNetworkUseCase(port)().toList()
        assertEquals(4, collections)
        assertTrue(emissions.isNotEmpty() && emissions.all { it == NetworkState.OFFLINE })
        assertEquals(NetworkState.OFFLINE, emissions.last())
    }

    @Test
    fun observeNetwork_openSettingsDelegates() {
        val port = FakeNetworkPort()
        ObserveNetworkUseCase(port).openNetworkSettings()
        assertEquals(1, port.openSettingsCalls)
    }

    // -- location use cases -------------------------------------------------------

    @Test
    fun getCurrentLocation_passesThroughPortSuccessAndRequest() = runTest {
        val port = FakeLocationPort()
        val result = GetCurrentLocationUseCase(port)(LocationRequest.HIGH_ACCURACY)
        val fix = (result as Result.Success).value
        assertEquals(37.7749, fix.latitude, 0.0)
        assertEquals(LocationRequest.HIGH_ACCURACY, port.lastRequest)
    }

    @Test
    fun getCurrentLocation_throwingPort_surfacesAsFailureNotThrow() = runTest {
        // Genuinely throwing port: the use case must contain it as a typed
        // System(LOCATION) failure, never let it escape into the caller.
        val throwingPort = FakeLocationPort().apply {
            currentThrowable = SecurityException("denied")
        }
        val contained = GetCurrentLocationUseCase(throwingPort)()
        assertTrue(contained is Result.Failure)
        assertEquals(
            "ERR_LOCATION_CURRENT_FAILED",
            (contained as Result.Failure).error.code,
        )
        assertTrue(contained.error is AppError.System)

        // And a typed port failure passes through untouched.
        val port = FakeLocationPort().apply {
            currentResult = Result.Failure(
                AppError.Business(
                    code = "ERR_LOCATION_PERMISSION_DENIED",
                    message = "Location permission not granted",
                    userFacingKey = "location_error_permission_denied",
                ),
            )
        }
        val result = GetCurrentLocationUseCase(port)()
        assertTrue(result is Result.Failure)
        assertEquals(
            "ERR_LOCATION_PERMISSION_DENIED",
            (result as Result.Failure).error.code,
        )
    }

    @Test
    fun getCurrentLocation_extremeTimeout_doesNotOverflow() = runTest {
        // timeoutMs + grace must saturate, not wrap negative (which would
        // time out / throw before the port even runs).
        val port = FakeLocationPort()
        val result = GetCurrentLocationUseCase(port)(
            LocationRequest(timeoutMs = Long.MAX_VALUE),
        )
        assertTrue(result is Result.Success)
    }

    @Test
    fun getCurrentLocation_isEnabledFailure_isFalseNotThrow() = runTest {
        val port = object : FakeLocationPort() {
            override suspend fun isEnabled(): Boolean = throw IllegalStateException("boom")
        }
        assertFalse(GetCurrentLocationUseCase(port).isEnabled())
    }

    @Test
    fun observeLocationUpdates_throwingPort_emitsTypedFailure() = runTest {
        val port = FakeLocationPort().apply {
            updatesOverride = flow { throw IllegalStateException("manager died") }
        }
        val emissions = ObserveLocationUpdatesUseCase(port)().toList()
        assertEquals(1, emissions.size)
        val failure = emissions.single() as Result.Failure
        assertTrue(failure.error is AppError.System)
        assertEquals("ERR_LOCATION_OBSERVE_FAILED", failure.error.code)
    }

    @Test
    fun observeLocationUpdates_synchronousFactoryFailure_isRetriedAndContained() = runTest {
        var acquisitions = 0
        val port = object : FakeLocationPort() {
            override fun updates(request: LocationRequest): Flow<AppResult<LocationFix>> {
                acquisitions++
                throw IllegalStateException("factory died")
            }
        }

        val emissions = ObserveLocationUpdatesUseCase(port)().toList()

        assertEquals(1, emissions.size)
        val failure = emissions.single() as Result.Failure
        assertEquals("ERR_LOCATION_OBSERVE_FAILED", failure.error.code)
        assertEquals(4, acquisitions) // initial acquisition + three retries
    }

    @Test
    fun observeLocationUpdates_transientThrow_retriesAndEmits() = runTest {
        var collections = 0
        val port = FakeLocationPort().apply {
            updatesOverride = flow {
                collections++
                if (collections == 1) throw IllegalStateException("manager died")
                emit(currentResult)
            }
        }
        val emissions = ObserveLocationUpdatesUseCase(port)().take(1).toList()
        assertEquals(1, emissions.size)
        assertTrue(emissions.single() is Result.Success)
        assertEquals(2, collections)
    }

    @Test
    fun observeLocationUpdates_passesThroughFixes() = runTest {
        val port = FakeLocationPort()
        val emissions = ObserveLocationUpdatesUseCase(port)(LocationRequest.BALANCED).toList()
        assertEquals(1, emissions.size)
        assertTrue(emissions.single() is Result.Success)
        assertEquals(LocationRequest.BALANCED, port.lastRequest)
    }

    private fun expectIllegalArgument(label: String, block: () -> Unit) {
        try {
            block()
            fail("expected IllegalArgumentException for $label")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }
}
