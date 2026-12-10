package com.template.domain.media.usecase

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.media.port.MediaRepositoryPort
import kotlinx.coroutines.CancellationException

/**
 * Deletes a library item: metadata row and its private file.
 * Port [Exception]s are contained as typed failures; only
 * [CancellationException] (and [Error]s) propagate. Returned failures pass through
 * unchanged (code/user-facing key preserved).
 */
class DeleteMediaUseCase(
    private val mediaRepository: MediaRepositoryPort,
) {
    suspend operator fun invoke(id: String): AppResult<Unit> = try {
        mediaRepository.delete(id)
    } catch (t: CancellationException) {
        throw t
    } catch (t: Exception) {
        Result.Failure(
            AppError.System(
                code = "ERR_MEDIA_DELETE_FAILED",
                message = "Media item could not be deleted",
                subsystem = AppError.Subsystem.MEDIA,
                cause = t,
            ),
        )
    }
}
