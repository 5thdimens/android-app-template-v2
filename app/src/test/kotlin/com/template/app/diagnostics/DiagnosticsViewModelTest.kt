package com.template.app.diagnostics

import com.template.app.R
import com.template.core.foundation.clipboard.ClipboardPort
import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.notifications.DefaultNotificationCenter
import com.template.core.notifications.DialogActionRole
import com.template.core.notifications.UiText
import com.template.core.telemetry.InMemoryLogSink
import com.template.core.telemetry.LogEntry
import com.template.core.telemetry.LogLevel
import com.template.domain.media.model.MediaItem
import com.template.domain.media.model.MediaSource
import com.template.domain.media.model.StoredBlob
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.FileStorePort
import com.template.domain.media.port.MediaRepositoryPort
import com.template.domain.media.usecase.ObserveMediaLibraryUseCase
import com.template.domain.network.model.NetworkState
import com.template.domain.network.model.NetworkTransport
import com.template.domain.network.port.NetworkPort
import com.template.domain.network.usecase.ObserveNetworkUseCase
import com.template.domain.remote.model.RemoteFileInfo
import com.template.domain.remote.port.RemoteFilePort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.InputStream
import java.time.Instant

private class FakeNetworkPort(var currentState: NetworkState) : NetworkPort {
    override val state: Flow<NetworkState> = MutableStateFlow(currentState)
    override suspend fun current(): NetworkState = currentState
    override fun openNetworkSettings() = Unit
}

private class FakeMediaRepo(private val items: List<MediaItem>) : MediaRepositoryPort {
    override fun observeLibrary(): Flow<AppResult<List<MediaItem>>> =
        flowOf(Result.Success(items))
    override fun observeById(id: String): Flow<AppResult<MediaItem?>> =
        flowOf(Result.Success(items.firstOrNull { it.id == id }))
    override suspend fun getById(id: String): AppResult<MediaItem> =
        Result.Failure(AppError.System("TEST", "noop", AppError.Subsystem.MEDIA))
    override suspend fun registerCaptured(stored: StoredFile): AppResult<MediaItem> =
        Result.Failure(AppError.System("TEST", "noop", AppError.Subsystem.MEDIA))
    override suspend fun importPicked(
        openStream: suspend () -> InputStream?,
        mimeType: String?,
    ): AppResult<MediaItem> = Result.Failure(AppError.System("TEST", "noop", AppError.Subsystem.MEDIA))
    override suspend fun delete(id: String): AppResult<Unit> = Result.Success(Unit)
    override suspend fun pruneLibrary(maxBytes: Long, maxCount: Int, sacredId: String?): AppResult<Unit> =
        Result.Success(Unit)
}

private class FakeRemoteFiles : RemoteFilePort {
    var uploadCalls = 0
    var downloadCalls = 0
    var deletedTempRefs = mutableListOf<String>()
    override suspend fun upload(
        ref: String,
        mimeType: String,
        sizeBytes: Long,
        fields: Map<String, String>,
        onProgress: (Long, Long) -> Unit,
    ): AppResult<RemoteFileInfo> {
        uploadCalls++
        onProgress(sizeBytes, sizeBytes)
        return Result.Success(
            RemoteFileInfo(
                id = "file-1",
                name = "photo.png",
                sizeBytes = sizeBytes,
                mimeType = mimeType,
                downloadUrl = "https://backend.test/files/file-1",
            ),
        )
    }
    override suspend fun download(
        url: String,
        maxBytes: Long,
        onProgress: (Long, Long?) -> Unit,
    ): AppResult<StoredBlob> {
        downloadCalls++
        onProgress(12, 12)
        return Result.Success(
            StoredBlob(
                ref = "/tmp/downloaded.bin",
                mimeType = "image/png",
                sizeBytes = 12,
                sha256 = "a".repeat(64),
            ),
        )
    }
}

private class RecordingFileStore : FileStorePort {
    val deleted = mutableListOf<String>()
    override suspend fun saveImageStream(input: InputStream, mimeType: String?, maxBytes: Long): AppResult<StoredFile> =
        Result.Failure(AppError.System("TEST", "noop", AppError.Subsystem.FILES))
    override suspend fun saveSurveyImageStream(input: InputStream, mimeType: String?, maxBytes: Long): AppResult<StoredFile> =
        saveImageStream(input, mimeType, maxBytes)
    override suspend fun createTempFile(): AppResult<String> =
        Result.Failure(AppError.System("TEST", "noop", AppError.Subsystem.FILES))
    override suspend fun promoteTempFile(tempRef: String, mimeType: String): AppResult<StoredFile> =
        Result.Failure(AppError.System("TEST", "noop", AppError.Subsystem.FILES))
    override suspend fun openReadStream(ref: String): AppResult<InputStream> =
        Result.Failure(AppError.System("TEST", "noop", AppError.Subsystem.FILES))
    override suspend fun saveStreamToTemp(input: InputStream, maxBytes: Long): AppResult<StoredBlob> =
        Result.Failure(AppError.System("TEST", "noop", AppError.Subsystem.FILES))
    override suspend fun promoteTempBlob(tempRef: String, mimeType: String): AppResult<StoredBlob> =
        Result.Failure(AppError.System("TEST", "noop", AppError.Subsystem.FILES))
    override suspend fun delete(ref: String): AppResult<Unit> {
        deleted += ref
        return Result.Success(Unit)
    }
    override suspend fun cleanupTempFiles(olderThan: Instant): AppResult<Unit> = Result.Success(Unit)
    override suspend fun listMediaRefs(): AppResult<List<String>> = Result.Success(emptyList())
}

private class RecordingClipboard : ClipboardPort {
    var copied: String? = null
    override fun copyText(text: String, label: String?): Boolean {
        copied = text
        return true
    }
    override fun getText(): String? = copied
    override fun hasText(): Boolean = copied != null
    override fun clear() { copied = null }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val photo = MediaItem(
        id = "m-1",
        ref = "/files/media/photo.png",
        mimeType = "image/png",
        sizeBytes = 123,
        createdAt = Instant.parse("2026-12-09T14:22:00Z"),
        source = MediaSource.PICKED,
    )

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun vm(
        network: NetworkState,
        remote: FakeRemoteFiles = FakeRemoteFiles(),
        fileStore: RecordingFileStore = RecordingFileStore(),
        sink: InMemoryLogSink = InMemoryLogSink(),
        clipboard: RecordingClipboard = RecordingClipboard(),
        center: DefaultNotificationCenter = DefaultNotificationCenter(),
    ) = DiagnosticsViewModel(
        observeNetwork = ObserveNetworkUseCase(FakeNetworkPort(network)),
        observeMediaLibrary = ObserveMediaLibraryUseCase(FakeMediaRepo(listOf(photo))),
        remoteFiles = remote,
        fileStore = fileStore,
        memorySink = sink,
        clipboard = clipboard,
        notifier = center,
    )

    private fun online(metered: Boolean = false) = NetworkState(
        isConnected = true,
        hasInternet = true,
        isMetered = metered,
        transport = if (metered) NetworkTransport.CELLULAR else NetworkTransport.WIFI,
    )

    @Test
    fun offline_blocksUploadAndDownload() = runTest {
        val remote = FakeRemoteFiles()
        val center = DefaultNotificationCenter()
        val viewModel = vm(NetworkState.OFFLINE, remote = remote, center = center)
        viewModel.onUploadLatestPhoto()
        assertEquals(0, remote.uploadCalls)
        assertEquals(
            UiText.Res(R.string.diagnostics_remote_error_offline),
            center.snackbars.value.single().message,
        )
        viewModel.onDownloadUploadedCopy()
        assertEquals(0, remote.downloadCalls)
    }

    @Test
    fun meteredUpload_cancelledOrConfirmed() = runTest {
        val remote = FakeRemoteFiles()
        val center = DefaultNotificationCenter()
        val viewModel = vm(online(metered = true), remote = remote, center = center)
        viewModel.onUploadLatestPhoto()
        assertEquals(0, remote.uploadCalls)
        val dialog = center.dialogs.value.single()
        assertEquals(UiText.Res(R.string.diagnostics_metered_title), dialog.title)
        center.dismissCurrentDialog()
        assertEquals(0, remote.uploadCalls)

        viewModel.onUploadLatestPhoto()
        val next = center.dialogs.value.single()
        center.completeDialog(
            next.id,
            next.actions.first { it.role == DialogActionRole.CONFIRM }.id,
        )
        assertEquals(1, remote.uploadCalls)
        assertEquals("file-1", viewModel.state.value.uploaded?.id)
        assertEquals(1f, viewModel.state.value.uploadProgress)
    }

    @Test
    fun download_verifiesAndDeletesTempCopy() = runTest {
        val remote = FakeRemoteFiles()
        val fileStore = RecordingFileStore()
        val viewModel = vm(online(), remote = remote, fileStore = fileStore)
        viewModel.onUploadLatestPhoto()
        viewModel.onDownloadUploadedCopy()
        assertEquals(1, remote.downloadCalls)
        assertEquals(listOf("/tmp/downloaded.bin"), fileStore.deleted)
        val summary = viewModel.state.value.downloadSummary
        assertEquals(12L, summary?.sizeBytes)
        assertEquals("a".repeat(64), summary?.sha256)
        assertFalse(viewModel.state.value.isDownloading)
    }

    @Test
    fun logs_copyClear_andEmptyGuard() = runTest {
        val sink = InMemoryLogSink()
        sink.emit(LogEntry(1_700_000_000_000L, LogLevel.WARN, "T", "scrubbed ***"))
        val clipboard = RecordingClipboard()
        val center = DefaultNotificationCenter()
        val viewModel = vm(online(), sink = sink, clipboard = clipboard, center = center)
        assertEquals(1, viewModel.state.value.logs.size)
        viewModel.onCopyLogs()
        assertTrue(clipboard.copied!!.contains("scrubbed ***"))
        assertEquals(UiText.Res(R.string.diagnostics_logs_copied), center.snackbars.value.last().message)

        viewModel.onClearLogs()
        assertTrue(viewModel.state.value.logs.isEmpty())
        clipboard.copied = null
        viewModel.onCopyLogs()
        assertNull(clipboard.copied)
    }
}
