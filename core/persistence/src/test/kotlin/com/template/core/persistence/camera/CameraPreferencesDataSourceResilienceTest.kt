package com.template.core.persistence.camera

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.persistence.FakePreferencesDataStore
import com.template.core.persistence.GetterFailingDataStore
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.FlashMode
import com.template.domain.camera.model.LensFacing
import com.template.domain.camera.port.CameraPreferencesPort
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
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
 * JVM unit tests for [CameraPreferencesDataSource] against a fake DataStore:
 * write timeout mapping, caller-cancellation propagation, and the keep-alive
 * read-retry loop (transient retry, terminal degradation to defaults without
 * completing the flow, and recovery on the same collection).
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CameraPreferencesDataSourceResilienceTest {

    @Test
    fun updateConfig_hungWrite_timesOutAsTypedFailure() = runTest {
        // Regression: dataStore.edit had no timeout — a wedged store hung the
        // caller forever. The bound must map to the existing typed failure
        // via an ordinary exception (a raw TimeoutCancellationException would
        // escape as caller cancellation).
        val store = FakePreferencesDataStore().apply { hangWrites = true }
        val dataSource = CameraPreferencesDataSource(store)

        val result = dataSource.updateConfig(CameraConfig(LensFacing.FRONT, FlashMode.ON))

        assertTrue("a wedged write must fail typed, not hang: $result", result is Result.Failure)
        val failure = (result as Result.Failure).error
        assertEquals("ERR_PREFS_CAMERA_UPDATE_FAILED", failure.code)
        assertEquals(
            "a timed-out submitted edit may still commit late",
            true,
            failure.metadata[CameraPreferencesPort.METADATA_WRITE_UNCERTAIN],
        )
    }

    @Test
    fun updateConfig_verificationReadFailure_isMarkedWriteUncertain() = runTest {
        val delegate = FakePreferencesDataStore().apply { hangWrites = true }
        val store = VerificationFailingDataStore(delegate)

        val result = CameraPreferencesDataSource(store)
            .updateConfig(CameraConfig(LensFacing.FRONT, FlashMode.ON))

        assertTrue("verification failure must map typed, was $result", result is Result.Failure)
        val error = (result as Result.Failure).error
        assertEquals("ERR_PREFS_CAMERA_UPDATE_FAILED", error.code)
        assertEquals(
            "a timed-out edit whose verification read failed remains uncertain",
            true,
            error.metadata[CameraPreferencesPort.METADATA_WRITE_UNCERTAIN],
        )
    }

    @Test
    fun updateConfig_postCommitException_isMarkedWriteUncertain() = runTest {
        val delegate = FakePreferencesDataStore()
        val expected = CameraConfig(LensFacing.FRONT, FlashMode.ON)

        val result = CameraPreferencesDataSource(CommitThenThrowDataStore(delegate))
            .updateConfig(expected)

        assertTrue("lost write acknowledgement must map typed, was $result", result is Result.Failure)
        val error = (result as Result.Failure).error
        assertEquals("ERR_PREFS_CAMERA_UPDATE_FAILED", error.code)
        assertEquals(
            "a committed edit whose acknowledgement threw remains uncertain",
            true,
            error.metadata[CameraPreferencesPort.METADATA_WRITE_UNCERTAIN],
        )
        assertEquals(
            "the fake must have actually committed before the throw",
            expected,
            CameraPreferencesDataSource(delegate).config.first(),
        )
    }

    @Test
    fun updateConfig_delayedWriteWithinVerifyWindow_returnsSuccess() = runTest {
        val store = FakePreferencesDataStore().apply { writeDelayMillis = 11_000 }
        val dataSource = CameraPreferencesDataSource(store)
        val expected = CameraConfig(LensFacing.FRONT, FlashMode.ON)

        val result = dataSource.updateConfig(expected)

        assertTrue("late-committed write must verify, was $result", result is Result.Success)
        assertEquals(expected, dataSource.config.first())
    }

    @Test
    fun updateConfig_callerCancellation_propagatesNotMapped() = runTest {
        val store = FakePreferencesDataStore().apply { hangWrites = true }
        val dataSource = CameraPreferencesDataSource(store)
        var result: AppResult<Unit>? = null

        val job = launch { result = dataSource.updateConfig(CameraConfig(LensFacing.FRONT)) }
        runCurrent() // let the write start and hang
        job.cancelAndJoin()

        assertTrue(job.isCancelled)
        assertNull("caller cancellation must not map to a typed failure", result)
    }

    @Test
    fun config_transientReadFailures_retryThenEmitRealValues() = runTest {
        val store = FakePreferencesDataStore()
        val dataSource = CameraPreferencesDataSource(store)
        val expected = CameraConfig(lensFacing = LensFacing.FRONT, flashMode = FlashMode.ON)
        assertTrue(dataSource.updateConfig(expected) is Result.Success)
        store.readFailuresBeforeSuccess = 2

        val config = dataSource.config.first()

        assertEquals(expected, config)
        // +1: the write's late-commit verification pre-reads the store once.
        assertEquals("write pre-read + two failed collections retried, then succeeds", 4, store.dataCollections)
    }

    @Test
    fun config_synchronousDataGetterFailure_retriesAndReacquires() = runTest {
        val delegate = FakePreferencesDataStore()
        val expected = CameraConfig(lensFacing = LensFacing.FRONT, flashMode = FlashMode.ON)
        assertTrue(CameraPreferencesDataSource(delegate).updateConfig(expected) is Result.Success)
        val store = GetterFailingDataStore(delegate).apply { failuresBeforeSuccess = 1 }

        val config = CameraPreferencesDataSource(store).config.first()

        assertEquals(expected, config)
        assertEquals(2, store.acquisitions)
    }

    @Test
    fun config_persistentFailure_degradesToDefaultsThenRecoversOnSameCollection() = runTest {
        // Regression: the old retryWhen+catch emitted defaults once and
        // COMPLETED the flow after its retry budget. The flow must stay
        // alive: defaults on terminal degradation, real values on recovery.
        val store = FakePreferencesDataStore().apply { readFailure = IOException("prefs locked") }
        val dataSource = CameraPreferencesDataSource(store)
        val emissions = mutableListOf<CameraConfig>()

        val job = launch { dataSource.config.take(2).toList(emissions) }
        runCurrent() // collector starts; first failure recorded
        advanceTimeBy(2_000) // backoff 100+200+400+800+…: budget exhausts
        runCurrent()
        assertEquals("terminal degradation emits defaults once", listOf(CameraConfig()), emissions)

        // Store recovers and holds a non-default value (written through the
        // data source's own write path): the SAME collection emits it.
        store.readFailure = null
        val recovered = CameraConfig(lensFacing = LensFacing.FRONT, flashMode = FlashMode.ON)
        assertTrue(dataSource.updateConfig(recovered) is Result.Success)
        advanceUntilIdle()
        job.join()

        assertEquals(2, emissions.size)
        assertEquals(recovered, emissions[1])
    }

    @Test
    fun config_downstreamCollectorException_propagatesNotRetried() = runTest {
        // Regression: the keep-alive loop used to catch ordinary exceptions
        // around emitAll, so a DOWNSTREAM collector exception was misread as
        // a store failure and retried (swallowed). It must propagate, and the
        // store must not be re-collected. withTimeout bounds the old behavior
        // (endless retry) into a fast, discriminating failure.
        val store = FakePreferencesDataStore()
        val dataSource = CameraPreferencesDataSource(store)
        class DownstreamBoom : Exception("downstream collector boom")

        try {
            withTimeout(5_000) {
                dataSource.config.collect { throw DownstreamBoom() }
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

    private class CommitThenThrowDataStore(
        private val delegate: DataStore<Preferences>,
    ) : DataStore<Preferences> by delegate {
        override suspend fun updateData(
            transform: suspend (Preferences) -> Preferences,
        ): Preferences {
            delegate.updateData(transform)
            throw IOException("write acknowledgement failed")
        }
    }

    private class VerificationFailingDataStore(
        private val delegate: DataStore<Preferences>,
    ) : DataStore<Preferences> by delegate {
        private var reads = 0

        override val data: Flow<Preferences> = flow {
            reads++
            if (reads >= 2) throw IOException("verification read failed")
            emitAll(delegate.data)
        }
    }

    @Test
    fun updateConfig_idempotentTimedOutWriteRacingConcurrentChange_fails() = runTest {
        val delegate = FakePreferencesDataStore()
        val target = CameraConfig(LensFacing.FRONT, FlashMode.ON)
        assertTrue(CameraPreferencesDataSource(delegate).updateConfig(target) is Result.Success)
        val racingStore = object : DataStore<Preferences> by delegate {
            override suspend fun updateData(
                transform: suspend (Preferences) -> Preferences,
            ): Preferences {
                delegate.updateData { prefs ->
                    prefs.toMutablePreferences().apply {
                        this[androidx.datastore.preferences.core.stringPreferencesKey("lens_facing")] =
                            LensFacing.BACK.name
                    }
                }
                kotlinx.coroutines.awaitCancellation()
            }
        }

        val result = CameraPreferencesDataSource(racingStore).updateConfig(target)

        assertTrue("idempotent write must not vacuously verify against BACK: $result", result is Result.Failure)
    }

    @Test
    fun config_activeCollectorSeesWritesWithoutRecollection() = runTest {
        // The fake store must be HOT like a real DataStore: updateData
        // notifies the ACTIVE collector on the SAME collection (no failure,
        // no re-subscription). A cold fake would never emit the second value.
        val store = FakePreferencesDataStore()
        val dataSource = CameraPreferencesDataSource(store)
        val emissions = mutableListOf<CameraConfig>()

        val job = launch { dataSource.config.take(2).toList(emissions) }
        runCurrent()
        // First emission: the replayed current value (defaults).
        assertEquals(listOf(CameraConfig()), emissions)
        assertEquals(1, store.dataCollections)

        val updated = CameraConfig(lensFacing = LensFacing.FRONT, flashMode = FlashMode.ON)
        assertTrue(dataSource.updateConfig(updated) is Result.Success)
        withTimeout(5_000) { job.join() } // a cold fake would hang here

        assertEquals(2, emissions.size)
        assertEquals(updated, emissions[1])
        assertEquals(
            "collector + write verification pre-read saw the write; fake store is hot",
            2,
            store.dataCollections,
        )
    }
}
