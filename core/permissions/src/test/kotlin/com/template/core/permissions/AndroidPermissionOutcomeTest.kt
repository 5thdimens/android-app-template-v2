package com.template.core.permissions

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.test.platform.app.InstrumentationRegistry
import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Recorded dialog outcomes vs cancelled/interrupted system permission
 * prompts (Back on API 31+ delivers granted=false without rationale change).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class AndroidPermissionOutcomeTest {

    private val testDispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
        override val io: CoroutineDispatcher = Dispatchers.Unconfined
        override val default: CoroutineDispatcher = Dispatchers.Unconfined
        override val unconfined: CoroutineDispatcher = Dispatchers.Unconfined
    }

    class RationaleActivity : Activity() {
        var rationale: Boolean = false
        var calls: Int = 0
        var throwOnRationale: Exception? = null
        override fun shouldShowRequestPermissionRationale(permission: String): Boolean {
            calls++
            throwOnRationale?.let { throw it }
            return rationale
        }
    }

    /** Captures the port's ActivityLifecycleCallbacks so resume is delivered deterministically. */
    private class CapturingApplication(
        private val target: Context,
        private val prefs: SharedPreferences,
    ) : Application() {
        val callbacks = mutableListOf<ActivityLifecycleCallbacks>()

        override fun registerActivityLifecycleCallbacks(callback: ActivityLifecycleCallbacks) {
            callbacks += callback
        }

        override fun unregisterActivityLifecycleCallbacks(callback: ActivityLifecycleCallbacks) {
            callbacks -= callback
        }

        override fun getApplicationContext(): Context = this

        override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
            PackageManager.PERMISSION_DENIED

        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs

        fun deliverResumed(activity: Activity) {
            callbacks.toList().forEach { it.onActivityResumed(activity) }
        }
    }

    private class Harness(
        val port: AndroidPermissionPort,
        val activity: RationaleActivity,
        val prefs: SharedPreferences,
    )

    private fun newHarness(rationale: Boolean): Harness {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = target.getSharedPreferences("permission_state", Context.MODE_PRIVATE)
        prefs.edit().remove("requested_CAMERA").commit()
        val app = CapturingApplication(target, prefs)
        val context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = app
        }
        val port = AndroidPermissionPort(context, testDispatchers)
        val activity = RationaleActivity().apply { this.rationale = rationale }
        app.deliverResumed(activity)
        return Harness(port, activity, prefs)
    }

    @Test
    fun firstAskBackCancel_remainsAskable_notPermanentDenial() = runBlocking {
        val h = newHarness(rationale = false)
        try {
            assertEquals(PermissionState.NotDetermined, h.port.check(AppPermission.CAMERA))
            // User presses Back on system dialog: granted=false, rationale=false.
            h.port.recordRequestOutcome(AppPermission.CAMERA, granted = false)
            val state = h.port.check(AppPermission.CAMERA)

            assertEquals("Back-cancel must stay askable, never false permanent denial", PermissionState.NotDetermined, state)
            assertFalse("cancel must not persist requested_CAMERA=true", h.prefs.getBoolean("requested_CAMERA", false))
        } finally {
            h.port.close()
            h.prefs.edit().remove("requested_CAMERA").commit()
        }
    }

    @Test
    fun firstRealDenial_withRationale_recordsAskableDenial() = runBlocking {
        val h = newHarness(rationale = true)
        try {
            h.port.recordRequestOutcome(AppPermission.CAMERA, granted = false)
            val state = h.port.check(AppPermission.CAMERA)

            assertEquals(PermissionState.Denied(canAskAgain = true), state)
            assertTrue(h.prefs.getBoolean("requested_CAMERA", false))
        } finally {
            h.port.close()
            h.prefs.edit().remove("requested_CAMERA").commit()
        }
    }

    @Test
    fun secondDenial_rationaleDropsFalse_keepsPermanentDenialViaPriorFlag() = runBlocking {
        val h = newHarness(rationale = true)
        try {
            h.port.recordRequestOutcome(AppPermission.CAMERA, granted = false)
            assertEquals(PermissionState.Denied(canAskAgain = true), h.port.check(AppPermission.CAMERA))

            // Second denial on Android 11+: user "don't ask again" becomes rationale=false.
            h.activity.rationale = false
            h.port.recordRequestOutcome(AppPermission.CAMERA, granted = false)
            val state = h.port.check(AppPermission.CAMERA)

            assertEquals(PermissionState.Denied(canAskAgain = false), state)
        } finally {
            h.port.close()
            h.prefs.edit().remove("requested_CAMERA").commit()
        }
    }

    @Test
    fun cancelAfterPriorDenial_keepsPriorAskBookkeeping() = runBlocking {
        val h = newHarness(rationale = true)
        try {
            h.port.recordRequestOutcome(AppPermission.CAMERA, granted = false)
            assertEquals(PermissionState.Denied(canAskAgain = true), h.port.check(AppPermission.CAMERA))

            // User previously denied once (rationale=true), then cancels via Back.
            // OS keeps rationale=true for prior non-permanent denial; prior flag stays.
            h.port.recordRequestOutcome(AppPermission.CAMERA, granted = false)
            assertEquals(PermissionState.Denied(canAskAgain = true), h.port.check(AppPermission.CAMERA))
        } finally {
            h.port.close()
            h.prefs.edit().remove("requested_CAMERA").commit()
        }
    }

    @Test
    fun check_whenRationaleThrows_degradesToLastKnownRationale() = runBlocking {
        val h = newHarness(rationale = true)
        try {
            h.port.recordRequestOutcome(AppPermission.CAMERA, granted = false)
            assertEquals(PermissionState.Denied(canAskAgain = true), h.port.check(AppPermission.CAMERA))

            h.activity.throwOnRationale = IllegalStateException("activity finishing")
            val state = h.port.check(AppPermission.CAMERA)

            assertEquals(PermissionState.Denied(canAskAgain = true), state)
        } finally {
            h.port.close()
            h.prefs.edit().remove("requested_CAMERA").commit()
        }
    }

    @Test
    fun firstCheck_queriesRationaleOnce_noDuplicateSeedCheck() = runBlocking {
        val h = newHarness(rationale = false)
        try {
            assertEquals(PermissionState.NotDetermined, h.port.check(AppPermission.CAMERA))
            assertEquals(1, h.activity.calls)
        } finally {
            h.port.close()
            h.prefs.edit().remove("requested_CAMERA").commit()
        }
    }
}
