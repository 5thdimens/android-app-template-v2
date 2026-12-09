package com.template.domain.media.usecase

import com.template.core.foundation.result.AppResult
import com.template.domain.media.port.MediaRepositoryPort

/** Deletes a library item: metadata row and its private file. */
class DeleteMediaUseCase(
    private val mediaRepository: MediaRepositoryPort,
) {
    suspend operator fun invoke(id: String): AppResult<Unit> = mediaRepository.delete(id)
}
