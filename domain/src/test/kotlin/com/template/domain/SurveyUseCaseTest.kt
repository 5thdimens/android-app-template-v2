package com.template.domain

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.location.model.LocationFix
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.model.StoredFile
import com.template.domain.survey.model.Survey
import com.template.domain.survey.model.SurveyCategory
import com.template.domain.survey.model.SyncStatus
import com.template.domain.survey.port.SessionPort
import com.template.domain.survey.port.SurveyRepositoryPort
import com.template.domain.survey.usecase.ClearAllSurveysUseCase
import com.template.domain.survey.usecase.DeleteSurveyUseCase
import com.template.domain.survey.usecase.DownloadTemplatesUseCase
import com.template.domain.survey.usecase.ObserveSessionEmailUseCase
import com.template.domain.survey.usecase.ObserveSessionUseCase
import com.template.domain.survey.usecase.ObserveTemplatesDownloadedUseCase
import com.template.domain.survey.usecase.SaveSurveyUseCase
import com.template.domain.survey.usecase.SignInUseCase
import com.template.domain.survey.usecase.SignOutUseCase
import com.template.domain.survey.usecase.SyncAllPendingUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant

class SurveyUseCaseTest {

    private open class ThrowingSurveyRepo : SurveyRepositoryPort {
        override fun observeSurveys(): Flow<AppResult<List<Survey>>> =
            flow { throw IllegalStateException("db died") }

        override fun observeSurveyById(id: String): Flow<AppResult<Survey?>> =
            flow { throw IllegalStateException("db died") }

        override fun observeTemplatesDownloaded(): Flow<Boolean> =
            flow { throw IllegalStateException("db died") }

        override suspend fun downloadTemplates(): AppResult<Unit> =
            throw IllegalStateException("io died")

        override suspend fun saveSurvey(survey: Survey): AppResult<Unit> =
            throw IllegalStateException("db died")

        override suspend fun deleteSurvey(id: String): AppResult<Unit> =
            throw IllegalStateException("db died")

        override suspend fun syncAllPending(): AppResult<Unit> =
            throw IllegalStateException("io died")

        override suspend fun clearAllSurveys(): AppResult<Unit> =
            throw IllegalStateException("db died")
    }

    private class ThrowingSession : SessionPort {
        override fun observeSignedIn(): Flow<Boolean> =
            flow { throw IllegalStateException("prefs died") }

        override fun observeEmail(): Flow<String> =
            flow { throw IllegalStateException("prefs died") }

        override suspend fun signIn(email: String, password: String): AppResult<Unit> =
            throw IllegalStateException("prefs died")

        override suspend fun signOut(): AppResult<Unit> =
            throw IllegalStateException("prefs died")
    }

    private fun survey() = Survey(
        id = "s1",
        locationName = "North Ridge",
        category = SurveyCategory.FLORA,
        sector = "Grid Sector 4, Phase 2",
        collectedAt = Instant.EPOCH,
        syncStatus = SyncStatus.DRAFT,
        metricSummary = "3.4ha",
    )

    @Test
    fun survey_rejectsNonFiniteElevationAndDbh() {
        survey()
        expectInvalid("NaN elevation") {
            survey().copy(elevationM = Double.NaN)
        }
        expectInvalid("infinite elevation") {
            survey().copy(elevationM = Double.POSITIVE_INFINITY)
        }
        expectInvalid("NaN dbh") {
            survey().copy(dbhCm = Double.NaN)
        }
        expectInvalid("negative dbh") {
            survey().copy(dbhCm = -1.0)
        }
        // Negative elevation is legitimate (below sea level).
        survey().copy(elevationM = -400.0)
    }

    @Test
    fun survey_rejectsPaddedRequiredTextAndPhotoRef() {
        // Model doc: required text is non-blank AND unpadded (quarantine
        // corrupt rows); photoRef is a store ref like MediaItem.ref.
        expectInvalid("padded sector") { survey().copy(sector = " Grid Sector 4, Phase 2") }
        expectInvalid("padded metricSummary") { survey().copy(metricSummary = "3.4ha ") }
        expectInvalid("padded photoRef") { survey().copy(photoRef = " files/media/x.jpg") }
        expectInvalid("blank observation") { survey().copy(observations = listOf("ok", " ")) }
        expectInvalid("padded observation") { survey().copy(observations = listOf(" ok")) }
        // Unpadded values (and empty observations) stay valid.
        survey().copy(photoRef = "files/media/x.jpg", observations = listOf("ok"))
        survey().copy(observations = emptyList())
    }

    @Test
    fun mimeSubtype_mustContainAlphanumeric() {
        StoredFile(ref = "x", mimeType = "image/jpeg", sizeBytes = 1)
        StoredBlob(ref = "x", mimeType = "application/pdf", sizeBytes = 1)
        expectInvalid("image dot subtype") {
            StoredFile(ref = "x", mimeType = "image/.", sizeBytes = 1)
        }
        expectInvalid("image punctuation subtype") {
            StoredFile(ref = "x", mimeType = "image/-+", sizeBytes = 1)
        }
        expectInvalid("blob dot subtype") {
            StoredBlob(ref = "x", mimeType = "text/.", sizeBytes = 1)
        }
        expectInvalid("blob punctuation type") {
            StoredBlob(ref = "x", mimeType = "-./pdf", sizeBytes = 1)
        }
    }

    @Test
    fun throwingRepo_suspendUseCases_containAsTypedFailures() = runTest {
        val repo = ThrowingSurveyRepo()
        val results = listOf(
            SaveSurveyUseCase(repo)(survey()),
            DeleteSurveyUseCase(repo)("s1"),
            DownloadTemplatesUseCase(repo)(),
            SyncAllPendingUseCase(repo)(),
            ClearAllSurveysUseCase(repo)(),
        )
        results.forEach { result ->
            assertTrue(result is Result.Failure)
            val error = (result as Result.Failure).error
            assertTrue(error is AppError.System)
            assertTrue(error.code.startsWith("ERR_SURVEY_"))
            assertTrue(error.cause is IllegalStateException)
        }
        // Cancellation still propagates (never contained as a Failure).
        val cancellingRepo = object : ThrowingSurveyRepo() {
            override suspend fun saveSurvey(survey: Survey): AppResult<Unit> =
                throw CancellationException("cancelled")
        }
        try {
            SaveSurveyUseCase(cancellingRepo)(survey())
            fail("expected CancellationException")
        } catch (expected: CancellationException) {
            // expected
        }
    }

    @Test
    fun throwingSession_suspendUseCases_containAsTypedFailures() = runTest {
        val session = ThrowingSession()
        assertEquals(
            "ERR_SESSION_SIGN_IN_FAILED",
            (SignInUseCase(session)("a@b.c", "pw") as Result.Failure).error.code,
        )
        assertEquals(
            "ERR_SESSION_SIGN_OUT_FAILED",
            (SignOutUseCase(session)() as Result.Failure).error.code,
        )
    }

    @Test
    fun throwingPorts_observeUseCases_degradeToDefaults() = runTest {
        val repo = ThrowingSurveyRepo()
        val session = ThrowingSession()
        assertFalse(ObserveTemplatesDownloadedUseCase(repo)().first())
        assertFalse(ObserveSessionUseCase(session)().first())
        assertEquals("", ObserveSessionEmailUseCase(session)().first())
    }

    private fun expectInvalid(label: String, block: () -> Unit) {
        try {
            block()
            fail("expected IllegalArgumentException for $label")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
    }
}
