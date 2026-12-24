package com.template.core.persistence

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import java.io.IOException

/**
 * JVM fake for [DataStore] so the preferences data sources can be unit
 * tested without Android. Each collection of [data] re-runs the builder
 * (like re-subscribing to a real store after a failure): the next
 * [readFailuresBeforeSuccess] collections throw a transient [IOException],
 * then [readFailure] (when set) keeps failing every collection, then the
 * collector joins the HOT [updates] stream — [MutableSharedFlow] with
 * replay=1, so a fresh collector immediately gets [current] and [updateData]
 * notifies ACTIVE collectors, exactly like a real DataStore.
 */
internal class FakePreferencesDataStore : DataStore<Preferences> {

    private val updates = MutableSharedFlow<Preferences>(replay = 1)

    var current: Preferences = emptyPreferences()
        private set

    init {
        // Seed the replay cache so the first collection emits the current
        // value immediately (a real DataStore's first emission).
        updates.tryEmit(current)
    }

    /** Transient failures: the next N collections of [data] throw. */
    var readFailuresBeforeSuccess: Int = 0

    /** Persistent failure: every [data] collection throws this (after the transient budget). */
    var readFailure: Throwable? = null

    /** When true, [updateData] never returns (wedged write). */
    var hangWrites: Boolean = false

    /**
     * When > 0, [updateData] queues the transform on a store-owned
     * (NonCancellable) scope, suspends the caller, and lands the write
     * after this delay — emulating a real DataStore actor whose queued
     * edit survives the caller's bounded-wait cancellation (late commit).
     */
    var writeDelayMillis: Long = 0

    /** When true, [updateData] commits + notifies, then throws (lost ack). */
    var commitThenThrowWrites: Boolean = false

    /** When true, [updateData] commits + notifies, then throws an [Error]. */
    var commitThenThrowErrorWrites: Boolean = false

    var dataCollections: Int = 0
    var updateCalls: Int = 0

    override val data: Flow<Preferences> = flow {
        dataCollections++
        if (readFailuresBeforeSuccess > 0) {
            readFailuresBeforeSuccess--
            throw IOException("transient read failure")
        }
        readFailure?.let { throw it }
        emitAll(updates) // hot: replays current, then live updates until cancelled
    }

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
        updateCalls++
        if (hangWrites) awaitCancellation()
        if (writeDelayMillis > 0) {
            val delayMs = writeDelayMillis
            CoroutineScope(kotlin.coroutines.coroutineContext + NonCancellable).launch {
                delay(delayMs)
                current = transform(current)
                updates.emit(current)
            }
            awaitCancellation()
        }
        current = transform(current)
        updates.emit(current) // notify ACTIVE collectors (hot store semantics)
        if (commitThenThrowWrites) throw IOException("lost ack after commit")
        if (commitThenThrowErrorWrites) throw AssertionError("lost ack Error after commit")
        return current
    }
}

/** DataStore whose [data] GETTER fails before a flow can be returned. */
internal class GetterFailingDataStore(
    private val delegate: DataStore<Preferences>,
) : DataStore<Preferences> by delegate {
    var failuresBeforeSuccess: Int = 0
    var acquisitions: Int = 0

    override val data: Flow<Preferences>
        get() {
            acquisitions++
            if (acquisitions <= failuresBeforeSuccess) {
                throw IOException("synchronous data getter failure")
            }
            return delegate.data
        }
}
