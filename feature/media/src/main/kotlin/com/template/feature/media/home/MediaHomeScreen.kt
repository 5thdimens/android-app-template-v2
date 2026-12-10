package com.template.feature.media.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.template.domain.media.model.MediaItem
import com.template.domain.media.model.MediaSource
import com.template.feature.media.R
import com.template.feature.media.common.messageKeyToRes
import com.template.uikit.component.AppEmptyState
import com.template.uikit.component.AppErrorCard
import com.template.uikit.component.AppImage
import com.template.uikit.component.AppLoadingState
import com.template.uikit.theme.LocalAppSpacing
import java.io.File
import java.time.Instant

/**
 * Private media library home: grid of app-owned photos with take/pick actions.
 * Picking uses the system Photo Picker (`PickVisualMedia`, no permission);
 * on devices without it (older API levels) falls back to `GetContent`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaHomeScreen(
    viewModel: MediaHomeViewModel,
    onOpenCamera: () -> Unit,
    onOpenDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val spacing = LocalAppSpacing.current
    val snackbarHostState = remember { SnackbarHostState() }

    // mimeType is passed as null: resolving it via ContentResolver.getType()
    // here would be a binder IPC on the main thread, and the file store
    // sniffs the actual bytes anyway (non-images are rejected there with
    // the same user-facing error).
    val scope = rememberCoroutineScope()
    val genericError = stringResource(R.string.media_error_generic)
    // Launch guard: a fast double-tap must not launch the picker twice
    // (the VM import guard only engages after a result returns).
    var pickerLaunchInFlight by remember { mutableStateOf(false) }

    val pickVisualMediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        pickerLaunchInFlight = false
        if (uri != null) {
            viewModel.importPicked(
                openStream = { context.contentResolver.openInputStream(uri) },
                mimeType = null,
            )
        }
    }
    // Fallback for devices without the Photo Picker (pre-API 33 without the
    // backport): still permission-free, still copied into private storage.
    val getContentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        pickerLaunchInFlight = false
        if (uri != null) {
            viewModel.importPicked(
                openStream = { context.contentResolver.openInputStream(uri) },
                mimeType = null,
            )
        }
    }

    // Queried once per screen entry (remember), not on every tap.
    val photoPickerAvailable = remember(context) {
        ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)
    }

    fun launchPicker() {
        if (pickerLaunchInFlight || state.isImporting) return
        pickerLaunchInFlight = true
        try {
            if (photoPickerAvailable) {
                pickVisualMediaLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            } else {
                getContentLauncher.launch("image/*")
            }
        } catch (t: IllegalStateException) {
            pickerLaunchInFlight = false
            scope.launch { snackbarHostState.showSnackbar(genericError) }
        }
    }

    // Clear BEFORE showing, keyed by the failure sequence: no replay after
    // rotation/re-entry, identical consecutive errors still show twice.
    val errorText = state.errorKey?.let { stringResource(messageKeyToRes(it)) }
    LaunchedEffect(state.errorSeq) {
        val text = errorText
        if (text != null) {
            viewModel.onErrorShown()
            snackbarHostState.showSnackbar(text)
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = { TopAppBar(title = { Text(stringResource(R.string.media_home_title)) }) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(spacing.md),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                Button(
                    onClick = onOpenCamera,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.media_take_photo)) }
                OutlinedButton(
                    onClick = { launchPicker() },
                    modifier = Modifier.weight(1f),
                    enabled = !state.isImporting,
                ) { Text(stringResource(R.string.media_pick_image)) }
            }

            if (state.isImporting) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = stringResource(R.string.media_importing),
                    modifier = Modifier.padding(horizontal = spacing.md),
                )
            }

            when {
                state.isLoading && state.items.isEmpty() -> AppLoadingState(modifier = Modifier.weight(1f))
                // A transient observation failure must not hide an already
                // loaded grid (mirrors the detail screen retaining its item).
                state.items.isNotEmpty() -> Column(modifier = Modifier.weight(1f)) {
                    // Retained grid stays visible on a load failure, but the
                    // failure must not be silent: banner + retry above it.
                    if (state.loadFailed) {
                        AppErrorCard(
                            message = stringResource(R.string.media_load_error),
                            onRetry = viewModel::retry,
                            retryLabel = stringResource(R.string.media_retry),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    MediaGrid(
                        items = state.items,
                        onOpenDetail = onOpenDetail,
                        modifier = Modifier.weight(1f),
                    )
                }
                state.loadFailed -> AppErrorCard(
                    message = stringResource(R.string.media_load_error),
                    onRetry = viewModel::retry,
                    retryLabel = stringResource(R.string.media_retry),
                    modifier = Modifier.weight(1f),
                )
                else -> AppEmptyState(
                    title = stringResource(R.string.media_empty_title),
                    message = stringResource(R.string.media_empty_message),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private const val GRID_THUMBNAIL_MAX_PX = 512

private fun formatDateTime(instant: Instant): String =
    java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM)
        .withLocale(java.util.Locale.getDefault())
        .withZone(java.time.ZoneId.systemDefault())
        .format(instant)

@Composable
private fun MediaGrid(
    items: List<MediaItem>,
    onOpenDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = spacing.md * 7),
        modifier = modifier,
        contentPadding = PaddingValues(spacing.md),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        items(items, key = { it.id }) { item ->
            val sourceLabel = stringResource(
                if (item.source == MediaSource.CAMERA) R.string.media_source_camera
                else R.string.media_source_picked,
            )
            // Date-time (not source/dimensions) makes every thumbnail
            // distinguishable for screen readers, even same-camera shots.
            val dimensions = remember(item.createdAt) { formatDateTime(item.createdAt) }
            val itemDescription = stringResource(
                R.string.media_thumbnail_description_with_meta,
                sourceLabel,
                dimensions,
            )
            val openLabel = stringResource(R.string.media_open_photo)
            Card(
                modifier = Modifier
                    .aspectRatio(1f)
                    .clickable(onClickLabel = openLabel) { onOpenDetail(item.id) },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    AppImage(
                        model = File(item.ref),
                        contentDescription = itemDescription,
                        modifier = Modifier.fillMaxSize(),
                        maxDimensionPx = GRID_THUMBNAIL_MAX_PX,
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun MediaGridPreview() {
    val now = Instant.EPOCH
    val previewItems = listOf(
        MediaItem("1", "/tmp/a.jpg", "image/jpeg", 10, 10, 1, now, MediaSource.CAMERA),
        MediaItem("2", "/tmp/b.jpg", "image/png", 10, 10, 1, now, MediaSource.PICKED),
    )
    Box(Modifier.fillMaxSize()) {
        MediaGrid(items = previewItems, onOpenDetail = {})
    }
}
