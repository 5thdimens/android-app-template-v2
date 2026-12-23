package com.template.core.location

import android.Manifest
import android.content.Context
import android.location.Location
import android.location.LocationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.core.foundation.result.Result
import com.template.core.foundation.time.Clock
import com.template.domain.location.model.LocationRequest
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class AndroidLocationPortDeadlineTest {

    @Test
    fun current_gatedPreflight_timesOutBeforeLateCacheSuccessWithoutRegistration() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        automation.grantRuntimePermission(context.packageName, Manifest.permission.ACCESS_FINE_LOCATION)
        automation.grantRuntimePermission(context.packageName, Manifest.permission.ACCESS_COARSE_LOCATION)

        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val shadowManager = Shadows.shadowOf(manager)
        shadowManager.setLocationEnabled(true)
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )
        val nowMs = 1_700_000_000_000L
        for (provider in providers) {
            shadowManager.setProviderEnabled(provider, true)
            shadowManager.setLastKnownLocation(
                provider,
                Location(provider).apply {
                    latitude = 37.7749
                    longitude = -122.4194
                    time = nowMs
                },
            )
        }

        val preflightEntered = CompletableDeferred<Unit>()
        val releasePreflight = CompletableDeferred<Unit>()
        val testIo = StandardTestDispatcher(testScheduler)
        val dispatchers = object : DispatcherProvider {
            override val main: CoroutineDispatcher = Dispatchers.Unconfined
            override val io: CoroutineDispatcher = testIo
            override val default: CoroutineDispatcher = Dispatchers.Default
            override val unconfined: CoroutineDispatcher = Dispatchers.Unconfined
        }
        val port = AndroidLocationPort(
            context = context,
            dispatchers = dispatchers,
            clock = Clock { Instant.ofEpochMilli(nowMs) },
            preflightInterceptor = {
                preflightEntered.complete(Unit)
                releasePreflight.await()
            },
        )

        val current = async { port.current(LocationRequest(timeoutMs = 1_000L)) }
        try {
            runCurrent()
            assertTrue("current() never reached the preflight gate", preflightEntered.isCompleted)

            // Expire the request while preflight is still gated. The old code had
            // not started its timeout yet and subsequently returned the fresh cache.
            advanceTimeBy(1_001L)
            runCurrent()
            val completedBeforeRelease = current.isCompleted
            releasePreflight.complete(Unit)
            runCurrent()
            val result = current.await()

            assertTrue("expected timeout rather than late cache success, was $result", result is Result.Failure)
            assertEquals("ERR_LOCATION_TIMEOUT", (result as Result.Failure).error.code)
            assertTrue("deadline did not fire while preflight was gated", completedBeforeRelease)
            assertTrue(
                "timeout left a location listener registered",
                shadowManager.getLocationUpdateListeners().isEmpty(),
            )
            val registrations = providers.flatMap { shadowManager.getLocationRequests(it) }
            assertTrue("timeout left a provider registration behind: $registrations", registrations.isEmpty())
        } finally {
            releasePreflight.complete(Unit)
            current.cancel()
        }
    }
}
