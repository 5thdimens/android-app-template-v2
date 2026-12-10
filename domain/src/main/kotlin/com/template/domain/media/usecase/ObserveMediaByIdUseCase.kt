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
 * Reactive single-item counterpart of [ObserveMediaLibraryUseCase]: emits the
 * item, or `Success(null)` when it does not exist (deleted, or quarantined as
 * corrupt by the repository). A throwing implementation is contained:
 * collection failures surface as a [Result.Failure] emission the UI can retry;
 * cancellation and [Error]s always propagate.
 */
class ObserveMediaByIdUseCase(
    private val mediaRepository: MediaRepositoryPort,
) {
    // Construction inside flow{}: a synchronously-throwing port impl is
    // contained by the catch just like a mid-collection failure.
    operator fun invoke(id: String): Flow<AppResult<MediaItem?>> =
        flow { emitAll(mediaRepository.observeById(id)) }.catch { t ->
            if (t is CancellationException || t is Error) throw t
            emit(
                Result.Failure(
                    AppError.System(
                        code = "ERR_MEDIA_OBSERVE_FAILED",
                        message = "Media item observation failed",
                        subsystem = AppError.Subsystem.MEDIA,
                        cause = t,
                    ),
                ),
            )
        }
}
