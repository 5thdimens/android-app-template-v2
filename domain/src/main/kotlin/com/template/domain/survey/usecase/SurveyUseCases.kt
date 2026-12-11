package com.template.domain.survey.usecase

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import com.template.domain.survey.model.Survey
import com.template.domain.survey.port.SessionPort
import com.template.domain.survey.port.SurveyRepositoryPort
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * Survey/session use cases (blueprint §3.1): the feature layer talks only
 * to these. Observation use cases contain throwing implementations the
 * same way as the media slice (failures surface as [Result.Failure]
 * emissions the UI can retry; cancellation always propagates).
 */

class ObserveSurveysUseCase(
    private val repository: SurveyRepositoryPort,
) {
    operator fun invoke(): Flow<AppResult<List<Survey>>> =
        flow { emitAll(repository.observeSurveys()) }.catch { t ->
            if (t is CancellationException || t is Error) throw t
            emit(
                Result.Failure(
                    AppError.System(
                        code = "ERR_SURVEY_OBSERVE_FAILED",
                        message = "Survey list observation failed",
                        subsystem = AppError.Subsystem.UNKNOWN,
                    ),
                ),
            )
        }
}

class ObserveSurveyByIdUseCase(
    private val repository: SurveyRepositoryPort,
) {
    operator fun invoke(id: String): Flow<AppResult<Survey?>> =
        flow { emitAll(repository.observeSurveyById(id)) }.catch { t ->
            if (t is CancellationException || t is Error) throw t
            emit(
                Result.Failure(
                    AppError.System(
                        code = "ERR_SURVEY_OBSERVE_FAILED",
                        message = "Survey observation failed",
                        subsystem = AppError.Subsystem.UNKNOWN,
                    ),
                ),
            )
        }
}

class SaveSurveyUseCase(
    private val repository: SurveyRepositoryPort,
) {
    suspend operator fun invoke(survey: Survey): AppResult<Unit> =
        repository.saveSurvey(survey)
}

class DeleteSurveyUseCase(
    private val repository: SurveyRepositoryPort,
) {
    suspend operator fun invoke(id: String): AppResult<Unit> =
        repository.deleteSurvey(id)
}

class DownloadTemplatesUseCase(
    private val repository: SurveyRepositoryPort,
) {
    suspend operator fun invoke(): AppResult<Unit> =
        repository.downloadTemplates()
}

class ObserveTemplatesDownloadedUseCase(
    private val repository: SurveyRepositoryPort,
) {
    operator fun invoke(): Flow<Boolean> = repository.observeTemplatesDownloaded()
}

class ObserveSessionUseCase(
    private val session: SessionPort,
) {
    operator fun invoke(): Flow<Boolean> = session.observeSignedIn()
}

class SignInUseCase(
    private val session: SessionPort,
) {
    suspend operator fun invoke(email: String, password: String): AppResult<Unit> =
        session.signIn(email, password)
}

class ObserveSessionEmailUseCase(
    private val session: SessionPort,
) {
    operator fun invoke(): Flow<String> = session.observeEmail()
}

class SignOutUseCase(
    private val session: SessionPort,
) {
    suspend operator fun invoke(): AppResult<Unit> = session.signOut()
}

class SyncAllPendingUseCase(
    private val repository: SurveyRepositoryPort,
) {
    suspend operator fun invoke(): AppResult<Unit> = repository.syncAllPending()
}

class ClearAllSurveysUseCase(
    private val repository: SurveyRepositoryPort,
) {
    suspend operator fun invoke(): AppResult<Unit> = repository.clearAllSurveys()
}

/**
 * Imports a picked/captured survey photo into private internal storage
 * (`FileStorePort.saveSurveyImageStream`). The caller owns [InputStream]
 * passed to [invoke] and must close it; bytes are validated as an image
 * and capped by the file store. Failures are contained as typed
 * [Result.Failure]s (messages stay PII-free); cancellation propagates.
 * On success the returned [StoredFile.ref] is what the form keeps and
 * persists on the survey — picker Uris are never retained.
 */
class ImportSurveyPhotoUseCase(
    private val fileStore: FileStorePort,
) {
    suspend operator fun invoke(input: InputStream, mimeType: String?): AppResult<StoredFile> {
        try {
            return fileStore.saveSurveyImageStream(input, mimeType)
        } catch (t: CancellationException) {
            throw t
        } catch (t: Error) {
            throw t
        } catch (t: Exception) {
            return Result.Failure(
                AppError.System(
                    code = "ERR_SURVEY_PHOTO_IMPORT_FAILED",
                    message = "Survey photo import failed",
                    subsystem = AppError.Subsystem.UNKNOWN,
                ),
            )
        }
    }
}

/** Deletes a previously imported survey photo (idempotent at the store). */
class DeleteSurveyPhotoUseCase(
    private val fileStore: FileStorePort,
) {
    suspend operator fun invoke(ref: String): AppResult<Unit> {
        if (ref.isBlank()) return Result.Success(Unit)
        try {
            return fileStore.delete(ref)
        } catch (t: CancellationException) {
            throw t
        } catch (t: Error) {
            throw t
        } catch (t: Exception) {
            return Result.Failure(
                AppError.System(
                    code = "ERR_SURVEY_PHOTO_DELETE_FAILED",
                    message = "Survey photo delete failed",
                    subsystem = AppError.Subsystem.UNKNOWN,
                ),
            )
        }
    }
}
