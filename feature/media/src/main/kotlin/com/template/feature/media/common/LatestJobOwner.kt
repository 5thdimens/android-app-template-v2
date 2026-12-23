package com.template.feature.media.common

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/**
 * Owns a replaceable family of jobs whose work must never overlap.
 *
 * Every unfinished predecessor is retained, rather than only the most recently
 * launched job. Replacement cancels all of them synchronously, and the new job
 * joins all of them before running [block]. Consequently, cancelling an
 * intermediate job while it is waiting cannot orphan an older job's cleanup.
 *
 * Jobs are pruned only when they actually complete, never merely because they
 * are no longer active: a cancelled job can still be in NonCancellable cleanup.
 */
internal class LatestJobOwner {
    private val lock = Any()
    private val jobs = mutableListOf<Job>()

    fun launch(scope: CoroutineScope, block: suspend () -> Unit): Job {
        val job = synchronized(lock) {
            val predecessors = jobs.toList()
            predecessors.forEach { it.cancel() }

            // Do not run block before the new job has been published and its
            // completion pruner installed. This also makes immediate completion
            // on an unconfined dispatcher safe.
            scope.launch(start = CoroutineStart.LAZY) {
                predecessors.joinAll()
                block()
            }.also { newJob ->
                jobs += newJob
                newJob.invokeOnCompletion {
                    synchronized(lock) { jobs.remove(newJob) }
                }
            }
        }

        // Starting outside the lock keeps unconfined work and reentrant
        // completion callbacks from running while the owner lock is held.
        job.start()
        return job
    }
}
