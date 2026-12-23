package com.template.core.permissions

import android.Manifest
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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Deterministic close races for the authoritative flow and requested flags. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class AndroidPermissionPortCloseTest {

    // As in AndroidPermissionPortTest, Unconfined avoids a Robolectric main
    // looper deadlock while still executing query() on the calling worker.
    private val testDispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
        override val io: CoroutineDispatcher = Dispatchers.Unconfined
        override val default: CoroutineDispatcher = Dispatchers.Unconfined
        override val unconfined: CoroutineDispatcher = Dispatchers.Unconfined
    }

    @Test
    fun close_duringCheckQuery_preventsStatePublicationAndGrantCleanup() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = target.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(REQUESTED_CAMERA, true).commit()
        val queryEntered = CountDownLatch(1)
        val releaseQuery = CountDownLatch(1)
        val context = simulatedContext(target, prefs) { permission ->
            if (permission == Manifest.permission.CAMERA) {
                queryEntered.countDown()
                releaseQuery.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                PackageManager.PERMISSION_GRANTED
            } else {
                PackageManager.PERMISSION_DENIED
            }
        }
        val port = AndroidPermissionPort(context, testDispatchers)
        val call = PortCall { port.check(AppPermission.CAMERA) }
        try {
            await(queryEntered, "check never reached the simulated query")
            // Create the flow while the first check owns refreshMutex. Its
            // automatic seed check queues behind that check and is cancelled
            // by close(), so it cannot publish a second result.
            val state = port.observe(AppPermission.CAMERA) as StateFlow<PermissionState>
            assertEquals(PermissionState.NotDetermined, state.value)

            port.close()
            releaseQuery.countDown()
            call.awaitClosedFailure()

            assertEquals(
                "a query that finishes after close must not publish",
                PermissionState.NotDetermined,
                state.value,
            )
            assertTrue(
                "a post-close grant cleanup must not clear requested",
                prefs.getBoolean(REQUESTED_CAMERA, false),
            )
        } finally {
            port.close()
            releaseQuery.countDown()
            call.thread.join(TIMEOUT_MILLIS)
            prefs.edit().remove(REQUESTED_CAMERA).commit()
        }
    }

    @Test
    fun close_duringGrantCleanupBeforeCommit_preventsRequestedFlagClear() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = target.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(REQUESTED_CAMERA, true).commit()
        val editEntered = CountDownLatch(1)
        val releaseEdit = CountDownLatch(1)
        val gatedPrefs = BlockingEditPreferences(prefs, editEntered, releaseEdit)
        val context = simulatedContext(target, gatedPrefs) { permission ->
            if (permission == Manifest.permission.CAMERA) {
                PackageManager.PERMISSION_GRANTED
            } else {
                PackageManager.PERMISSION_DENIED
            }
        }
        val port = AndroidPermissionPort(context, testDispatchers)
        val call = PortCall { port.check(AppPermission.CAMERA) }
        try {
            // The grant has been queried and published, but the requested-flag
            // editor is paused before commit. close() must not wait for this IO.
            await(editEntered, "grant cleanup never reached prefs.edit()")
            port.close()
            releaseEdit.countDown()
            call.awaitClosedFailure()

            assertTrue(
                "close won before commit, so requested must remain set",
                prefs.getBoolean(REQUESTED_CAMERA, false),
            )
        } finally {
            port.close()
            releaseEdit.countDown()
            call.thread.join(TIMEOUT_MILLIS)
            prefs.edit().remove(REQUESTED_CAMERA).commit()
        }
    }

    @Test
    fun close_duringRecordGrantBeforeCommit_preventsRequestedFlagClear() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = target.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(REQUESTED_CAMERA, true).commit()
        val editEntered = CountDownLatch(1)
        val releaseEdit = CountDownLatch(1)
        val gatedPrefs = BlockingEditPreferences(prefs, editEntered, releaseEdit)
        val context = simulatedContext(target, gatedPrefs) { _ ->
            PackageManager.PERMISSION_DENIED
        }
        val port = AndroidPermissionPort(context, testDispatchers)
        val call = PortCall {
            port.recordRequestOutcome(AppPermission.CAMERA, granted = true)
        }
        try {
            await(editEntered, "record never reached prefs.edit()")
            port.close()
            releaseEdit.countDown()
            call.awaitClosedFailure()

            assertTrue(
                "a grant record whose close won before commit must not clear the flag",
                prefs.getBoolean(REQUESTED_CAMERA, false),
            )
        } finally {
            port.close()
            releaseEdit.countDown()
            call.thread.join(TIMEOUT_MILLIS)
            prefs.edit().remove(REQUESTED_CAMERA).commit()
        }
    }

    @Test
    fun close_duringRecordCommit_rollsBackPreviousValue() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = target.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove(REQUESTED_CAMERA).commit()
        val commitEntered = CountDownLatch(1)
        val releaseCommit = CountDownLatch(1)
        val gatedPrefs = BlockingCommitPreferences(prefs, commitEntered, releaseCommit)
        val context = simulatedContext(target, gatedPrefs) { _ ->
            PackageManager.PERMISSION_DENIED
        }
        val port = AndroidPermissionPort(context, testDispatchers)
        val call = PortCall {
            port.recordRequestOutcome(AppPermission.CAMERA, granted = false)
        }
        try {
            await(commitEntered, "record never entered SharedPreferences.commit()")
            port.close()
            releaseCommit.countDown()
            call.awaitClosedFailure()

            // Residual case: the platform commit was already entered, so a
            // transient post-close write cannot be recalled through the
            // SharedPreferences API. Verify the strongest available guarantee:
            // the previous absent value is restored before the call finishes.
            assertFalse(
                "a commit racing close must be compensated",
                prefs.contains(REQUESTED_CAMERA),
            )
        } finally {
            port.close()
            releaseCommit.countDown()
            call.thread.join(TIMEOUT_MILLIS)
            prefs.edit().remove(REQUESTED_CAMERA).commit()
        }
    }
}

private const val PREFS_NAME = "permission_state"
private const val REQUESTED_CAMERA = "requested_CAMERA"
private const val TIMEOUT_SECONDS = 5L
private const val TIMEOUT_MILLIS = 5_000L

private fun await(latch: CountDownLatch, message: String) {
    assertTrue(message, latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
}

/** Starts a caller-owned operation; close() only cancels the port's warm-up. */
private class PortCall(block: suspend () -> Unit) {
    val failure = AtomicReference<Throwable?>()
    val thread = thread(isDaemon = true, name = "permission-port-close-test") {
        try {
            runBlocking { block() }
        } catch (t: Throwable) {
            failure.set(t)
        }
    }

    fun awaitClosedFailure() {
        thread.join(TIMEOUT_MILLIS)
        assertFalse("port call did not finish", thread.isAlive)
        assertTrue("expected closed failure, was ${failure.get()}", failure.get() is IllegalStateException)
    }
}

private fun simulatedContext(
    target: Context,
    preferences: SharedPreferences,
    permissionResult: (String) -> Int,
): ContextWrapper = object : ContextWrapper(target) {
    override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
        permissionResult(permission)

    override fun getApplicationContext(): Context = this

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        if (name == PREFS_NAME) preferences else super.getSharedPreferences(name, mode)
}

/** Pauses only the first editor creation, before any editor mutation/commit. */
private class BlockingEditPreferences(
    private val delegate: SharedPreferences,
    private val editEntered: CountDownLatch,
    private val releaseEdit: CountDownLatch,
) : SharedPreferences by delegate {
    private val gateNextEdit = AtomicBoolean(true)

    override fun edit(): SharedPreferences.Editor {
        if (gateNextEdit.compareAndSet(true, false)) {
            editEntered.countDown()
            releaseEdit.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        }
        return delegate.edit()
    }
}

/** Pauses only the first commit, immediately before the delegate's disk write. */
private class BlockingCommitPreferences(
    private val delegate: SharedPreferences,
    private val commitEntered: CountDownLatch,
    private val releaseCommit: CountDownLatch,
) : SharedPreferences by delegate {
    private val gateNextCommit = AtomicBoolean(true)

    override fun edit(): SharedPreferences.Editor =
        BlockingCommitEditor(delegate.edit(), commitEntered, releaseCommit, gateNextCommit)
}

private class BlockingCommitEditor(
    private val delegate: SharedPreferences.Editor,
    private val commitEntered: CountDownLatch,
    private val releaseCommit: CountDownLatch,
    private val gateNextCommit: AtomicBoolean,
) : SharedPreferences.Editor by delegate {
    override fun commit(): Boolean {
        if (gateNextCommit.compareAndSet(true, false)) {
            commitEntered.countDown()
            releaseCommit.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        }
        return delegate.commit()
    }
}
