package com.template.core.camera

import com.template.domain.camera.model.CameraConfig
import java.util.concurrent.atomic.AtomicBoolean

/**
 * CameraX-free owner of [AndroidCameraController]'s bind/capture
 * arbitration state, extracted so the concurrency contracts are
 * deterministically JVM-testable (the controller delegates every decision
 * here; CameraX calls and the state flow stay in the controller).
 *
 * Contracts encoded here:
 *
 *  1. **Two config slots.** [desiredConfig] is the user's requested config,
 *     written only by [requestConfig] (the updateConfig path). A one-shot
 *     capture config never enters this class — [beginCapture] takes no
 *     config — so a capture can never clobber a config request that
 *     arrived mid-capture (capture() used to overwrite desiredConfig,
 *     losing the deferred request).
 *  2. **Busy is CAS-acquired before any state is touched**
 *     ([beginCapture]); a second capture is rejected without disturbing
 *     the in-flight one.
 *  3. **Close vs bind publication is atomic.** [tryPublishBound] re-checks
 *     [closed] and runs the field/state publication under the same lock
 *     [markClosed] uses for its teardown, so a close() racing a completed
 *     platform bind can never resurrect Bound after closed: whichever side
 *     runs second sees the other's result.
 *  4. **Every state publication is close-aware.** [publishIfActive] is the
 *     general funnel for raw state writes (Bound/Capturing/Failed in the
 *     identity/flash bind paths and the capture/shoot/cancel/restore/failure
 *     paths): the write runs under the publication lock IFF not closed, so
 *     a close() racing any of them is never followed by a resurrected
 *     non-terminal state. [recordBound] likewise skips when closed.
 *
 * Lock ordering: the controller always acquires its bindMutex before
 * calling into this class (or holds no lock at all); this class never
 * calls back into the controller except through the [publish]/[teardown]
 * lambdas, which must not acquire the bindMutex or the executor lock.
 */
internal class CameraBindArbiter {
    private val lock = Any()
    private var closed = false
    private var desired: CameraConfig = CameraConfig()
    private var bound: CameraConfig? = null
    private val capturing = AtomicBoolean(false)

    fun isClosed(): Boolean = synchronized(lock) { closed }

    fun desiredConfig(): CameraConfig = synchronized(lock) { desired }

    fun boundConfig(): CameraConfig? = synchronized(lock) { bound }

    /**
     * updateConfig path: records the requested config in the desired slot.
     * The ONLY desired-slot writer; the capture path never calls this.
     */
    fun requestConfig(config: CameraConfig) {
        synchronized(lock) { desired = config }
    }

    /**
     * Capture path: CAS-acquires the busy flag. Returns false when a
     * capture is already in flight (the caller fails ERR_CAMERA_BUSY
     * without touching state). Deliberately takes no config: the shoot
     * config is one-shot and must not clobber the desired slot.
     */
    fun beginCapture(): Boolean = capturing.compareAndSet(false, true)

    /** Capture path: releases the busy flag (from `finally`). */
    fun endCapture() {
        capturing.set(false)
    }

    /**
     * General close-aware publication funnel: runs [publication] (a raw
     * state/field write) under the publication lock IFF the controller is
     * not closed — atomically against [markClosed]. Returns false when
     * closed, in which case the caller skips the publication (close()
     * already set the terminal state) or fails closed. [publication] runs
     * under the lock and must not suspend or acquire the controller's
     * bindMutex / executor lock.
     */
    fun publishIfActive(publication: () -> Unit): Boolean = synchronized(lock) {
        if (closed) return@synchronized false
        publication()
        true
    }

    /**
     * Records the config a bind / flash-only fast path applied. Close-aware:
     * skips when closed so the bound slot can never be repopulated after
     * [markClosed] cleared it. (Clearing with null is always safe.)
     */
    fun recordBound(config: CameraConfig?) {
        synchronized(lock) {
            if (closed) return@synchronized
            bound = config
        }
    }

    /**
     * Bind path: publishes [config] as the bound config and runs [publish]
     * (the controller's field/state assignment) IFF the controller is not
     * closed — all under one lock, atomically against [markClosed].
     * Returns false when close() won the race: the caller must then unbind
     * the just-bound use cases and fail closed instead of resurrecting
     * Bound on a dead controller. [publish] runs under the lock and must
     * not suspend or acquire the controller's bindMutex.
     */
    fun tryPublishBound(config: CameraConfig, publish: () -> Unit): Boolean = synchronized(lock) {
        if (closed) return@synchronized false
        bound = config
        publish()
        true
    }

    /**
     * close() path: marks the arbiter closed, clears the bound slot, and
     * runs [teardown] (the controller's field/state teardown) under the
     * same lock [tryPublishBound] publishes under. Returns false when
     * already closed (close() is idempotent — the teardown must not run
     * twice). [teardown] runs under the lock and must not suspend or
     * acquire the controller's bindMutex.
     */
    fun markClosed(teardown: () -> Unit): Boolean = synchronized(lock) {
        if (closed) return@synchronized false
        closed = true
        bound = null
        teardown()
        true
    }
}
