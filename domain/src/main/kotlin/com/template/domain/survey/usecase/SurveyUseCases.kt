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
 * to these. Every use case contains a throwing port implementation the
 * same way as the media slice: suspending failures surface as typed
 * [Result.Failure]s, observation failures as a [Result.Failure] emission
 * (or the safe default for the plain Boolean/String chrome flows);
 * cancellation and [Error]s always propagate.
 */

private suspend fun <T> guardRun(
    code: String,
    message: String,
    block: suspend () -> AppResult<T>,
): AppResult<T> = try {
    block()
} catch (t: CancellationException) {
    throw t
} catch (t: Error) {
    throw t
} catch (t: Exception) {
    Result.Failure(
        AppError.System(code = code, message = message, subsystem = AppError.Subsystem.UNKNOWN, cause = t),
    )
}

/** Degrades a throwing plain-value flow to [default] (signed-out / not-downloaded chrome). */
private fun <T> Flow<T>.guarded(default: T): Flow<T> = flow {
    emitAll(
        this@guarded.catch { t ->
            if (t is CancellationException || t is Error) throw t
            emit(default)
        },
    )
}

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
                        cause = t,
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
                        cause = t,
                    ),
                ),
            )
        }
}

class SaveSurveyUseCase(
    private val repository: SurveyRepositoryPort,
) {
    suspend operator fun invoke(survey: Survey): AppResult<Unit> =
        guardRun("ERR_SURVEY_SAVE_FAILED", "Survey could not be saved") { repository.saveSurvey(survey) }
}

class DeleteSurveyUseCase(
    private val repository: SurveyRepositoryPort,
) {
    suspend operator fun invoke(id: String): AppResult<Unit> =
        guardRun("ERR_SURVEY_DELETE_FAILED", "Survey could not be deleted") { repository.deleteSurvey(id) }
}

class DownloadTemplatesUseCase(
    private val repository: SurveyRepositoryPort,
) {
    suspend operator fun invoke(): AppResult<Unit> =
        guardRun("ERR_SURVEY_TEMPLATES_DOWNLOAD_FAILED", "Templates could not be downloaded") {
            repository.downloadTemplates()
        }
}

class ObserveTemplatesDownloadedUseCase(
    private val repository: SurveyRepositoryPort,
) {
    operator fun invoke(): Flow<Boolean> =
        flow { emitAll(repository.observeTemplatesDownloaded()) }.guarded(default = false)
}

class ObserveSessionUseCase(
    private val session: SessionPort,
) {
    operator fun invoke(): Flow<Boolean> =
        flow { emitAll(session.observeSignedIn()) }.guarded(default = false)
}

class SignInUseCase(
    private val session: SessionPort,
) {
    suspend operator fun invoke(email: String, password: String): AppResult<Unit> =
        guardRun("ERR_SESSION_SIGN_IN_FAILED", "Sign-in failed") { session.signIn(email, password) }
}

class ObserveSessionEmailUseCase(
    private val session: SessionPort,
) {
    operator fun invoke(): Flow<String> =
        flow { emitAll(session.observeEmail()) }.guarded(default = "")
}

class SignOutUseCase(
    private val session: SessionPort,
) {
    suspend operator fun invoke(): AppResult<Unit> =
        guardRun("ERR_SESSION_SIGN_OUT_FAILED", "Sign-out failed") { session.signOut() }
}

class SyncAllPendingUseCase(
    private val repository: SurveyRepositoryPort,
) {
    suspend operator fun invoke(): AppResult<Unit> =
        guardRun("ERR_SURVEY_SYNC_FAILED", "Pending surveys could not be synced") {
            repository.syncAllPending()
        }
}

class ClearAllSurveysUseCase(
    private val repository: SurveyRepositoryPort,
) {
    suspend operator fun invoke(): AppResult<Unit> =
        guardRun("ERR_SURVEY_CLEAR_FAILED", "Surveys could not be cleared") {
            repository.clearAllSurveys()
        }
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
    suspend operator fun invoke(input: InputStream, mimeType: String?): AppResult<StoredFile> =
        guardRun("ERR_SURVEY_PHOTO_IMPORT_FAILED", "Survey photo import failed") {
            fileStore.saveSurveyImageStream(input, mimeType)
        }
}

/** Deletes a previously imported survey photo (idempotent at the store). */
class DeleteSurveyPhotoUseCase(
    private val fileStore: FileStorePort,
) {
    suspend operator fun invoke(ref: String): AppResult<Unit> {
        if (ref.isBlank()) return Result.Success(Unit)
        return guardRun("ERR_SURVEY_PHOTO_DELETE_FAILED", "Survey photo delete failed") {
            fileStore.delete(ref)
        }
    }
}
