package com.template.domain

import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.CameraState
import com.template.domain.camera.port.CameraPort
import com.template.domain.camera.port.CameraPreferencesPort
import com.template.domain.media.model.MediaItem
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import com.template.domain.media.port.MediaRepositoryPort
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.port.PermissionPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.InputStream
import java.time.Instant

class FakePermissionPort(initial: PermissionState = PermissionState.NotDetermined) : PermissionPort {
    private val state = MutableStateFlow(initial)

    /** When set, [observe] returns this flow instead (failure injection). */
    var observeFlowOverride: Flow<PermissionState>? = null

    override suspend fun check(permission: AppPermission): PermissionState = state.value

    override fun observe(permission: AppPermission): Flow<PermissionState> =
        observeFlowOverride ?: state

    fun set(state: PermissionState) {
        this.state.value = state
    }
}

class FakeCameraPort : CameraPort {
    private val _state = MutableStateFlow<CameraState>(CameraState.Unbound)
    override val state: Flow<CameraState> = _state

    var captureResult: AppResult<StoredFile> = Result.Success(
        StoredFile(ref = "private://media/1.jpg", mimeType = "image/jpeg", sizeBytes = 10),
    )
    var captureCalls = 0
    var lastConfig: CameraConfig? = null
    var releaseCalls = 0

    override suspend fun updateConfig(config: CameraConfig): AppResult<Unit> {
        lastConfig = config
        _state.value = CameraState.Bound(config)
        return Result.Success(Unit)
    }

    override suspend fun capture(config: CameraConfig): AppResult<StoredFile> {
        captureCalls++
        lastConfig = config
        return captureResult
    }

    override suspend fun release() {
        releaseCalls++
        _state.value = CameraState.Unbound
    }
}

class FakeCameraPreferencesPort : CameraPreferencesPort {
    private val _config = MutableStateFlow(CameraConfig())
    override val config: Flow<CameraConfig> = _config

    /** When set, [updateConfig] returns this failure instead of persisting. */
    var updateFailure: AppResult<Unit>? = null

    override suspend fun updateConfig(config: CameraConfig): AppResult<Unit> {
        updateFailure?.let { return it }
        _config.value = config
        return Result.Success(Unit)
    }
}

class FakeFileStorePort : FileStorePort {
    val deletedRefs = mutableListOf<String>()

    override suspend fun saveImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> {
        input.readBytes()
        return Result.Success(
            StoredFile(ref = "private://media/imported.jpg", mimeType = mimeType ?: "image/jpeg", sizeBytes = 42),
        )
    }

    override suspend fun createTempFile(): AppResult<String> = Result.Success("private://tmp/capture.jpg")

    override suspend fun promoteTempFile(tempRef: String, mimeType: String): AppResult<StoredFile> =
        Result.Success(StoredFile(ref = "private://media/promoted.jpg", mimeType = mimeType, sizeBytes = 10))

    override suspend fun delete(ref: String): AppResult<Unit> {
        deletedRefs += ref
        return Result.Success(Unit)
    }

    override suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit> = Result.Success(Unit)

    override suspend fun listMediaRefs(): AppResult<List<String>> = Result.Success(emptyList())
}

class FakeMediaRepositoryPort : MediaRepositoryPort {
    private val _library = MutableStateFlow<AppResult<List<MediaItem>>>(Result.Success(emptyList()))
    override fun observeLibrary(): Flow<AppResult<List<MediaItem>>> = _library

    val items = mutableListOf<MediaItem>()
    var registerResult: AppResult<MediaItem>? = null
    var registerThrowable: Throwable? = null
    var importResult: AppResult<MediaItem>? = null
    var pruneCalls = 0

    override suspend fun getById(id: String): AppResult<MediaItem> =
        items.firstOrNull { it.id == id }?.let { Result.Success(it) }
            ?: Result.Failure(
                com.template.core.foundation.error.AppError.Business(
                    code = "ERR_MEDIA_NOT_FOUND",
                    message = "No media item $id",
                    userFacingKey = "media_error_not_found",
                ),
            )

    override suspend fun registerCaptured(stored: StoredFile): AppResult<MediaItem> {
        registerThrowable?.let { throw it }
        registerResult?.let { return it }
        val item = MediaItem(
            id = "id-${items.size + 1}",
            ref = stored.ref,
            mimeType = stored.mimeType,
            widthPx = stored.widthPx,
            heightPx = stored.heightPx,
            sizeBytes = stored.sizeBytes,
            createdAt = Instant.EPOCH,
            source = com.template.domain.media.model.MediaSource.CAMERA,
        )
        items += item
        return Result.Success(item)
    }

    override suspend fun importPicked(
        openStream: suspend () -> InputStream?,
        mimeType: String?,
    ): AppResult<MediaItem> {
        importResult?.let { return it }
        openStream()?.close()
        val item = MediaItem(
            id = "picked-${items.size + 1}",
            ref = "private://media/picked.jpg",
            mimeType = mimeType ?: "image/jpeg",
            sizeBytes = 42,
            createdAt = Instant.EPOCH,
            source = com.template.domain.media.model.MediaSource.PICKED,
        )
        items += item
        return Result.Success(item)
    }

    override suspend fun delete(id: String): AppResult<Unit> {
        items.removeAll { it.id == id }
        return Result.Success(Unit)
    }

    override suspend fun pruneLibrary(maxBytes: Long, maxCount: Int): AppResult<Unit> {
        pruneCalls++
        return Result.Success(Unit)
    }
}
