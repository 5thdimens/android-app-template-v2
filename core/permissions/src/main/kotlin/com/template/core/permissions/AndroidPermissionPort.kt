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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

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
 * denial. A `granted=false` result with neither rationale nor a prior
 * recorded ask is treated as a cancelled/interrupted first prompt and does
 * NOT set "requested" (Back on the system dialog must not fabricate a
 * permanent denial). [close] unregisters the lifecycle callbacks (test instances).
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

    /**
     * Last rationale verdict observed with a resumed Activity present,
     * **per permission**; an absent entry (or explicit null) = never
     * observed for that permission in this process. Null happens when the
     * port singleton is first constructed after the host Activity already
     * resumed (lifecycle callbacks do not replay past events, so
     * [resumedActivity] is unset until the next pause/resume). The mapper
     * treats null as unknown — NOT as `false` (see PermissionStatusMapper).
     *
     * Per-permission storage is load-bearing now that LOCATION_FINE/COARSE
     * exist beside CAMERA: a single shared verdict leaked one permission's
     * permanent-denial state into another's query on the no-Activity path.
     */
    private val lastKnownRationale = mutableMapOf<AppPermission, Boolean?>()
    private val rationaleLock = Any()

    private val closed = AtomicBoolean(false)

    /**
     * Short arbiter for the terminal transition and authoritative StateFlow
     * writes. It is never held while querying or doing preference IO.
     */
    private val publicationLock = Any()

    /**
     * Serializes flag snapshot/mutation/commit/rollback on IO. close()
     * deliberately does not acquire this lock: waiting for commit() here could
     * block a main-thread caller on disk.
     */
    private val preferenceWriteLock = Any()

    /** Guards [resumedActivity] assignment vs close()'s nulling (no leak race). */
    private val activityLock = Any()

    private val lifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            synchronized(activityLock) {
                // An in-flight callback racing close() must not resurrect a
                // strong Activity ref after close() nulled it (callbacks are
                // unregistered by then, so nothing would ever clear it).
                if (!closed.get()) resumedActivity = activity
            }
        }

        override fun onActivityPaused(activity: Activity) {
            synchronized(activityLock) {
                if (resumedActivity === activity) resumedActivity = null
            }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) {
            synchronized(activityLock) {
                if (resumedActivity === activity) resumedActivity = null
            }
        }
    }

    // Owned warm-up scope (cancelled by close()): an untracked leaked scope
    // per test/preview instance is exactly what close() exists to prevent.
    private val warmupScope = CoroutineScope(SupervisorJob() + dispatchers.io)

    init {
        (appContext as? Application)?.registerActivityLifecycleCallbacks(lifecycleCallbacks)
        // Warm the preferences on IO so later main-thread reads hit memory.
        // NOTE: warm-up alone is not a guarantee (a fast first check() can
        // still win the race) — checkLocked() awaits the load on IO first.
        // Touching the lazy only CONSTRUCTS SharedPreferencesImpl (the disk
        // load is still async); a key READ is what awaits the load, so the
        // warm-up performs one.
        warmupScope.launch { runCatching { prefs.getBoolean(WARM_KEY, false) } }
    }

    override suspend fun check(permission: AppPermission): PermissionState =
        refreshMutex.withLock { checkLocked(permission) }

    override fun observe(permission: AppPermission): Flow<PermissionState> = flowFor(permission)

    override suspend fun recordRequestOutcome(permission: AppPermission, granted: Boolean) {
        refreshMutex.withLock {
            checkOpen()
            // Resolve the fresh rationale verdict on Main BEFORE committing
            // the flag. On Android 11+/12+ a real non-permanent denial sets
            // shouldShowRequestPermissionRationale = true BEFORE delivering
            // the result, whereas pressing Back / interruption dismisses the
            // dialog with granted=false and rationale STILL false on a first
            // ask. Persisting requested=true for that cancel would fabricate
            // (rationale=false, requested=true) -> Denied(canAskAgain=false),
            // stranding an askable user on the permanent-denial Settings UI
            // across process restarts. Only a confirmed denial (rationale
            // true now) or an already-recorded prior ask sets the flag.
            // Known trade-off: an API 26-28 first-ask "Don't ask again"
            // checkbox (rationale=false, no prior ask) degrades to askable
            // NotDetermined instead of permanent (fail open to re-ask, never
            // to a false permanent denial).
            val rationaleNow: Boolean? = withContext(dispatchers.main) {
                checkOpen()
                val activity = resumedActivity
                if (activity != null) {
                    val observed = try {
                        ActivityCompat.shouldShowRequestPermissionRationale(activity, permission.androidName)
                    } catch (t: Exception) {
                        if (t is CancellationException) throw t
                        null
                    }
                    if (observed != null) {
                        synchronized(rationaleLock) { lastKnownRationale[permission] = observed }
                    }
                    observed ?: synchronized(rationaleLock) { lastKnownRationale[permission] }
                } else {
                    synchronized(rationaleLock) { lastKnownRationale[permission] }
                }
            }
            checkOpen()
            // Record BEFORE re-checking, inside the same lock: a concurrent
            // resume check can only run before or after the whole recording,
            // never observe the half-recorded state.
            val recorded = withContext(dispatchers.io) {
                val key = requestedKey(permission)
                // commit=true (already on IO): the flag must survive process
                // death immediately — an async apply() flush lost to a kill
                // would misread a permanent denial as NotDetermined.
                commitRequestedFlagIfOpen(permission) {
                    if (granted) {
                        // Grant clears "requested": if the user later revokes
                        // in Settings, rationale=false + requested=false maps
                        // to NotDetermined (ask again) instead of permanent.
                        remove(key)
                    } else if (prefs.getBoolean(key, false) || rationaleNow == true) {
                        putBoolean(key, true)
                    } else {
                        // First-ask cancel / interrupt (or interrupted request
                        // delivering int[0]): leave never-requested.
                        remove(key)
                    }
                }
            }
            if (!recorded) checkOpen()
            checkLocked(permission)
        }
    }

    /**
     * Terminal: rejects later check/record (callers contain the
     * [IllegalStateException] as a typed failure), unregisters callbacks,
     * cancels the warm-up scope, and drops the resumed-Activity ref.
     * [observe] keeps emitting the last cached state (no authoritative
     * updates after close). The production singleton is never closed.
     * A preference write racing the final closed check or already inside
     * SharedPreferences cannot be recalled by this non-suspending API; it is
     * post-checked and compensated on a best-effort basis (see
     * [commitRequestedFlagIfOpen]).
     */
    override fun close() {
        // A state publication either completes before this terminal transition
        // or observes closed and fails without writing. Do not acquire
        // preferenceWriteLock here: close() must not wait for disk IO.
        val firstClose = synchronized(publicationLock) {
            closed.compareAndSet(false, true)
        }
        if (!firstClose) return
        warmupScope.cancel()
        (appContext as? Application)?.unregisterActivityLifecycleCallbacks(lifecycleCallbacks)
        synchronized(activityLock) { resumedActivity = null }
    }

    private fun checkOpen() {
        check(!closed.get()) { "AndroidPermissionPort is closed" }
    }

    /**
     * Synchronous flag persistence (IO dispatcher only), guarded against close.
     *
     * The editor is abandoned when close is observed before commit. If close
     * wins in the final check-to-commit window or while commit() is in flight,
     * restoration of the previous value is attempted before returning false.
     * This is deliberately best-effort: SharedPreferences has no
     * cancellable or transactional commit, so a non-suspending close cannot
     * wait for disk without risking a main-thread disk wait. Callers still
     * checkOpen() after this function; a false result means close won.
     *
     * commit() is used so the flag survives process death immediately. If the
     * synchronous disk write fails (commit returns false — memory is already
     * updated), queue an async apply() of the same editor as a fallback while
     * the port is open, preserving the existing transient-disk-pressure
     * behavior. An already queued apply() cannot be recalled through this API.
     */
    private fun commitRequestedFlagIfOpen(
        permission: AppPermission,
        mutation: SharedPreferences.Editor.() -> Unit,
    ): Boolean = synchronized(preferenceWriteLock) {
        if (closed.get()) return@synchronized false

        val key = requestedKey(permission)
        val wasPresent = prefs.contains(key)
        val previousValue = prefs.getBoolean(key, false)

        // Neither the snapshot reads nor editor construction may turn into a
        // post-close commit. Editor mutations are staged until commit/apply.
        if (closed.get()) return@synchronized false
        val editor = prefs.edit()
        editor.mutation()
        if (closed.get()) return@synchronized false

        val commitSucceeded = editor.commit()
        if (!commitSucceeded && !closed.get()) {
            editor.apply()
        }

        if (closed.get()) {
            // The write may already be visible in memory (and possibly on
            // disk). Compensate on IO, then let the caller fail closed.
            restoreRequestedFlag(key, wasPresent, previousValue)
            return@synchronized false
        }
        true
    }

    /** Best-effort compensation for a commit that raced close(); IO only. */
    private fun restoreRequestedFlag(
        key: String,
        wasPresent: Boolean,
        previousValue: Boolean,
    ) {
        val editor = prefs.edit()
        if (wasPresent) {
            editor.putBoolean(key, previousValue)
        } else {
            editor.remove(key)
        }
        if (!editor.commit()) {
            editor.apply()
        }
    }

    /** Assigns the flow value on main under [refreshMutex] and [publicationLock]. */
    private suspend fun checkLocked(permission: AppPermission): PermissionState {
        checkOpen()
        // Guarantee the SharedPreferences LOAD completes on IO, never as a
        // blocking first-load on the main thread inside query(): merely
        // touching the lazy only constructs SharedPreferencesImpl (load is
        // async); the first KEY READ awaits the load (awaitLoadedLocked),
        // so perform that read on IO. Afterwards query()'s getBoolean on
        // Main hits loaded memory. The warm-up alone races a fast check.
        withContext(dispatchers.io) { prefs.getBoolean(WARM_KEY, false) }
        checkOpen()
        val state = withContext(dispatchers.main) {
            checkOpen()
            val result = query(permission)
            publishState(permission, result)
            result
        }
        // A grant observed outside the system dialog (e.g. granted in
        // Settings) must also clear "requested": otherwise a later revoke in
        // Settings maps to permanent denial instead of NotDetermined/askable.
        if (state is PermissionState.Granted) {
            val cleared = withContext(dispatchers.io) {
                if (closed.get()) {
                    false
                } else if (prefs.getBoolean(requestedKey(permission), false)) {
                    commitRequestedFlagIfOpen(permission) {
                        remove(requestedKey(permission))
                    }
                } else {
                    true
                }
            }
            if (!cleared) checkOpen()
        }
        checkOpen()
        return state
    }

    /**
     * Atomically checks the terminal state and publishes an authoritative
     * value. flowFor() stays outside the arbiter because it may launch the
     * asynchronous seed check; no callback runs under publicationLock.
     */
    private fun publishState(permission: AppPermission, state: PermissionState) {
        val flow = flowFor(permission, seedIfCreated = false)
        synchronized(publicationLock) {
            checkOpen()
            flow.value = state
        }
    }

    private fun query(permission: AppPermission): PermissionState {
        val granted = isGranted(permission)

        // Without a resumed Activity rationale cannot be asked; reuse the
        // last known verdict **for this permission** (possibly still null =
        // never observed, which the mapper handles as unknown rather than
        // a fabricated `false`).
        val activity = resumedActivity
        if (activity != null) {
            val observed = try {
                ActivityCompat.shouldShowRequestPermissionRationale(
                    activity,
                    permission.androidName,
                )
            } catch (t: Exception) {
                if (t is CancellationException) throw t
                null
            }
            if (observed != null) {
                synchronized(rationaleLock) { lastKnownRationale[permission] = observed }
            }
        }
        val rationale = synchronized(rationaleLock) { lastKnownRationale[permission] }

        return PermissionStatusMapper.map(
            granted = granted,
            shouldShowRationale = rationale,
            hasRequestedBefore = prefs.getBoolean(requestedKey(permission), false),
        )
    }

    private fun isGranted(permission: AppPermission): Boolean {
        // LOCATION_FINE is satisfied by an approximate (COARSE-only) grant:
        // :core:location accepts either permission, and Android 12+ lets
        // the user choose approximate-only — reporting FINE as permanently
        // denied in that state would strand a working location feature on
        // the Settings screen. LOCATION_COARSE remains exact.
        val names = when (permission) {
            AppPermission.LOCATION_FINE -> listOf(
                AppPermission.LOCATION_FINE.androidName,
                AppPermission.LOCATION_COARSE.androidName,
            )
            else -> listOf(permission.androidName)
        }
        return names.any { name ->
            ContextCompat.checkSelfPermission(
                appContext,
                name,
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    // check()/observe() may be called from any dispatcher; guard the map.
    // The flow is seeded with NotDetermined instead of running query() here:
    // query() must stay main-confined (see check()), and flow creation can
    // happen on an arbitrary caller thread. check() — invoked by the feature
    // ViewModel at startup and on every resume — immediately replaces the
    // seed with the authoritative main-thread query result. The feature
    // gates its UI on a resolved flag so the seed never flashes purpose UI.
    private fun flowFor(
        permission: AppPermission,
        seedIfCreated: Boolean = true,
    ): MutableStateFlow<PermissionState> {
        val created: Boolean
        val flow = synchronized(statesLock) {
            val existing = states[permission]
            if (existing != null) {
                created = false
                existing
            } else {
                created = true
                MutableStateFlow<PermissionState>(PermissionState.NotDetermined)
                    .also { states[permission] = it }
            }
        }
        if (created && seedIfCreated && !closed.get()) {
            // Seed asynchronously with the authoritative state so an
            // observe() collector that never calls check() first does not
            // sit on the NotDetermined seed forever. Route through check()
            // so the seed query is serialized on refreshMutex like every
            // other refresh.
            warmupScope.launch { runCatching { check(permission) } }
        }
        return flow
    }

    private fun requestedKey(permission: AppPermission) = "requested_${permission.name}"

    private companion object {
        const val PREFS_NAME = "permission_state"

        /** Never-written key read purely to await the preferences load on IO. */
        const val WARM_KEY = "__warm__"
    }
}
