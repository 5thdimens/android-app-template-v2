package com.template.core.notifications

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The app-wide [NotificationCenter] available to composables (provided by
 * `:app`'s `NotificationHost` above the navigation host).
 *
 * ViewModels should prefer constructor injection; this local is for
 * UI-initiated notifications whose trigger lives in composition (e.g. the
 * camera permission rationale, whose launcher only exists in the screen).
 *
 * Null outside a host (previews, isolated component tests): callers must
 * treat null as "nowhere to show this" and no-op, never crash.
 */
val LocalNotificationCenter = staticCompositionLocalOf<NotificationCenter?> { null }
