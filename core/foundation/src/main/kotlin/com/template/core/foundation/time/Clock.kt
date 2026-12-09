package com.template.core.foundation.time

import java.time.Instant

/** Time port so domain logic is deterministic in tests. */
fun interface Clock {
    fun now(): Instant

    companion object {
        val SYSTEM: Clock = Clock { Instant.now() }
    }
}
