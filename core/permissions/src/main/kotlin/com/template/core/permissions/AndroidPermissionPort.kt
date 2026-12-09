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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * [PermissionPort] backed by Android runtime permissions.
 *
 * Status is cached in a per-permission [MutableStateFlow] refreshed by
 * [check] and by [recordRequestOutcome] (after the UI's launcher returns);
 * features additionally re-check on resume, since the platform offers no
 * push notification for changes made in Settings.
 *
 * All refreshes (resume checks and dialog-result recording) are serialized
 * on [refreshMutex]: a resume check can never race ahead of the outcome
 * recording and overwrite fresher state with a stale prefs read.
 *
 * Rationale detection needs a host Activity; the port tracks the currently
 * resumed Activity via lifecycle callbacks so callers never pass one around.
 * When no Activity is resumed, the *last known* rationale verdict is reused
 * instead of downgrading to `false` (which would manufacture a permanent
 * denial until the next resume). "Requested before" bookkeeping lives in
 * private preferences (`MODE_PRIVATE`, internal storage only); a GRANT
 * clears the flag, so a later revoke in Settings maps back to
 * [PermissionState.NotDetermined] (askable again) instead of permanent
 * denial. [close] unregisters the lifecycle callbacks (test instances).
 */
class AndroidPermissionPort(
    context: Context,
    private val dispatchers: DispatcherProvider = DispatcherProvider.Default,
) : PermissionPort {

    private val appContext = context.applicationContext

    // Lazy + preloaded on IO: getSharedPreferences must not do first-load
    // disk IO on the main thread that constructs this singleton (Koin
    // resolution during Application.onCreate).
    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val states = mutableMapOf<AppPermission, MutableStateFlow<PermissionState>>()
    private val statesLock = Any()

    /** Serializes check/record so refreshes apply in a well-defined order. */
    private val refreshMutex = Mutex()

    @Volatile
    private var resumedActivity: Activity? = null

    /** Last rationale verdict observed with a resumed Activity present. */
    @Volatile
    private var lastKnownRationale: Boolean = false

    @Volatile
    private var closed = false

    private val lifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {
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
    }

    init {
        (appContext as? Application)?.registerActivityLifecycleCallbacks(lifecycleCallbacks)
        // Warm the preferences on IO so later main-thread reads hit memory.
        CoroutineScope(SupervisorJob() + dispatchers.io).launch { prefs }
    }

    override suspend fun check(permission: AppPermission): PermissionState =
        refreshMutex.withLock { checkLocked(permission) }

    override fun observe(permission: AppPermission): Flow<PermissionState> = flowFor(permission)

    override suspend fun recordRequestOutcome(permission: AppPermission, granted: Boolean) {
        refreshMutex.withLock {
            // Record BEFORE re-checking, inside the same lock: a concurrent
            // resume check can only run before or after the whole recording,
            // never observe the half-recorded state.
            withContext(dispatchers.io) {
                prefs.edit {
                    if (granted) {
                        // Grant clears "requested": if the user later revokes
                        // in Settings, rationale=false + requested=false maps
                        // to NotDetermined (ask again) instead of permanent.
                        remove(requestedKey(permission))
                    } else {
                        putBoolean(requestedKey(permission), true)
                    }
                }
            }
            checkLocked(permission)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        (appContext as? Application)?.unregisterActivityLifecycleCallbacks(lifecycleCallbacks)
        resumedActivity = null
    }

    /** Assigns the flow value inside the main block, under [refreshMutex]. */
    private suspend fun checkLocked(permission: AppPermission): PermissionState =
        withContext(dispatchers.main) {
            val state = query(permission)
            flowFor(permission).value = state
            state
        }

    private fun query(permission: AppPermission): PermissionState {
        val granted = ContextCompat.checkSelfPermission(
            appContext,
            permission.androidName,
        ) == PackageManager.PERMISSION_GRANTED

        // Without a resumed Activity rationale cannot be asked; reuse the
        // last known verdict instead of forcing false (which the mapper
        // would turn into a spurious permanent denial).
        val activity = resumedActivity
        if (activity != null) {
            lastKnownRationale = ActivityCompat.shouldShowRequestPermissionRationale(
                activity,
                permission.androidName,
            )
        }
        val rationale = lastKnownRationale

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
    // seed with the authoritative main-thread query result. The feature
    // gates its UI on a resolved flag so the seed never flashes purpose UI.
    private fun flowFor(permission: AppPermission): MutableStateFlow<PermissionState> =
        synchronized(statesLock) {
            states.getOrPut(permission) { MutableStateFlow(PermissionState.NotDetermined) }
        }

    private fun requestedKey(permission: AppPermission) = "requested_${permission.name}"

    private companion object {
        const val PREFS_NAME = "permission_state"
    }
}
