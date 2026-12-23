package com.template.core.location

import android.Manifest
import android.content.Context
import android.location.LocationManager
import android.os.Looper
import android.provider.Settings
import org.robolectric.Shadows
import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.test.platform.app.InstrumentationRegistry
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.location.model.LocationFix
import com.template.domain.location.model.LocationRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device-independent contract tests: whatever the host device's permission
 * / provider state, the port must answer with a typed result — never throw.
 *
 * Real time (`runBlocking`), not `runTest`: flow timeouts under the test
 * scheduler would virtual-skip ahead of the real main-looper callbacks the
 * port registers on. The updates assertion branches on the permission
 * state probed via [AndroidLocationPort.current]: denied must fail fast
 * and typed; granted may legitimately stay silent indoors until a fix
 * arrives (bounded wait, then accept silence — never an exception).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class AndroidLocationPortTest {

    private val port = AndroidLocationPort(ApplicationProvider.getApplicationContext())

    @Test
    fun isEnabled_matchesPlatformMasterSwitch() {
        // Oracle: the platform LocationManager master switch (API 28+ path
        // the port uses). A port that always returned true/false, or read
        // the wrong provider, fails here instead of passing on non-throw.
        val locationManager = ApplicationProvider.getApplicationContext<Context>()
            .getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val expected = locationManager.isLocationEnabled
        assertEquals(expected, runBlocking { port.isEnabled() })
    }

    @Test
    fun current_returnsTypedResultWithShortTimeout() = runBlocking {
        val result = port.current(LocationRequest(timeoutMs = 2_000L))
        when (result) {
            is Result.Success -> assertTrue(
                result.value.latitude in -90.0..90.0 &&
                    result.value.longitude in -180.0..180.0,
            )

            is Result.Failure -> assertTrue(result.error.code in KNOWN_CODES)
        }
    }

    @Test
    fun lastKnown_returnsTypedResult() = runBlocking {
        val result = port.lastKnown()
        when (result) {
            is Result.Success -> assertTrue(result.value.capturedAtMillis >= 0)
            is Result.Failure -> assertTrue(result.error.code in KNOWN_CODES)
        }
    }

    @Test
    fun updates_firstEmission_isTypedResult() = runBlocking {
        val probe = port.current(LocationRequest(timeoutMs = 1_500L))
        val denied = (probe as? Result.Failure)?.error?.code ==
            "ERR_LOCATION_PERMISSION_DENIED"
        if (denied) {
            // Deterministic: preflight failure emits once and completes.
            val first = withTimeout(10_000L) {
                port.updates(LocationRequest()).first()
            }
            assertTrue(first is Result.Failure)
            assertTrue((first as Result.Failure).error.code in KNOWN_CODES)
        } else {
            // Granted: a live fix may take a while indoors — bounded wait,
            // typed emission or honest silence, never a throw.
            val first = withTimeoutOrNull(10_000L) {
                port.updates(LocationRequest()).first()
            }
            if (first != null) {
                when (first) {
                    is Result.Success -> assertTrue(first.value.latitude in -90.0..90.0)
                    is Result.Failure -> assertTrue(first.error.code in KNOWN_CODES)
                }
            }
        }
    }

    /**
     * Granted path, deterministically: grant at runtime via UiAutomation,
     * then a one-shot must NEVER come back permission-denied (a real fix
     * or a retryable timeout/provider failure indoors are both correct).
     * No revoke afterwards: revoking a runtime permission can kill the
     * host process on some Android versions, and the test APK is
     * uninstalled after the run, which resets grants anyway. JUnit
     * method order is not guaranteed, so sibling tests must tolerate
     * either permission state — they all branch on typed results.
     */
    @Test
    fun grantedPermission_currentIsNeverPermissionDenied() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val pkg = instrumentation.targetContext.packageName
        val automation = instrumentation.uiAutomation
        automation.grantRuntimePermission(pkg, Manifest.permission.ACCESS_FINE_LOCATION)
        automation.grantRuntimePermission(pkg, Manifest.permission.ACCESS_COARSE_LOCATION)
        // Robolectric port (pass 30): seed a deliverable fix on every
        // provider the port may choose and pump the paused main looper
        // while current() runs on IO — otherwise getCurrentLocation's
        // callback (posted to the main looper) is never delivered while
        // runBlocking occupied this thread, and the success path was
        // silently masked as a timeout.
        val targetContext = instrumentation.targetContext
        val locationManager = targetContext
            .getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val shadowLocationManager = Shadows.shadowOf(locationManager)
        val fix = android.location.Location(LocationManager.GPS_PROVIDER).apply {
            latitude = 37.7749
            longitude = -122.4194
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
        }
        for (provider in listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )) {
            shadowLocationManager.setLastKnownLocation(provider, fix)
            shadowLocationManager.simulateLocation(provider, fix)
        }
        runBlocking {
            val deferred = async(Dispatchers.IO) {
                port.current(LocationRequest(timeoutMs = 3_000L))
            }
            val deadline = System.currentTimeMillis() + 10_000L
            while (!deferred.isCompleted && System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10L)
            }
            assertTrue("current() never delivered", deferred.isCompleted)
            val result = deferred.await()
            if (result is Result.Failure) {
                assertTrue(
                    "granted one-shot must not fail as permission-denied, was ${result.error.code}",
                    result.error.code != "ERR_LOCATION_PERMISSION_DENIED",
                )
                assertTrue(result.error.code in KNOWN_CODES)
            } else {
                val value = (result as Result.Success).value
                assertEquals(37.7749, value.latitude, 1e-9)
                assertEquals(-122.4194, value.longitude, 1e-9)
            }
            // Granted updates path: registration/seeding/removal must not
            // throw; emission is a typed result or honest silence indoors.
            val first = withTimeoutOrNull(8_000L) {
                port.updates(LocationRequest()).first()
            }
            if (first != null && first is Result.Failure) {
                assertTrue(
                    "granted updates must not fail as permission-denied, was ${first.error.code}",
                    first.error.code != "ERR_LOCATION_PERMISSION_DENIED",
                )
                assertTrue(first.error.code in KNOWN_CODES)
            }
        }
    }

    /**
     * Sanitization at the platform boundary: malformed fixes (NaN /
     * out-of-range coordinates from emulators, mocks, or broken providers)
     * must map to null — never construct a LocationFix whose init throws
     * inside a main-looper callback.
     */
    @Test
    fun malformedFix_isRejected() {
        val nanFix = android.location.Location("gps").apply {
            latitude = Double.NaN
            longitude = 0.0
            time = 1_700_000_000_000L
        }
        assertTrue(nanFix.toDomainFixOrNull() == null)

        val outOfRange = android.location.Location("gps").apply {
            latitude = 91.0
            longitude = 0.0
            time = 1_700_000_000_000L
        }
        assertTrue(outOfRange.toDomainFixOrNull() == null)

        // No timestamp (unset == 0, or a bogus negative): not a usable fix.
        // Pre-fix these passed sanitization and the live gate emitted an
        // epoch fix (and current() could return it as "the" location).
        val zeroTime = android.location.Location("gps").apply {
            latitude = 45.0
            longitude = 0.0
            time = 0L
        }
        assertTrue(zeroTime.toDomainFixOrNull() == null)

        val negativeTime = android.location.Location("gps").apply {
            latitude = 45.0
            longitude = 0.0
            time = -1L
        }
        assertTrue(negativeTime.toDomainFixOrNull() == null)
    }

    @Test
    fun validFix_withMalformedOptionals_dropsThem() {
        val fix = android.location.Location("network").apply {
            latitude = 45.5152
            longitude = -122.6784
            accuracy = Float.NaN
            speed = -1f
            time = 1_700_000_000_000L
        }.toDomainFixOrNull()

        assertTrue(fix != null)
        assertEquals(45.5152, fix!!.latitude, 0.0)
        assertTrue(fix.accuracyMeters == null)
        assertTrue(fix.speedMps == null)
    }

    /**
     * Regression (mid-stream full provider exhaustion): with permission
     * granted and the master location switch ON, collecting updates
     * registers a listener; turning the switch OFF mid-stream disables
     * every provider. The failover unregisters the last listener, so no
     * onProviderEnabled can ever arrive — the stream must emit one
     * provider-off failure and COMPLETE. Previously it emitted the failure
     * and stayed open forever, parking collectors waiting for a recovery
     * callback that cannot come.
     *
     * The master switch is toggled through the shadow LocationManager
     * (Robolectric port; no shell) and
     * restored in `finally` so sibling tests see the original state. When
     * the environment cannot enable location at all (toggle not
     * effective), the test skips honestly — the mid-stream path cannot be
     * exercised there.
     */
    @Test
    fun updates_midStreamProviderExhaustion_emitsProviderOffAndCompletes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        val pkg = instrumentation.targetContext.packageName
        automation.grantRuntimePermission(pkg, Manifest.permission.ACCESS_FINE_LOCATION)
        automation.grantRuntimePermission(pkg, Manifest.permission.ACCESS_COARSE_LOCATION)

        val resolver = instrumentation.targetContext.contentResolver
        val originalMode = runCatching {
            Settings.Secure.getInt(resolver, Settings.Secure.LOCATION_MODE, 3)
        }.getOrDefault(3)
        // Robolectric port: no shell; drive the shadow LocationManager
        // (master switch + per-provider enabled state) directly.
        val locationManager = instrumentation.targetContext
            .getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val shadowLocationManager = Shadows.shadowOf(locationManager)
        fun setAllProviders(enabled: Boolean) {
            shadowLocationManager.setLocationEnabled(enabled)
            for (provider in listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER,
            )) {
                shadowLocationManager.setProviderEnabled(provider, enabled)
            }
            Settings.Secure.putInt(
                resolver, Settings.Secure.LOCATION_MODE, if (enabled) 3 else 0,
            )
        }
        // Master switch ON (high accuracy) so registration can succeed.
        setAllProviders(true)
        try {
            runBlocking {
                // Wait for the switch to propagate; skip when the
                // environment cannot enable location at all.
                var enabled = false
                var attempts = 0
                while (!enabled && attempts < 16) {
                    enabled = port.isEnabled()
                    if (!enabled) delay(500L)
                    attempts++
                }
                // Environment cannot enable location: SKIP (assumption),
                // never a vacuous pass — this test guards the mid-stream
                // provider-exhaustion termination contract.
                org.junit.Assume.assumeTrue(
                    "location cannot be enabled in this environment",
                    enabled,
                )

                val emissions = mutableListOf<AppResult<LocationFix>>()
                val completed = CompletableDeferred<Unit>()
                val collectJob = launch {
                    port.updates(LocationRequest()).collect { emissions += it }
                    completed.complete(Unit)
                }
                // Let registration settle while providers are still on.
                delay(3_000L)
                // Mid-stream: turn the master switch OFF — every provider
                // is disabled and the registered listener fires
                // onProviderDisabled.
                setAllProviders(false)

                // The stream must terminate (emit provider-off + complete),
                // not hang waiting for a recovery callback that cannot come.
                val finished = withTimeoutOrNull(20_000L) {
                    completed.await()
                    true
                } == true
                collectJob.cancel()
                assertTrue(
                    "mid-stream exhaustion must complete the stream (emissions=$emissions)",
                    finished,
                )
                assertTrue(
                    "expected a terminal provider-off failure, got $emissions",
                    emissions.any { (it as? Result.Failure)?.error?.code == "ERR_LOCATION_PROVIDER_OFF" },
                )
            }
        } finally {
            // Restore the master switch so sibling tests see the original state.
            setAllProviders(originalMode != 0)
        }
    }

    private companion object {
        val KNOWN_CODES = setOf(
            "ERR_LOCATION_PERMISSION_DENIED",
            "ERR_LOCATION_PROVIDER_OFF",
            "ERR_LOCATION_TIMEOUT",
            "ERR_LOCATION_NO_CACHED_FIX",
            "ERR_LOCATION_UNAVAILABLE",
        )
    }
}
