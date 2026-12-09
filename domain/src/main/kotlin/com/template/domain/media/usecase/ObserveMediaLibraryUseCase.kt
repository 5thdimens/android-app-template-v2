package com.template.domain.media.usecase

import com.template.core.foundation.result.AppResult
import com.template.domain.media.model.MediaItem
import com.template.domain.media.port.MediaRepositoryPort
import kotlinx.coroutines.flow.Flow

/** Single source of truth for the media library grid (newest first). */
class ObserveMediaLibraryUseCase(
    private val mediaRepository: MediaRepositoryPort,
) {
    operator fun invoke(): Flow<AppResult<List<MediaItem>>> = mediaRepository.observeLibrary()
}
