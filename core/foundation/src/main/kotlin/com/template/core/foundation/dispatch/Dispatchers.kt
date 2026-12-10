package com.template.core.foundation.dispatch

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Dispatcher port (blueprint §2, shared kernel). Infra modules inject this
 * instead of referencing `Dispatchers.*` directly, so tests can substitute
 * `UnconfinedTestDispatcher`.
 */
interface DispatcherProvider {
    val main: CoroutineDispatcher
    val io: CoroutineDispatcher
    val default: CoroutineDispatcher
    val unconfined: CoroutineDispatcher

    companion object {
        val Default: DispatcherProvider = object : DispatcherProvider {
            // Lazy: merely touching Default must not fail on pure-JVM
            // processes (no Dispatchers.Main service there) — only actually
            // accessing `main` may. Eager vals would poison the whole
            // provider object with ExceptionInInitializerError for JVM-only
            // consumers of this shared kernel.
            override val main: CoroutineDispatcher by lazy { Dispatchers.Main }
            override val io: CoroutineDispatcher by lazy { Dispatchers.IO }
            override val default: CoroutineDispatcher by lazy { Dispatchers.Default }
            override val unconfined: CoroutineDispatcher by lazy { Dispatchers.Unconfined }
        }
    }
}
