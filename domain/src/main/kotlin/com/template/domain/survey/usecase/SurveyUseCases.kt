package com.template.domain.survey.usecase

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.survey.model.Survey
import com.template.domain.survey.port.SessionPort
import com.template.domain.survey.port.SurveyRepositoryPort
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
