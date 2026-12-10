package com.template.domain.media.usecase

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.media.model.MediaItem
import com.template.domain.media.port.MediaRepositoryPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * Single source of truth for the media library grid (newest first).
 * A throwing implementation is contained: collection failures surface as a
 * [Result.Failure] emission (which the UI can retry) instead of escaping
 * into the collecting coroutine. Cancellation always propagates.
 */
class ObserveMediaLibraryUseCase(
    private val mediaRepository: MediaRepositoryPort,
) {
    // Construction inside flow{}: a synchronously-throwing port impl is
    // contained by the catch just like a mid-collection failure.
    operator fun invoke(): Flow<AppResult<List<MediaItem>>> =
        flow { emitAll(mediaRepository.observeLibrary()) }.catch { t ->
            if (t is CancellationException || t is Error) throw t
            emit(
                Result.Failure(
                    AppError.System(
                        code = "ERR_MEDIA_OBSERVE_FAILED",
                        message = "Media library observation failed",
                        subsystem = AppError.Subsystem.MEDIA,
                        cause = t,
                    ),
                ),
            )
        }
}
