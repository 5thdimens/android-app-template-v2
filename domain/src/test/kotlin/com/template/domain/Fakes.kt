package com.template.domain

import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.CameraState
import com.template.domain.camera.port.CameraPort
import com.template.domain.camera.port.CameraPreferencesPort
import com.template.domain.media.model.MediaItem
import com.template.domain.media.model.StoredFile
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.port.FileStorePort
import com.template.domain.media.port.MediaRepositoryPort
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.port.PermissionPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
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

class FakeNetworkPort(
    initial: com.template.domain.network.model.NetworkState =
        com.template.domain.network.model.NetworkState.OFFLINE,
) : com.template.domain.network.port.NetworkPort {
    private val _state = MutableStateFlow(initial)

    /** When set, [state] throws on collection (failure injection). */
    var stateThrowable: Throwable? = null

    var openSettingsCalls = 0

    override val state: Flow<com.template.domain.network.model.NetworkState>
        get() = stateThrowable?.let { flow { throw it } } ?: _state

    override suspend fun current(): com.template.domain.network.model.NetworkState = _state.value

    override fun openNetworkSettings() {
        openSettingsCalls++
    }

    fun set(state: com.template.domain.network.model.NetworkState) {
        _state.value = state
    }
}

open class FakeLocationPort : com.template.domain.location.port.LocationPort {

    var enabled = true

    var currentResult: AppResult<com.template.domain.location.model.LocationFix> = Result.Success(
        com.template.domain.location.model.LocationFix(
            latitude = 37.7749,
            longitude = -122.4194,
            accuracyMeters = 8f,
            capturedAtMillis = 1_700_000_000_000L,
            provider = "gps",
        ),
    )

    /** When set, [current] throws this instead of returning. */
    var currentThrowable: Throwable? = null

    /** When set, [updates] returns this flow instead of the default. */
    var updatesOverride: Flow<AppResult<com.template.domain.location.model.LocationFix>>? = null

    var lastRequest: com.template.domain.location.model.LocationRequest? = null
    var openSettingsCalls = 0

    override suspend fun isEnabled(): Boolean = enabled

    override suspend fun current(
        request: com.template.domain.location.model.LocationRequest,
    ): AppResult<com.template.domain.location.model.LocationFix> {
        lastRequest = request
        currentThrowable?.let { throw it }
        return currentResult
    }

    override fun updates(
        request: com.template.domain.location.model.LocationRequest,
    ): Flow<AppResult<com.template.domain.location.model.LocationFix>> {
        lastRequest = request
        return updatesOverride ?: flow { emit(currentResult) }
    }

    override suspend fun lastKnown(): AppResult<com.template.domain.location.model.LocationFix> =
        currentResult

    override fun openLocationSettings() {
        openSettingsCalls++
    }
}

class FakeCameraPort : CameraPort {
    private val _state = MutableStateFlow<CameraState>(CameraState.Unbound)
    override val state: Flow<CameraState> = _state

    var captureResult: AppResult<StoredFile> = Result.Success(
        StoredFile(ref = "private://media/1.jpg", mimeType = "image/jpeg", sizeBytes = 10),
    )
    var captureCalls = 0
    var updateCalls = 0
    var lastConfig: CameraConfig? = null

    /** When set, [updateConfig] returns this failure without binding. */
    var updateFailure: AppResult<Unit>? = null

    /** When set, [capture] throws this instead of returning. */
    var captureThrowable: Throwable? = null

    /** When set, [updateConfig] throws this instead of returning. */
    var updateThrowable: Throwable? = null

    override suspend fun updateConfig(config: CameraConfig): AppResult<Unit> {
        updateCalls++
        lastConfig = config
        updateThrowable?.let { throw it }
        updateFailure?.let { return it }
        _state.value = CameraState.Bound(config)
        return Result.Success(Unit)
    }

    override suspend fun capture(config: CameraConfig): AppResult<StoredFile> {
        captureCalls++
        lastConfig = config
        captureThrowable?.let { throw it }
        return captureResult
    }
}

class FakeCameraPreferencesPort : CameraPreferencesPort {
    private val _config = MutableStateFlow(CameraConfig())

    /** When set, [config] returns this flow instead (failure/hang injection). */
    var configFlowOverride: Flow<CameraConfig>? = null

    override val config: Flow<CameraConfig> get() = configFlowOverride ?: _config

    /** When set, [updateConfig] returns this failure instead of persisting. */
    var updateFailure: AppResult<Unit>? = null

    /** When true, [updateFailure] still persists first (late-commit simulation). */
    var persistBeforeFailure = false

    /** One-shot throw injected around the persist acknowledgement. */
    var updateThrowable: Throwable? = null
    var persistBeforeThrow = false

    override suspend fun updateConfig(config: CameraConfig): AppResult<Unit> {
        val throwable = updateThrowable
        updateThrowable = null
        if (persistBeforeThrow) _config.value = config
        throwable?.let { throw it }
        updateFailure?.let { failure ->
            if (persistBeforeFailure) _config.value = config
            return failure
        }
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

    override suspend fun saveSurveyImageStream(
        input: InputStream,
        mimeType: String?,
        maxBytes: Long,
    ): AppResult<StoredFile> = saveImageStream(input, mimeType, maxBytes)

    override suspend fun createTempFile(): AppResult<String> = Result.Success("private://tmp/capture.jpg")

    override suspend fun promoteTempFile(tempRef: String, mimeType: String): AppResult<StoredFile> =
        Result.Success(StoredFile(ref = "private://media/promoted.jpg", mimeType = mimeType, sizeBytes = 10))

    /** When set, [delete] records the attempt and then throws this. */
    var deleteThrowable: Throwable? = null

    override suspend fun delete(ref: String): AppResult<Unit> {
        deletedRefs += ref
        deleteThrowable?.let { throw it }
        return Result.Success(Unit)
    }

    override suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit> = Result.Success(Unit)

    // Remote blob APIs are unused by this fake's suites; fail loudly if hit.
    override suspend fun openReadStream(ref: String): AppResult<InputStream> =
        throw UnsupportedOperationException("openReadStream not in this fake")

    override suspend fun saveStreamToTemp(input: InputStream, maxBytes: Long): AppResult<StoredBlob> =
        throw UnsupportedOperationException("saveStreamToTemp not in this fake")

    var promoteBlobResult: AppResult<StoredBlob>? = null
    var promoteBlobCalls = 0

    override suspend fun promoteTempBlob(tempRef: String, mimeType: String): AppResult<StoredBlob> {
        promoteBlobCalls++
        promoteBlobResult?.let { return it }
        throw UnsupportedOperationException("promoteTempBlob not in this fake")
    }

    var listResult: AppResult<List<String>> = Result.Success(emptyList())

    override suspend fun listMediaRefs(): AppResult<List<String>> = listResult
}

class FakeMediaRepositoryPort : MediaRepositoryPort {
    private val _library = MutableStateFlow<AppResult<List<MediaItem>>>(Result.Success(emptyList()))
    override fun observeLibrary(): Flow<AppResult<List<MediaItem>>> = observeOverride ?: _library

    private fun publishLibrary() {
        _library.value = Result.Success(items.toList())
    }

    val items = mutableListOf<MediaItem>()
    var registerResult: AppResult<MediaItem>? = null
    var registerThrowable: Throwable? = null
    var importResult: AppResult<MediaItem>? = null
    var pruneCalls = 0
    var pruneResult: AppResult<Unit> = Result.Success(Unit)
    var importThrowable: Throwable? = null
    var deleteThrowable: Throwable? = null
    var pruneThrowable: Throwable? = null
    var lastPruneSacredId: String? = null

    /** When set, [observeLibrary] returns this flow instead of [_library]. */
    var observeOverride: Flow<AppResult<List<MediaItem>>>? = null

    /** When set, [observeById] throws this instead of emitting. */
    var observeByIdThrowable: Throwable? = null

    override fun observeById(id: String): Flow<AppResult<MediaItem?>> {
        observeByIdThrowable?.let { t -> return flow { throw t } }
        return observeLibrary().map { result ->
            when (result) {
                is Result.Success -> Result.Success(result.value.firstOrNull { it.id == id })
                is Result.Failure -> result
            }
        }
    }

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
        publishLibrary()
        return Result.Success(item)
    }

    override suspend fun importPicked(
        openStream: suspend () -> InputStream?,
        mimeType: String?,
    ): AppResult<MediaItem> {
        importThrowable?.let { throw it }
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
        publishLibrary()
        return Result.Success(item)
    }

    override suspend fun delete(id: String): AppResult<Unit> {
        deleteThrowable?.let { throw it }
        items.removeAll { it.id == id }
        publishLibrary()
        return Result.Success(Unit)
    }

    override suspend fun pruneLibrary(maxBytes: Long, maxCount: Int, sacredId: String?): AppResult<Unit> {
        pruneCalls++
        lastPruneSacredId = sacredId
        pruneThrowable?.let { throw it }
        return pruneResult
    }
}
