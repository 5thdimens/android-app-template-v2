package com.template.domain.media.usecase

import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.media.model.MediaItem
import com.template.domain.media.port.MediaRepositoryPort
import java.io.InputStream

/**
 * Imports an image chosen in the system Photo Picker.
 *
 * The picker grant is short-lived: [openStream] must be invoked (by the
 * repository implementation, promptly) while the grant is valid. Bytes are
 * copied into private app storage — the original stays in the user's gallery
 * and is never modified or referenced afterwards.
 */
class ImportPickedImageUseCase(
    private val mediaRepository: MediaRepositoryPort,
) {
    suspend operator fun invoke(
        openStream: suspend () -> InputStream?,
        mimeType: String?,
    ): AppResult<MediaItem> {
        if (mimeType != null && !mimeType.startsWith("image/")) {
            return Result.Failure(
                AppError.Business(
                    code = "ERR_MEDIA_UNSUPPORTED_TYPE",
                    message = "Picked item is not an image",
                    userFacingKey = "media_error_unsupported_type",
                    recoverable = true,
                ),
            )
        }

        val imported = mediaRepository.importPicked(openStream, mimeType)
        if (imported is Result.Success) {
            mediaRepository.pruneLibrary(
                maxBytes = MediaRepositoryPort.DEFAULT_MAX_LIBRARY_BYTES,
                maxCount = MediaRepositoryPort.DEFAULT_MAX_LIBRARY_COUNT,
            )
        }
        return imported
    }
}
