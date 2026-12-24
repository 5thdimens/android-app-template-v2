package com.template.core.persistence.settings

import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.persistence.FakePreferencesDataStore
import com.template.core.persistence.GetterFailingDataStore
import com.template.domain.settings.model.ThemeMode
import com.template.domain.settings.model.UserPreferences
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/**
 * JVM unit tests for [UserPreferencesDataSource] against a fake DataStore:
 * write timeout mapping, caller-cancellation propagation, and the keep-alive
 * read-retry loop (transient retry, terminal degradation to defaults without
 * completing the flow, and recovery on the same collection).
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class UserPreferencesDataSourceResilienceTest {

    @Test
    fun setThemeMode_hungWrite_timesOutAsTypedFailure() = runTest {
        // Regression: dataStore.edit had no timeout — a wedged store hung the
        // caller forever. The bound must map to the existing typed failure
        // via an ordinary exception (a raw TimeoutCancellationException would
        // escape as caller cancellation).
        val store = FakePreferencesDataStore().apply { hangWrites = true }
        val dataSource = UserPreferencesDataSource(store)

        val result = dataSource.setThemeMode(ThemeMode.DARK)

        assertTrue("a wedged write must fail typed, not hang: $result", result is Result.Failure)
        assertEquals("ERR_PREFS_THEME_UPDATE_FAILED", (result as Result.Failure).error.code)
    }

    @Test
    fun setThemeMode_writeLandingAfterTimeout_verifiesAsSuccess() = runTest {
        // Late commit: the actor applies the edit after the bounded wait
        // expires but inside the verification window. Reporting Failure
        // would contradict the applied value, so the write verifies.
        val store = FakePreferencesDataStore().apply { writeDelayMillis = 11_000 }
        val dataSource = UserPreferencesDataSource(store)

        val result = dataSource.setThemeMode(ThemeMode.DARK)

        assertTrue("late-committed write must verify, was $result", result is Result.Success)
        assertEquals(ThemeMode.DARK, dataSource.preferences.first().themeMode)
    }

    @Test
    fun setThemeMode_callerCancellation_propagatesNotMapped() = runTest {
        val store = FakePreferencesDataStore().apply { hangWrites = true }
        val dataSource = UserPreferencesDataSource(store)
        var result: AppResult<Unit>? = null

        val job = launch { result = dataSource.setThemeMode(ThemeMode.DARK) }
        runCurrent() // let the write start and hang
        job.cancelAndJoin()

        assertTrue(job.isCancelled)
        assertNull("caller cancellation must not map to a typed failure", result)
    }

    @Test
    fun preferences_transientReadFailures_retryThenEmitRealValues() = runTest {
        val store = FakePreferencesDataStore()
        val dataSource = UserPreferencesDataSource(store)
        assertTrue(dataSource.setThemeMode(ThemeMode.DARK) is Result.Success)
        store.readFailuresBeforeSuccess = 2

        val prefs = dataSource.preferences.first()

        assertEquals(ThemeMode.DARK, prefs.themeMode)
        // +1: the write's late-commit verification pre-reads the store once.
        assertEquals("write pre-read + two failed collections retried, then succeeds", 4, store.dataCollections)
    }

    @Test
    fun preferences_synchronousDataGetterFailure_retriesAndReacquires() = runTest {
        val delegate = FakePreferencesDataStore()
        assertTrue(UserPreferencesDataSource(delegate).setThemeMode(ThemeMode.DARK) is Result.Success)
        val store = GetterFailingDataStore(delegate).apply { failuresBeforeSuccess = 1 }

        val prefs = UserPreferencesDataSource(store).preferences.first()

        assertEquals(ThemeMode.DARK, prefs.themeMode)
        assertEquals(2, store.acquisitions)
    }

    @Test
    fun preferences_persistentFailure_degradesToDefaultsThenRecoversOnSameCollection() = runTest {
        // Regression: the old retryWhen+catch emitted defaults once and
        // COMPLETED the flow after its retry budget. The flow must stay
        // alive: defaults on terminal degradation, real values on recovery.
        val store = FakePreferencesDataStore().apply { readFailure = IOException("prefs locked") }
        val dataSource = UserPreferencesDataSource(store)
        val emissions = mutableListOf<UserPreferences>()

        val job = launch { dataSource.preferences.take(2).toList(emissions) }
        runCurrent() // collector starts; first failure recorded
        advanceTimeBy(2_000) // backoff 100+200+400+800+…: budget exhausts
        runCurrent()
        assertEquals("terminal degradation emits defaults once", listOf(UserPreferences()), emissions)

        // Store recovers and holds a non-default value (written through the
        // data source's own write path): the SAME collection emits it.
        store.readFailure = null
        assertTrue(dataSource.setThemeMode(ThemeMode.DARK) is Result.Success)
        advanceUntilIdle()
        job.join()

        assertEquals(2, emissions.size)
        assertEquals(ThemeMode.DARK, emissions[1].themeMode)
    }

    @Test
    fun preferences_callerCancellationDuringBackoff_propagates() = runTest {
        val store = FakePreferencesDataStore().apply { readFailure = IOException("locked") }
        val dataSource = UserPreferencesDataSource(store)

        val job = launch { dataSource.preferences.first() }
        runCurrent() // first failure recorded; the loop is now in backoff delay
        job.cancelAndJoin()

        assertTrue("caller cancellation must propagate out of the retry loop", job.isCancelled)
    }

    @Test
    fun preferences_errorFromStore_propagatesNotDegraded() = runTest {
        val store = FakePreferencesDataStore().apply { readFailure = AssertionError("boom") }
        val dataSource = UserPreferencesDataSource(store)

        try {
            dataSource.preferences.first()
            fail("Expected the store Error to propagate")
        } catch (t: AssertionError) {
            // Expected: Errors are never retried or mapped to defaults.
        }
    }

    @Test
    fun preferences_downstreamCollectorException_propagatesNotRetried() = runTest {
        // Regression: the keep-alive loop used to catch ordinary exceptions
        // around emitAll, so a DOWNSTREAM collector exception was misread as
        // a store failure and retried (swallowed). It must propagate, and the
        // store must not be re-collected. withTimeout bounds the old behavior
        // (endless retry) into a fast, discriminating failure.
        val store = FakePreferencesDataStore()
        val dataSource = UserPreferencesDataSource(store)
        class DownstreamBoom : Exception("downstream collector boom")

        try {
            withTimeout(5_000) {
                dataSource.preferences.collect { throw DownstreamBoom() }
            }
            fail("expected the downstream exception to propagate")
        } catch (t: DownstreamBoom) {
            // Expected: propagated unchanged, not swallowed or retried.
        }
        assertEquals(
            "a downstream exception must not trigger store re-collection",
            1,
            store.dataCollections,
        )
    }

    @Test
    fun preferences_downstreamOperatorException_propagatesNotRetried() = runTest {
        // Same transparency for an exception thrown by a caller-applied
        // downstream operator (map after the data source's flow).
        val store = FakePreferencesDataStore()
        val dataSource = UserPreferencesDataSource(store)
        class DownstreamBoom : Exception("downstream operator boom")

        try {
            withTimeout(5_000) {
                dataSource.preferences.map { throw DownstreamBoom() }.collect { }
            }
            fail("expected the downstream exception to propagate")
        } catch (t: DownstreamBoom) {
            // Expected.
        }
        assertEquals(
            "a downstream exception must not trigger store re-collection",
            1,
            store.dataCollections,
        )
    }

    @Test
    fun setThemeMode_commitThenThrowWrite_verifiesAndSucceeds() = runTest {
        // Regression (pass 63): editBounded caught only timeouts. A commit
        // followed by a throwing ack escaped as Failure while the flow
        // emitted the new value — the UI contradicted itself.
        val store = FakePreferencesDataStore().apply { commitThenThrowWrites = true }
        val dataSource = UserPreferencesDataSource(store)

        val result = dataSource.setThemeMode(ThemeMode.DARK)

        assertTrue("lost-ack commit must verify and succeed", result is Result.Success)
        assertEquals(ThemeMode.DARK, dataSource.preferences.first().themeMode)
    }

    @Test
    fun setThemeMode_commitThenThrowAndVerificationFailure_preservesEditFailure() = runTest {
        val delegate = FakePreferencesDataStore()
        val editBoom = IOException("primary edit failure")
        val verifyBoom = IOException("secondary verify failure")
        var reads = 0
        val store = object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> by delegate {
            override val data = kotlinx.coroutines.flow.flow {
                reads++
                if (reads >= 2) throw verifyBoom
                emit(delegate.current)
            }

            override suspend fun updateData(
                transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences,
            ): androidx.datastore.preferences.core.Preferences {
                throw editBoom
            }
        }

        val result = UserPreferencesDataSource(store).setThemeMode(ThemeMode.DARK)

        assertTrue(result is Result.Failure)
        val cause = (result as Result.Failure).error.cause
        assertTrue(cause is IOException)
        assertEquals(editBoom.message, cause?.message)
    }

    @Test
    fun setThemeMode_idempotentTimedOutWriteRacingConcurrentChange_fails() = runTest {
        val delegate = FakePreferencesDataStore()
        val dataSource = UserPreferencesDataSource(delegate)
        assertTrue(dataSource.setThemeMode(ThemeMode.DARK) is Result.Success)
        val racingStore = object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> by delegate {
            override suspend fun updateData(
                transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences,
            ): androidx.datastore.preferences.core.Preferences {
                delegate.updateData { prefs ->
                    prefs.toMutablePreferences().apply {
                        this[androidx.datastore.preferences.core.stringPreferencesKey("theme_mode")] =
                            ThemeMode.LIGHT.name
                    }
                }
                kotlinx.coroutines.awaitCancellation()
            }
        }

        val result = UserPreferencesDataSource(racingStore).setThemeMode(ThemeMode.DARK)

        assertTrue("idempotent write must not vacuously verify against LIGHT: $result", result is Result.Failure)
    }

    @Test
    fun preferences_activeCollectorSeesWritesWithoutRecollection() = runTest {
        // The fake store must be HOT like a real DataStore: updateData
        // notifies the ACTIVE collector on the SAME collection (no failure,
        // no re-subscription). A cold fake would never emit the second value.
        val store = FakePreferencesDataStore()
        val dataSource = UserPreferencesDataSource(store)
        val emissions = mutableListOf<UserPreferences>()

        val job = launch { dataSource.preferences.take(2).toList(emissions) }
        runCurrent()
        // First emission: the replayed current value (defaults).
        assertEquals(listOf(UserPreferences()), emissions)
        assertEquals(1, store.dataCollections)

        assertTrue(dataSource.setThemeMode(ThemeMode.DARK) is Result.Success)
        withTimeout(5_000) { job.join() } // a cold fake would hang here

        assertEquals(2, emissions.size)
        assertEquals(ThemeMode.DARK, emissions[1].themeMode)
        assertEquals(
            "collector + write verification pre-read saw the write; fake store is hot",
            2,
            store.dataCollections,
        )
    }
}
