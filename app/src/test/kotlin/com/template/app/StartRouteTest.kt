package com.template.app

import com.template.feature.fieldsync.SignInRoute
import com.template.feature.media.MediaHomeRoute
import com.template.feature.settings.OnboardingRoute
import com.template.feature.settings.SettingsRoute
import org.junit.Assert.assertEquals
import org.junit.Test

class StartRouteTest {

    @Test
    fun production_firstRun_opensOnboarding() {
        assertEquals(OnboardingRoute, resolveStartRoute(false, null, false, false))
    }

    @Test
    fun production_returningUser_opensSignIn() {
        assertEquals(SignInRoute, resolveStartRoute(false, null, false, true))
    }

    @Test
    fun production_unknownFlag_doesNotForceOnboarding() {
        assertEquals(SignInRoute, resolveStartRoute(false, null, false, null))
    }

    @Test
    fun release_ignoresDebugTargetsAndLegacyExtra() {
        assertEquals(SignInRoute, resolveStartRoute(false, MainActivity.START_AT_MEDIA, true, true))
        assertEquals(OnboardingRoute, resolveStartRoute(false, MainActivity.START_AT_SETTINGS, true, false))
    }

    @Test
    fun debug_targets_openTheirScreen_evenBeforeOnboarding() {
        assertEquals(MediaHomeRoute, resolveStartRoute(true, MainActivity.START_AT_MEDIA, false, false))
        assertEquals(SettingsRoute, resolveStartRoute(true, MainActivity.START_AT_SETTINGS, false, false))
        assertEquals(OnboardingRoute, resolveStartRoute(true, MainActivity.START_AT_ONBOARDING, false, true))
        assertEquals(DiagnosticsRoute, resolveStartRoute(true, MainActivity.START_AT_DIAGNOSTICS, false, true))
        assertEquals(CoreLabRoute, resolveStartRoute(true, MainActivity.START_AT_CORE_LAB, false, true))
    }

    @Test
    fun debug_unknownTarget_fallsBackToProduction() {
        assertEquals(SignInRoute, resolveStartRoute(true, "bogus", false, true))
        assertEquals(OnboardingRoute, resolveStartRoute(true, null, false, false))
    }

    @Test
    fun debug_legacyMediaExtra_stillOpensMedia() {
        assertEquals(MediaHomeRoute, resolveStartRoute(true, null, true, true))
    }

    @Test
    fun popOrFinishRoot_onRootEntry_finishesInsteadOfEmptyingBackStack() {
        val backStack = mutableListOf<androidx.navigation3.runtime.NavKey>(CoreLabRoute)
        var finishCalls = 0

        popOrFinishRoot(backStack, { it is CoreLabRoute }) { finishCalls++ }

        assertEquals("root entry must never be removed", 1, backStack.size)
        assertEquals(CoreLabRoute, backStack.single())
        assertEquals(1, finishCalls)
    }

    @Test
    fun popOrFinishRoot_onNonRootEntry_popsTopWithoutFinishing() {
        val backStack = mutableListOf<androidx.navigation3.runtime.NavKey>(SettingsRoute, DiagnosticsRoute)
        var finishCalls = 0

        popOrFinishRoot(backStack, { it is DiagnosticsRoute }) { finishCalls++ }

        assertEquals(listOf(SettingsRoute), backStack)
        assertEquals(0, finishCalls)
    }

    @Test
    fun popOrFinishRoot_nonMatchingTop_doesNothing() {
        val backStack = mutableListOf<androidx.navigation3.runtime.NavKey>(CoreLabRoute)
        var finishCalls = 0

        popOrFinishRoot(backStack, { it is SettingsRoute }) { finishCalls++ }

        assertEquals(1, backStack.size)
        assertEquals(0, finishCalls)
    }
}
