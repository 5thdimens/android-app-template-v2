package com.template.data.survey

import com.template.core.foundation.result.Result
import com.template.domain.survey.model.Survey
import com.template.domain.survey.model.SurveyCategory
import com.template.domain.survey.model.SyncStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class InMemorySurveyRepositoryTest {

    private fun survey(id: String, at: String) = Survey(
        id = id,
        locationName = "Plot $id",
        category = SurveyCategory.FLORA,
        sector = Survey.DEFAULT_SECTOR,
        collectedAt = Instant.parse(at),
        syncStatus = SyncStatus.PENDING,
        metricSummary = "1.0ha",
    )

    @Test fun templatesGateStartsClosedAndDownloadSeedsNewestFirst() = runBlocking {
        val repo = InMemorySurveyRepository()
        assertFalse(repo.observeTemplatesDownloaded().first())
        assertEquals(0, (repo.observeSurveys().first() as Result.Success).value.size)

        assertTrue(repo.downloadTemplates() is Result.Success)

        assertTrue(repo.observeTemplatesDownloaded().first())
        val seeded = (repo.observeSurveys().first() as Result.Success).value
        assertEquals(5, seeded.size)
        assertEquals("sv-104", seeded.first().id)
        assertEquals(
            seeded.map { it.collectedAt },
            seeded.map { it.collectedAt }.sortedDescending(),
        )
        // Idempotent: a second download must not duplicate seeds.
        repo.downloadTemplates()
        assertEquals(5, (repo.observeSurveys().first() as Result.Success).value.size)
    }

    @Test fun saveUpsertsAndSortsNewestFirst() = runBlocking {
        val repo = InMemorySurveyRepository()
        repo.downloadTemplates()
        repo.saveSurvey(survey("sv-new", "2026-12-10T08:00:00Z"))
        var list = (repo.observeSurveys().first() as Result.Success).value
        assertEquals("sv-new", list.first().id)

        // Re-saving the same id replaces, never duplicates.
        repo.saveSurvey(survey("sv-new", "2026-12-10T09:00:00Z").copy(locationName = "Renamed"))
        list = (repo.observeSurveys().first() as Result.Success).value
        assertEquals(6, list.size)
        assertEquals("Renamed", list.first().locationName)
    }

    @Test fun deleteRemovesAndObserveByIdReturnsNull() = runBlocking {
        val repo = InMemorySurveyRepository()
        repo.downloadTemplates()
        assertEquals(
            "Canopy Density Transect 4A",
            ((repo.observeSurveyById("sv-104").first() as Result.Success).value)?.locationName,
        )
        repo.deleteSurvey("sv-104")
        assertNull((repo.observeSurveyById("sv-104").first() as Result.Success).value)
        // Deleting a missing id stays a success no-op.
        assertTrue(repo.deleteSurvey("sv-104") is Result.Success)
    }

    @Test fun syncLeavesDraftsUnsent() = runBlocking {
        val repo = InMemorySurveyRepository()
        repo.saveSurvey(survey("queued", "2026-12-10T08:00:00Z"))
        repo.saveSurvey(survey("draft", "2026-12-09T08:00:00Z").copy(syncStatus = SyncStatus.DRAFT))

        repo.syncAllPending()

        val statuses = (repo.observeSurveys().first() as Result.Success).value.associate { it.id to it.syncStatus }
        assertEquals(SyncStatus.SYNCED, statuses["queued"])
        assertEquals(SyncStatus.DRAFT, statuses["draft"])
    }

    @Test fun sessionAcceptsWellFormedAndRejectsMalformed() = runBlocking {
        val session = InMemorySession()
        assertFalse(session.observeSignedIn().first())
        assertTrue(session.signIn("not-an-email", "secret1") is Result.Failure)
        assertTrue(session.signIn("elena@example.com", "") is Result.Failure)
        assertFalse(session.observeSignedIn().first())
        assertTrue(session.signIn("elena@example.com", "secret1") is Result.Success)
        assertTrue(session.observeSignedIn().first())
    }
}
