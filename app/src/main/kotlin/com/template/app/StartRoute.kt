package com.template.app

import androidx.navigation3.runtime.NavKey
import com.template.feature.fieldsync.SignInRoute
import com.template.feature.media.MediaHomeRoute
import com.template.feature.settings.OnboardingRoute
import com.template.feature.settings.SettingsRoute

/**
 * Picks the first destination of the back stack. Debug targets (E2E deep
 * links, honored only in debug builds) win over everything else. Production
 * opens FieldSync sign-in, or onboarding on first run.
 *
 * [onboardingCompleted] is null when the synchronous first-frame preferences
 * read timed out. The flag is unknown then, so a returning user is never
 * shown onboarding because storage was slow.
 */
internal fun resolveStartRoute(
    debugBuild: Boolean,
    debugTarget: String?,
    legacyMediaExtra: Boolean,
    onboardingCompleted: Boolean?,
): NavKey {
    if (debugBuild) {
        debugStartRoute(debugTarget)?.let { return it }
        if (legacyMediaExtra) return MediaHomeRoute
    }
    return if (onboardingCompleted == false) OnboardingRoute else SignInRoute
}

private fun debugStartRoute(target: String?): NavKey? = when (target) {
    MainActivity.START_AT_MEDIA -> MediaHomeRoute
    MainActivity.START_AT_SETTINGS -> SettingsRoute
    MainActivity.START_AT_ONBOARDING -> OnboardingRoute
    MainActivity.START_AT_DIAGNOSTICS -> DiagnosticsRoute
    MainActivity.START_AT_CORE_LAB -> CoreLabRoute
    else -> null
}

/**
 * Toolbar Back behavior for screens that may also be root start destinations
 * (debug `START_AT_*` routes such as Core Lab / Settings / Diagnostics):
 * pop the matching top entry only when more than one entry exists; on a root
 * entry call [finishActivity] (matching system Back, which Nav3 leaves to the
 * activity at root). Popping the last entry crashes Nav3 1.2 with
 * `IllegalArgumentException("NavDisplay backstack cannot be empty")`.
 */
internal fun popOrFinishRoot(
    backStack: MutableList<NavKey>,
    matches: (NavKey?) -> Boolean,
    finishActivity: () -> Unit,
) {
    if (!matches(backStack.lastOrNull())) return
    if (backStack.size > 1) {
        backStack.removeAt(backStack.lastIndex)
    } else {
        finishActivity()
    }
}
