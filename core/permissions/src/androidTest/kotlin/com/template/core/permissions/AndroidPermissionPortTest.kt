package com.template.core.permissions

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import kotlinx.coroutines.runBlocking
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
@RunWith(AndroidJUnit4::class)
class AndroidPermissionPortTest {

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
        val port = AndroidPermissionPort(simulated)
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
}
