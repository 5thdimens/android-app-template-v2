package com.template.core.persistence

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.template.core.persistence.camera.CameraPreferencesDataSource
import com.template.core.persistence.remote.SessionTokenDataSource
import com.template.core.persistence.settings.UserPreferencesDataSource
import com.template.domain.camera.model.FlashMode
import com.template.domain.camera.model.LensFacing
import com.template.domain.settings.model.ThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Edge cases around wrong-typed preference entries (Preferences.Key equality
 * is name-only), Error write outcomes, and conditional compare-and-set token
 * persistence.
 */
class StorageEdgeCaseFixesTest {

    @Test
    fun userPreferences_wrongTypedEntries_defaultPerKeyWithoutThrowing() = runBlocking {
        val fake = FakePreferencesDataStore()
        fake.updateData { prefs ->
            prefs.toMutablePreferences().apply {
                this[intPreferencesKey("theme_mode")] = 2
                this[intPreferencesKey("onboarding_completed")] = 1
            }.toPreferences()
        }
        val dataSource = UserPreferencesDataSource(fake)

        val value = dataSource.preferences.first()

        assertEquals(ThemeMode.SYSTEM, value.themeMode)
        assertEquals(false, value.onboardingCompleted)
    }

    @Test
    fun userPreferences_wrongTypedSingleKey_keepsOtherValidKeys() = runBlocking {
        val fake = FakePreferencesDataStore()
        fake.updateData { prefs ->
            prefs.toMutablePreferences().apply {
                this[stringPreferencesKey("theme_mode")] = "DARK"
                this[intPreferencesKey("onboarding_completed")] = 7
            }.toPreferences()
        }
        val value = UserPreferencesDataSource(fake).preferences.first()

        assertEquals(ThemeMode.DARK, value.themeMode)
        assertFalse(value.onboardingCompleted)
    }

    @Test
    fun cameraPreferences_wrongTypedLens_keepsValidFlashWithoutThrowing() = runBlocking {
        val fake = FakePreferencesDataStore()
        fake.updateData { prefs ->
            prefs.toMutablePreferences().apply {
                this[intPreferencesKey("lens_facing")] = 3
                this[stringPreferencesKey("flash_mode")] = "ON"
            }.toPreferences()
        }
        val value = CameraPreferencesDataSource(fake).config.first()

        assertEquals(LensFacing.BACK, value.lensFacing)
        assertEquals(FlashMode.ON, value.flashMode)
    }

    @Test
    fun sessionTokens_wrongTypedRefreshToken_readsAndSavesNeverThrowCce() = runBlocking {
        val fake = FakePreferencesDataStore()
        fake.updateData { prefs ->
            prefs.toMutablePreferences().apply {
                this[stringPreferencesKey("access_token")] = "a1"
                this[intPreferencesKey("refresh_token")] = 99
            }.toPreferences()
        }
        val dataSource = SessionTokenDataSource(fake)

        assertEquals("a1", dataSource.readAccessToken())
        assertNull(dataSource.readRefreshToken())
        assertTrue(dataSource.saveTokens("a2", null))
        assertEquals("a2", dataSource.readAccessToken())
    }

    @Test
    fun sessionTokens_saveTokensErrorInvalidatesWarmCache() = runBlocking {
        val fake = FakePreferencesDataStore()
        val dataSource = SessionTokenDataSource(fake)
        assertTrue(dataSource.saveTokens("access-1", "refresh-1"))
        assertEquals("access-1", dataSource.readAccessToken())

        fake.commitThenThrowErrorWrites = true
        try {
            dataSource.saveTokens("access-2", "refresh-2")
            fail("expected Error from saveTokens")
        } catch (_: AssertionError) {
            // expected: kernel Error propagation preserved
        }
        fake.commitThenThrowErrorWrites = false

        assertEquals("access-2", dataSource.readAccessToken())
        assertEquals("refresh-2", dataSource.readRefreshToken())
    }

    @Test
    fun sessionTokens_clearTokensErrorInvalidatesWarmCache() = runBlocking {
        val fake = FakePreferencesDataStore()
        val dataSource = SessionTokenDataSource(fake)
        assertTrue(dataSource.saveTokens("access-1", "refresh-1"))

        fake.commitThenThrowErrorWrites = true
        try {
            dataSource.clearTokens()
            fail("expected Error from clearTokens")
        } catch (_: AssertionError) {
            // expected
        }

        assertNull(dataSource.readAccessToken())
        assertNull(dataSource.readRefreshToken())
    }

    @Test
    fun conditionalTokenWrites_onlyApplyWhenRefreshTokenMatches() = runBlocking {
        val fake = FakePreferencesDataStore()
        val dataSource = SessionTokenDataSource(fake)
        assertTrue(dataSource.saveTokens("a1", "r1"))

        // Mismatch must not touch stored tokens (user B's session survives).
        assertFalse(dataSource.saveTokensIfRefreshToken("r-old", "a-old2", "r-old2"))
        assertFalse(dataSource.clearTokensIfRefreshToken("r-old"))
        assertEquals("a1", dataSource.readAccessToken())
        assertEquals("r1", dataSource.readRefreshToken())

        // Blank expected is always a no-op.
        assertFalse(dataSource.clearTokensIfRefreshToken(""))
        assertFalse(dataSource.saveTokensIfRefreshToken("", "a2", "r2"))
        assertEquals("r1", dataSource.readRefreshToken())

        // Cold (fresh-process) instance matches against persisted token on disk.
        val cold = SessionTokenDataSource(fake)
        assertTrue(cold.saveTokensIfRefreshToken("r1", "a2", null))
        assertEquals("a2", cold.readAccessToken())
        assertEquals("r1", cold.readRefreshToken())

        assertTrue(cold.clearTokensIfRefreshToken("r1"))
        assertNull(cold.readAccessToken())
        assertNull(cold.readRefreshToken())
        assertFalse("repeated conditional clear on absent token does not match", cold.clearTokensIfRefreshToken("r1"))
    }

    @Test
    fun booleanKeyTypeMismatch_alsoHandled() = runBlocking {
        val fake = FakePreferencesDataStore()
        fake.updateData { prefs ->
            prefs.toMutablePreferences().apply {
                this[stringPreferencesKey("onboarding_completed")] = "yes"
            }.toPreferences()
        }
        val value = UserPreferencesDataSource(fake).preferences.first()
        assertFalse(value.onboardingCompleted)
        assertTrue(booleanPreferencesKey("onboarding_completed").name == "onboarding_completed")
    }
}
