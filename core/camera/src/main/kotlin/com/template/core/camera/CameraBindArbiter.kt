package com.template.core.camera

import com.template.domain.camera.model.CameraConfig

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
 *  2. **Busy is acquired before any state is touched** ([beginCapture]);
 *     a second capture is rejected without disturbing the in-flight one.
 *     Acquisition and the closed check are one critical section.
 *  3. **Close vs mutation/publication is atomic.** Attachment, desired
 *     config, bound slot, and state/field publication all use the same lock
 *     as [markClosed]. Thus a close either clears a completed mutation or
 *     refuses a later one; no check-then-act sequence can repopulate a
 *     terminal controller.
 *  4. **Every state publication is close-aware.** [publishIfActive] is the
 *     general funnel for raw state writes. [tryRunIfActive] additionally
 *     lets the controller make a short, non-suspending identity-checked
 *     action (notably the final takePicture invocation) atomic against
 *     attach and close.
 *
 * Lock ordering: the controller always acquires its bindMutex before
 * calling into this class (or holds no lock at all); this class never
 * calls back into the controller except through the [publish]/[teardown]
 * lambdas, which must not suspend or acquire the bindMutex or executor
 * lock. The lambdas are short field/state changes, except for the
 * asynchronous, non-blocking takePicture invocation documented at its call
 * site. Java monitor entry is reentrant for the controller's clear helper.
 */
internal class CameraBindArbiter {
    private val lock = Any()
    private var closed = false
    private var desired: CameraConfig = CameraConfig()
    private var bound: CameraConfig? = null
    private var capturing = false

    fun isClosed(): Boolean = synchronized(lock) { closed }

    fun desiredConfig(): CameraConfig = synchronized(lock) { desired }

    fun boundConfig(): CameraConfig? = synchronized(lock) { bound }

    /**
     * updateConfig path: records the requested config in the desired slot.
     * Returns false when close already won, in which case nothing is
     * written. The ONLY desired-slot writer; the capture path never calls
     * this.
     */
    fun requestConfig(config: CameraConfig): Boolean = requestConfigAnd(config) {}

    /**
     * Variant used by updateConfig to record the desired slot and snapshot
     * the current attachment in the same close/attach critical section.
     * [action] must be non-suspending and must not acquire controller locks.
     */
    fun requestConfigAnd(config: CameraConfig, action: () -> Unit): Boolean = synchronized(lock) {
        if (closed) return@synchronized false
        desired = config
        action()
        true
    }

    /**
     * Atomically publishes a new attachment generation if the controller is
     * still active. The returned generation is null when close won; the
     * lambda must only perform non-suspending field/generation mutations.
     */
    fun tryPublishAttachment(publication: () -> Int): Int? = synchronized(lock) {
        if (closed) return@synchronized null
        publication()
    }

    /**
     * Capture path: acquires the busy flag and checks closed in one critical
     * section. Returns false when a capture is already in flight or close
     * won; the caller distinguishes those cases with [isClosed].
     */
    fun beginCapture(): Boolean = synchronized(lock) {
        if (closed || capturing) return@synchronized false
        capturing = true
        true
    }

    /** Capture path: releases the busy flag (from `finally`). */
    fun endCapture() {
        synchronized(lock) { capturing = false }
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
     * Runs a short identity-checked action atomically against attach/close.
     * The action returns false when its own precondition no longer holds;
     * false is also returned when closed. No suspension is permitted in the
     * action. This is used for the final rotation + takePicture invocation,
     * whose CameraX call is asynchronous and does not write on the caller
     * thread.
     */
    fun tryRunIfActive(action: () -> Boolean): Boolean = synchronized(lock) {
        if (closed) return@synchronized false
        action()
    }

    /**
     * Records the config a bind / flash-only fast path applied. Close-aware:
     * skips a non-null publication when closed so the bound slot can never
     * be repopulated after [markClosed] cleared it. Clearing with null is
     * always safe.
     */
    fun recordBound(config: CameraConfig?) {
        synchronized(lock) {
            if (config == null) {
                bound = null
            } else if (!closed) {
                bound = config
            }
        }
    }

    /**
     * Clears the bound slot and runs field teardown under the same lock,
     * including when closed. Unlike [recordBound], this is intended for
     * teardown and therefore always performs the clear.
     */
    fun clearBound(teardown: () -> Unit) {
        synchronized(lock) {
            bound = null
            teardown()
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
    fun tryPublishBound(config: CameraConfig, publish: () -> Unit): Boolean =
        tryPublishBoundIf(config, { true }, publish)

    /**
     * Variant of [tryPublishBound] with an identity precondition evaluated
     * under the same lock. A stale platform bind therefore cannot publish
     * after a newer attach even if the attach happened during the platform
     * call.
     */
    fun tryPublishBoundIf(
        config: CameraConfig,
        condition: () -> Boolean,
        publish: () -> Unit,
    ): Boolean = synchronized(lock) {
        if (closed || !condition()) return@synchronized false
        bound = config
        publish()
        true
    }

    /**
     * close() path: marks the arbiter closed, clears the bound slot, and
     * runs [teardown] (the controller's field/state teardown) under the
     * same lock used by every publication/mutation above. Returns false
     * when already closed (close() is idempotent — teardown must not run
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
