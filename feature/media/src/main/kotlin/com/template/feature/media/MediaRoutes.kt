package com.template.feature.media

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * Feature-local Navigation3 route contracts (blueprint §3.3).
 * `:app` registers entries for these; the feature never imports `:app`.
 * Nav3 1.x requires keys to be `@Serializable` + implement [NavKey].
 */
@Serializable
data object MediaHomeRoute : NavKey

@Serializable
data object CameraRoute : NavKey

@Serializable
data class MediaDetailRoute(val mediaId: String) : NavKey
