package com.template.domain.media.usecase

import com.template.core.foundation.error.AppError
import com.template.core.foundation.error.typeDisplayName
import com.template.core.foundation.log.Logger
import com.template.core.foundation.log.NoOpLogger
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.media.model.MediaItem
import com.template.domain.media.model.isWellFormedImageMime
import com.template.domain.media.port.MediaRepositoryPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import java.io.InputStream

/**
 * Imports an image chosen in the system Photo Picker.
 *
 * The picker grant is short-lived: [openStream] must be invoked (by the
 * repository implementation, promptly) while the grant is valid. Bytes are
 * copied into private app storage — the original stays in the user's gallery
 * and is never modified or referenced afterwards.
 *
 * Port throwables are contained: [CancellationException] and [Error]s
 * propagate (kernel contract); other [Exception]s become a typed
 * [AppResult.Failure]. A failed prune never
 * fails a successful import (logged instead), and the just-imported item is
 * sacred during pruning.
 */
class ImportPickedImageUseCase(
    private val mediaRepository: MediaRepositoryPort,
    private val logger: Logger = NoOpLogger,
) {
    suspend operator fun invoke(
        openStream: suspend () -> InputStream?,
        mimeType: String?,
    ): AppResult<MediaItem> {
        if (mimeType != null && !mimeType.isWellFormedImageMime()) {
            return Result.Failure(
                AppError.Business(
                    code = "ERR_MEDIA_UNSUPPORTED_TYPE",
                    message = "Picked item is not an image",
                    userFacingKey = "media_error_unsupported_type",
                    recoverable = true,
                ),
            )
        }

        val imported = try {
            mediaRepository.importPicked(openStream, mimeType)
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            return Result.Failure(
                AppError.System(
                    code = "ERR_MEDIA_IMPORT_FAILED",
                    message = "Picked image could not be imported",
                    subsystem = AppError.Subsystem.MEDIA,
                    cause = t,
                ),
            )
        }

        if (imported is Result.Success) {
            try {
                val pruned = mediaRepository.pruneLibrary(
                    maxBytes = MediaRepositoryPort.DEFAULT_MAX_LIBRARY_BYTES,
                    maxCount = MediaRepositoryPort.DEFAULT_MAX_LIBRARY_COUNT,
                    sacredId = imported.value.id,
                )
                if (pruned is Result.Failure) {
                    // The image is imported; a failed prune only delays cap
                    // enforcement to the next capture/import. Log, never fail here.
                    logger.warn(TAG, "Prune after import failed: ${pruned.error.code}")
                }
            } catch (t: CancellationException) {
                // Real caller cancellation wins; a spurious port CE while
                // our job is still ACTIVE must not discard an import that
                // already committed (KDoc: a failed prune never fails it).
                if (!currentCoroutineContext().isActive) throw t
                logger.warn(TAG, "Prune after import cancelled unexpectedly: ${t.typeDisplayName()}")
            } catch (t: Exception) {
                logger.warn(TAG, "Prune after import threw: ${t.typeDisplayName()}")
            }
        }
        return imported
    }

    private companion object {
        const val TAG = "ImportPickedImageUseCase"
    }
}
