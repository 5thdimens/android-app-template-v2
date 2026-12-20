package com.template.core.permissions

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.test.platform.app.InstrumentationRegistry
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import kotlinx.coroutines.runBlocking
import com.template.core.foundation.dispatch.DispatcherProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Multi-permission contract (CAMERA + LOCATION_FINE/COARSE), simulated
 * deterministically: AGP installs test targets with `-g` (grant-all), so
 * real grants can't express "approximate-only" — and revoking a granted
 * permission at runtime can kill the host process. Instead the port is
 * constructed over a [ContextWrapper] whose `checkPermission` answers
 * COARSE=granted, everything else=denied (the Android 12+ "approximate
 * only" state). The port must then report LOCATION_FINE as Granted
 * (any-of semantics: the location port accepts either permission), and
 * CAMERA — never asked, rationale never observed (no Activity in this
 * instrumentation) — as NotDetermined rather than a permanent denial
 * borrowed from another permission's verdict.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class AndroidPermissionPortTest {

    // Robolectric port: the runner executes tests ON the main thread, so
    // runBlocking + the port's withContext(Main) hop deadlocks against
    // the paused shadow looper (observed 20-min hang in the full run).
    // Unconfined keeps the hop on the calling thread — which already is
    // the main thread here, matching the device confinement.
    private val testDispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
        override val io: CoroutineDispatcher = Dispatchers.Unconfined
        override val default: CoroutineDispatcher = Dispatchers.Unconfined
        override val unconfined: CoroutineDispatcher = Dispatchers.Unconfined
    }

    @Test
    fun coarseOnlyGrant_satisfiesFineQuery_andCameraUnaffected() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val simulated = object : ContextWrapper(target) {
            override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
                if (permission == Manifest.permission.ACCESS_COARSE_LOCATION) {
                    PackageManager.PERMISSION_GRANTED
                } else {
                    PackageManager.PERMISSION_DENIED
                }

            // The port captures applicationContext; keep the simulation
            // (and the real prefs delegation) on this wrapper.
            override fun getApplicationContext(): Context = this
        }
        val port = AndroidPermissionPort(simulated, testDispatchers)
        try {
            runBlocking {
                assertEquals(
                    PermissionState.Granted,
                    port.check(AppPermission.LOCATION_FINE),
                )
                assertEquals(
                    PermissionState.Granted,
                    port.check(AppPermission.LOCATION_COARSE),
                )
                assertEquals(
                    PermissionState.NotDetermined,
                    port.check(AppPermission.CAMERA),
                )
            }
        } finally {
            port.close()
        }
    }

    @Test
    fun grantObservedOutsideDialog_clearsRequestedFlag_soLaterRevokeIsAskable() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = target.getSharedPreferences("permission_state", Context.MODE_PRIVATE)
        // Touch only the key this test mutates; leave other permission state
        // (e.g. from sibling tests) intact.
        val requestedKey = "requested_CAMERA"
        prefs.edit().remove(requestedKey).commit()
        var granted = false
        val simulated = object : ContextWrapper(target) {
            override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
                if (permission == Manifest.permission.CAMERA && granted) {
                    PackageManager.PERMISSION_GRANTED
                } else {
                    PackageManager.PERMISSION_DENIED
                }

            override fun getApplicationContext(): Context = this
        }
        val port = AndroidPermissionPort(simulated, testDispatchers)
        try {
            runBlocking {
                // A denial recorded through the dialog sets "requested".
                port.recordRequestOutcome(AppPermission.CAMERA, granted = false)
                // User grants in Settings; check() observes the grant.
                granted = true
                assertEquals(
                    PermissionState.Granted,
                    port.check(AppPermission.CAMERA),
                )
                // User revokes in Settings: the grant cleared "requested", so
                // the permission is askable again, not permanently denied.
                granted = false
                assertEquals(
                    PermissionState.NotDetermined,
                    port.check(AppPermission.CAMERA),
                )
            }
        } finally {
            port.close()
            prefs.edit().remove(requestedKey).commit()
        }
    }
}
