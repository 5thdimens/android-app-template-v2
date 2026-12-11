package com.template.feature.fieldsync

import com.template.feature.fieldsync.newsurvey.NewSurveyUiState
import com.template.feature.fieldsync.surveys.SurveyFilter
import com.template.feature.fieldsync.surveys.SurveysUiState
import com.template.domain.survey.model.Survey
import com.template.domain.survey.model.SurveyCategory
import com.template.domain.survey.model.SyncStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class FieldsyncLogicTest {

    private fun survey(
        id: String,
        name: String,
        category: SurveyCategory,
        status: SyncStatus,
        at: String,
    ) = Survey(
        id = id,
        locationName = name,
        category = category,
        sector = Survey.DEFAULT_SECTOR,
        collectedAt = Instant.parse(at),
        syncStatus = status,
        metricSummary = "1.0ha",
    )

    private val flora = survey("1", "Canopy Transect", SurveyCategory.FLORA, SyncStatus.SYNCED, "2026-12-09T10:00:00Z")
    private val hydro = survey("2", "Soil Core", SurveyCategory.HYDROLOGY, SyncStatus.PENDING, "2026-12-09T12:00:00Z")
    private val faunaDraft = survey("3", "Avian Station", SurveyCategory.FAUNA, SyncStatus.DRAFT, "2026-12-08T09:00:00Z")

    @Test fun visibleSurveysFiltersSortsAndSearches() {
        val base = SurveysUiState(
            isLoading = false,
            templatesDownloaded = true,
            surveys = listOf(flora, hydro, faunaDraft),
        )
        // Default: newest first.
        assertEquals(listOf("2", "1", "3"), base.visibleSurveys.map { it.id })
        // Oldest first toggle.
        assertEquals(
            listOf("3", "1", "2"),
            base.copy(newestFirst = false).visibleSurveys.map { it.id },
        )
        // Pending filter includes drafts (both await queue action).
        assertEquals(
            listOf("2", "3"),
            base.copy(filter = SurveyFilter.PENDING).visibleSurveys.map { it.id },
        )
        assertEquals(
            listOf("1"),
            base.copy(filter = SurveyFilter.FLORA).visibleSurveys.map { it.id },
        )
        // Query matches location names case-insensitively.
        assertEquals(
            listOf("2"),
            base.copy(query = "soil").visibleSurveys.map { it.id },
        )
        // Alerts-sheet count: pending + drafts are both queued (stitch1 semantics).
        assertEquals(2, base.pendingCount)
    }

    @Test fun percentParsingAcceptsDotAndCommaRejectsOutOfRange() {
        assertEquals(74.5, NewSurveyUiState.parsePercent("74.5"))
        assertEquals(74.5, NewSurveyUiState.parsePercent("74,5"))
        assertEquals(74.5, NewSurveyUiState.parsePercent("74.5 %"))
        assertEquals(0.0, NewSurveyUiState.parsePercent("0"))
        assertEquals(100.0, NewSurveyUiState.parsePercent("100"))
        assertNull(NewSurveyUiState.parsePercent("100.1"))
        assertNull(NewSurveyUiState.parsePercent("-1"))
        assertNull(NewSurveyUiState.parsePercent("abc"))
        assertNull(NewSurveyUiState.parsePercent(""))
    }

    @Test fun formErrorsOnlySurfaceAfterSaveAttempt() {
        // Explicitly blank form (the stitch defaults are prefilled).
        val fresh = NewSurveyUiState(
            locationName = "",
            canopyCover = "",
            vegetationType = null,
            soilMoisture = "",
            exposure = null,
            dateMillis = null,
            hour = null,
            minute = null,
        )
        assertFalse(fresh.locationError)
        assertFalse(fresh.canopyError)
        val attempted = fresh.copy(showErrors = true)
        assertTrue(attempted.locationError)
        assertTrue(attempted.canopyError)
        assertTrue(attempted.soilError)
        assertTrue(attempted.vegetationError)
        assertTrue(attempted.exposureError)
        assertTrue(attempted.dateTimeError)
    }

    @Test fun newSurveyDefaultsMatchStitchMock() {
        val fresh = NewSurveyUiState()
        assertEquals("75 %", fresh.canopyCover)
        assertEquals("24.5 %", fresh.soilMoisture)
        assertEquals(14, fresh.hour)
        assertEquals(32, fresh.minute)
        assertEquals("37.7749 N, 122.4194 W", fresh.gpsText)
        assertFalse(fresh.copy(showErrors = true).vegetationError)
        assertFalse(fresh.copy(showErrors = true).exposureError)
        assertFalse(fresh.copy(showErrors = true).dateTimeError)
        assertTrue(fresh.copy(showErrors = true).locationError)
    }

    @Test fun gpsParsingAcceptsHemisphereAndSignedForms() {
        assertEquals(
            37.7749 to -122.4194,
            NewSurveyUiState.parseGps("37.7749 N, 122.4194 W"),
        )
        assertEquals(
            45.5152 to -122.6784,
            NewSurveyUiState.parseGps("45.5152, -122.6784"),
        )
        assertEquals(
            -33.86 to 151.21,
            NewSurveyUiState.parseGps("33.86 S, 151.21 E"),
        )
        assertEquals(null, NewSurveyUiState.parseGps("not-a-fix"))
        assertEquals(null, NewSurveyUiState.parseGps("999, 999"))
        assertEquals(null, NewSurveyUiState.parseGps(""))
    }
}
