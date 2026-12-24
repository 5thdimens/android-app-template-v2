package com.template.core.location

import android.Manifest
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.template.core.foundation.result.Result
import com.template.domain.location.model.LocationRequest
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class LocationClockAndProviderEdgeTest {

    private fun grantAndEnable(context: Context): LocationManager {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.grantRuntimePermission(context.packageName, Manifest.permission.ACCESS_FINE_LOCATION)
        automation.grantRuntimePermission(context.packageName, Manifest.permission.ACCESS_COARSE_LOCATION)
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val shadow = Shadows.shadowOf(manager)
        shadow.setLocationEnabled(true)
        for (provider in listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )) {
            shadow.setProviderEnabled(provider, true)
            shadow.setLastKnownLocation(provider, null)
        }
        return manager
    }

    private fun satelliteFix(provider: String, epochMillis: Long): Location = Location(provider).apply {
        latitude = 37.7749
        longitude = -122.4194
        time = epochMillis
        elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
    }

    @Test
    fun current_gnssSatelliteUtcAheadOfDeviceWallClock_stillSucceeds() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = grantAndEnable(context)
        val shadow = Shadows.shadowOf(manager)

        // Offline/manual-clock device whose wall clock is 10 minutes behind true
        // satellite UTC. GNSS Location.getTime() is satellite UTC (ahead of the
        // device's wall clock); monotonic elapsed time still accepts the fix.
        val satelliteTime = System.currentTimeMillis() + 600_000L
        val fix = satelliteFix(LocationManager.GPS_PROVIDER, satelliteTime)
        val port = AndroidLocationPort(context)

        val deferred: Deferred<com.template.core.foundation.result.AppResult<com.template.domain.location.model.LocationFix>> =
            async(Dispatchers.IO) { port.current(LocationRequest.HIGH_ACCURACY) }
        val deadline = System.currentTimeMillis() + 15_000L
        while (!deferred.isCompleted && System.currentTimeMillis() < deadline) {
            for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                runCatching { shadow.simulateLocation(provider, fix) }
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10L)
        }

        assertTrue("one-shot never completed", deferred.isCompleted)
        val result = deferred.await()
        assertTrue("expected Success, was $result", result is Result.Success)
        assertEquals(satelliteTime, (result as Result.Success<*>).value.let { (it as com.template.domain.location.model.LocationFix).capturedAtMillis })
    }

    @Test
    fun updates_gnssSatelliteUtcAheadOfDeviceWallClock_isNotSilentlyDropped() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = grantAndEnable(context)
        val shadow = Shadows.shadowOf(manager)

        val satelliteTime = System.currentTimeMillis() + 600_000L
        val fix = satelliteFix(LocationManager.GPS_PROVIDER, satelliteTime)
        val port = AndroidLocationPort(context)

        val firstJob = async(Dispatchers.IO) {
            withTimeoutOrNull(5_000L) {
                port.updates(LocationRequest.HIGH_ACCURACY).firstOrNull()
            }
        }
        val deadline = System.currentTimeMillis() + 12_000L
        while (!firstJob.isCompleted && System.currentTimeMillis() < deadline) {
            runCatching { shadow.simulateLocation(LocationManager.GPS_PROVIDER, fix) }
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10L)
        }

        assertTrue("live stream never emitted", firstJob.isCompleted)
        val first = firstJob.await()
        assertNotNull("live stream stayed silent on satellite-UTC fix ahead of wall clock", first)
        assertTrue("expected live Success, was $first", first is Result.Success)
        assertEquals(satelliteTime, (first as Result.Success<*>).value.let { (it as com.template.domain.location.model.LocationFix).capturedAtMillis })
    }

    @Test
    fun current_providerDisabledMidFetch_reportsProviderOffNotTimeout() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = grantAndEnable(context)
        val shadow = Shadows.shadowOf(manager)
        val port = AndroidLocationPort(context)

        val deferred = async(Dispatchers.IO) {
            port.current(LocationRequest.BALANCED.copy(timeoutMs = 4_000L))
        }
        // Let preflight + provider registration start before toggling off.
        val settleUntil = System.currentTimeMillis() + 300L
        while (System.currentTimeMillis() < settleUntil) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10L)
        }
        shadow.setLocationEnabled(false)
        shadow.setProviderEnabled(LocationManager.GPS_PROVIDER, false)
        shadow.setProviderEnabled(LocationManager.NETWORK_PROVIDER, false)

        val deadline = System.currentTimeMillis() + 10_000L
        while (!deferred.isCompleted && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10L)
        }
        assertTrue("current() never completed after providers turned off", deferred.isCompleted)
        val result = deferred.await()
        assertTrue(result is Result.Failure)
        assertEquals(
            "provider-off mid-fetch must surface provider-off, not timeout",
            "ERR_LOCATION_PROVIDER_OFF",
            (result as Result.Failure).error.code,
        )
    }
}
