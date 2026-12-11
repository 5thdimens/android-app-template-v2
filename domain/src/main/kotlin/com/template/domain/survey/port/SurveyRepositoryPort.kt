package com.template.domain.survey.port

import com.template.core.foundation.result.AppResult
import com.template.domain.survey.model.Survey
import kotlinx.coroutines.flow.Flow

/**
 * FieldSync survey store (offline-first port).
 *
 * Implementations own the local source of truth: the list screen observes
 * [observeSurveys], the detail screen observes [observeSurveyById].
 * "Templates downloaded" gates the empty state: until the assigned survey
 * templates are fetched there is nothing to collect against.
 */
interface SurveyRepositoryPort {

    /** Newest-first stream of all surveys. */
    fun observeSurveys(): Flow<AppResult<List<Survey>>>

    /** Stream of one survey; `Success(null)` = does not exist (anymore). */
    fun observeSurveyById(id: String): Flow<AppResult<Survey?>>

    /** Whether assigned templates have been downloaded (list empty-state gate). */
    fun observeTemplatesDownloaded(): Flow<Boolean>

    /** Fetches templates and makes their seed records available. Idempotent. */
    suspend fun downloadTemplates(): AppResult<Unit>

    /** Inserts or replaces [survey] (create from the form, edit, draft). */
    suspend fun saveSurvey(survey: Survey): AppResult<Unit>

    /** Removes the survey with [id]. Missing ids are a no-op success. */
    suspend fun deleteSurvey(id: String): AppResult<Unit>

    /** Marks every not-yet-synced survey (PENDING/DRAFT) as SYNCED. */
    suspend fun syncAllPending(): AppResult<Unit>

    /** Drops all surveys and resets the templates gate (alerts-sheet reset). */
    suspend fun clearAllSurveys(): AppResult<Unit>
}
