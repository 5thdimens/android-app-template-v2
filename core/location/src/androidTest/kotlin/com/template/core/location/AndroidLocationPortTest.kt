package com.template.core.location

import android.Manifest
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.template.core.foundation.result.Result
import com.template.domain.location.model.LocationRequest
import kotlinx.coroutines.flow.first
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
@RunWith(AndroidJUnit4::class)
class AndroidLocationPortTest {

    private val port = AndroidLocationPort(ApplicationProvider.getApplicationContext())

    @Test
    fun isEnabled_doesNotThrow() {
        runBlocking { port.isEnabled() } // any boolean is a correct answer here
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
        runBlocking {
            val result = port.current(LocationRequest(timeoutMs = 3_000L))
            if (result is Result.Failure) {
                assertTrue(
                    "granted one-shot must not fail as permission-denied, was ${result.error.code}",
                    result.error.code != "ERR_LOCATION_PERMISSION_DENIED",
                )
                assertTrue(result.error.code in KNOWN_CODES)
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
