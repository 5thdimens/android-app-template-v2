package com.template.app

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * Debug-only host route for the diagnostics/demo screen. Registered by
 * MainActivity only when BuildConfig.DEBUG so release builds never expose
 * the remote-transfer check or in-memory log viewer.
 */
@Serializable
data object DiagnosticsRoute : NavKey

/**
 * Debug-only probe screen for the platform core ports (location, clipboard,
 * notifications, network). Registered only when BuildConfig.DEBUG, like
 * [DiagnosticsRoute].
 */
@Serializable
data object CoreLabRoute : NavKey
