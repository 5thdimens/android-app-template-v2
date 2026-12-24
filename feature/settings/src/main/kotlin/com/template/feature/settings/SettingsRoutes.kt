package com.template.feature.settings

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** Settings Navigation3 route contract. `:app` registers the entry. */
@Serializable
data object SettingsRoute : NavKey

/**
 * First-run onboarding (also reachable from Settings as a replay). `:app`
 * decides when it is the start destination from the persisted flag.
 */
@Serializable
data object OnboardingRoute : NavKey
