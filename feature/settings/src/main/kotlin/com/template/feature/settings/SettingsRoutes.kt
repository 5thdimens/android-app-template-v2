package com.template.feature.settings

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** Settings Navigation3 route contract. `:app` registers the entry. */
@Serializable
data object SettingsRoute : NavKey
