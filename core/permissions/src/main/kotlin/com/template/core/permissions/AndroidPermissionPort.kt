package com.template.core.permissions

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.template.core.foundation.dispatch.DispatcherProvider
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.port.PermissionPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * [PermissionPort] backed by Android runtime permissions.
 *
 * Status is cached in a per-permission [MutableStateFlow] refreshed by
 * [check] and by [recordRequestOutcome] (after the UI's launcher returns);
 * features additionally re-check on resume, since the platform offers no
 * push notification for changes made in Settings.
 *
 * Rationale detection needs a host Activity; the port tracks the currently
 * resumed Activity via lifecycle callbacks so callers never pass one around.
 * "Requested before" bookkeeping lives in private preferences
 * (`MODE_PRIVATE`, internal storage only).
 */
class AndroidPermissionPort(
    context: Context,
    private val dispatchers: DispatcherProvider = DispatcherProvider.Default,
) : PermissionPort {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val states = mutableMapOf<AppPermission, MutableStateFlow<PermissionState>>()
    private val statesLock = Any()

    @Volatile
    private var resumedActivity: Activity? = null

    init {
        (appContext as? Application)?.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityResumed(activity: Activity) {
                    resumedActivity = activity
                }

                override fun onActivityPaused(activity: Activity) {
                    if (resumedActivity === activity) resumedActivity = null
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
    }

    override suspend fun check(permission: AppPermission): PermissionState {
        val state = withContext(dispatchers.main) { query(permission) }
        flowFor(permission).value = state
        return state
    }

    override fun observe(permission: AppPermission): Flow<PermissionState> = flowFor(permission)

    override suspend fun recordRequestOutcome(permission: AppPermission, granted: Boolean) {
        withContext(dispatchers.io) {
            prefs.edit { putBoolean(requestedKey(permission), true) }
        }
        check(permission)
    }

    private fun query(permission: AppPermission): PermissionState {
        val granted = ContextCompat.checkSelfPermission(
            appContext,
            permission.androidName,
        ) == PackageManager.PERMISSION_GRANTED

        // Without a resumed Activity rationale cannot be asked; the mapper
        // then treats denied+asked-before as "cannot ask again", which the
        // feature corrects by re-checking on resume (activity present then).
        val rationale = resumedActivity?.let { host ->
            ActivityCompat.shouldShowRequestPermissionRationale(host, permission.androidName)
        } ?: false

        return PermissionStatusMapper.map(
            granted = granted,
            shouldShowRationale = rationale,
            hasRequestedBefore = prefs.getBoolean(requestedKey(permission), false),
        )
    }

    // check()/observe() may be called from any dispatcher; guard the map.
    // The flow is seeded with NotDetermined instead of running query() here:
    // query() must stay main-confined (see check()), and flow creation can
    // happen on an arbitrary caller thread. check() — invoked by the feature
    // ViewModel at startup and on every resume — immediately replaces the
    // seed with the authoritative main-thread query result.
    private fun flowFor(permission: AppPermission): MutableStateFlow<PermissionState> =
        synchronized(statesLock) {
            states.getOrPut(permission) { MutableStateFlow(PermissionState.NotDetermined) }
        }

    private fun requestedKey(permission: AppPermission) = "requested_${permission.name}"

    private companion object {
        const val PREFS_NAME = "permission_state"
    }
}
