package com.template.feature.media.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.template.core.notifications.LocalNotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.UiText
import com.template.domain.media.model.MediaItem
import com.template.domain.media.model.MediaSource
import com.template.feature.media.R
import com.template.uikit.component.Button
import com.template.uikit.component.ButtonVariant
import com.template.uikit.component.Card
import com.template.uikit.component.EmptyState
import com.template.uikit.component.ErrorCard
import com.template.uikit.component.Image
import com.template.uikit.component.LinearProgressIndicator
import com.template.uikit.component.LoadingState
import com.template.uikit.component.Scaffold
import com.template.uikit.component.Text
import com.template.uikit.theme.Theme
import java.io.File
import java.time.Instant

/**
 * Private media library home: grid of app-owned photos with take/pick actions.
 * Picking uses the system Photo Picker (`PickVisualMedia`, no permission);
 * on devices without it (older API levels) falls back to `GetContent`.
 */
@Composable
fun MediaHomeScreen(
    viewModel: MediaHomeViewModel,
    onOpenCamera: () -> Unit,
    onOpenDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val spacing = Theme.spacing
    val notifier = LocalNotificationCenter.current

    // mimeType is passed as null: resolving it via ContentResolver.getType()
    // here would be a binder IPC on the main thread, and the file store
    // sniffs the actual bytes anyway (non-images are rejected there with
    // the same user-facing error).
    val scope = rememberCoroutineScope()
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

    // Resolve once off the main thread: isPhotoPickerAvailable can query
    // package/system state (binder), and the picker button stays enabled
    // with the safe GetContent fallback until the answer arrives.
    val photoPickerAvailable by produceState<Boolean?>(initialValue = null, context) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)
            }.getOrDefault(false)
        }
    }

    fun launchPicker() {
        if (pickerLaunchInFlight || state.isImporting) return
        pickerLaunchInFlight = true
        try {
            if (photoPickerAvailable == true) {
                pickVisualMediaLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            } else {
                getContentLauncher.launch("image/*")
            }
        } catch (t: Exception) {
            // Missing handler / launcher already active / headless device:
            // surface a snackbar instead of crashing the screen.
            pickerLaunchInFlight = false
            scope.launch {
                notifier?.snackbar(
                    UiText.Res(R.string.media_error_generic),
                    severity = NotificationSeverity.ERROR,
                )
            }
        }
    }

    Scaffold(
        modifier = modifier,
        title = stringResource(R.string.media_home_title),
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
                    text = stringResource(R.string.media_take_photo),
                    onClick = onOpenCamera,
                    // Same freeze as pick: leaving for the camera while an
                    // import is in flight splits the library state change
                    // across two entries for no benefit.
                    enabled = !state.isImporting,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    text = stringResource(R.string.media_pick_image),
                    onClick = { launchPicker() },
                    modifier = Modifier.weight(1f),
                    enabled = !state.isImporting,
                    variant = ButtonVariant.OUTLINED,
                )
            }

            if (state.isImporting) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = stringResource(R.string.media_importing),
                    modifier = Modifier.padding(horizontal = spacing.md),
                )
            }

            when {
                state.isLoading && state.items.isEmpty() -> LoadingState(modifier = Modifier.weight(1f))
                // A transient observation failure must not hide an already
                // loaded grid (mirrors the detail screen retaining its item).
                state.items.isNotEmpty() -> Column(modifier = Modifier.weight(1f)) {
                    // Retained grid stays visible on a load failure, but the
                    // failure must not be silent: banner + retry above it.
                    if (state.loadFailed) {
                        ErrorCard(
                            message = stringResource(R.string.media_load_error),
                            onRetry = viewModel::retry,
                            retryLabel = stringResource(R.string.media_retry),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    MediaGrid(
                        items = state.items,
                        onOpenDetail = onOpenDetail,
                        // Same freeze as Take/Pick during import: opening
                        // Detail mid-import races the import's prune, which
                        // can delete the very photo being viewed.
                        openDetailEnabled = !state.isImporting,
                        modifier = Modifier.weight(1f),
                    )
                }
                state.loadFailed -> ErrorCard(
                    message = stringResource(R.string.media_load_error),
                    onRetry = viewModel::retry,
                    retryLabel = stringResource(R.string.media_retry),
                    modifier = Modifier.weight(1f),
                )
                else -> EmptyState(
                    title = stringResource(R.string.media_empty_title),
                    message = stringResource(R.string.media_empty_message),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private const val GRID_THUMBNAIL_MAX_PX = 512

private fun formatDateTime(
    formatter: java.time.format.DateTimeFormatter,
    instant: Instant,
): String = formatter.format(instant)

@Composable
private fun MediaGrid(
    items: List<MediaItem>,
    onOpenDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
    openDetailEnabled: Boolean = true,
) {
    val spacing = Theme.spacing
    // One formatter per grid composition instead of one per visible cell on
    // every recomposition/scroll pass (keeps scrolling jank-free).
    val dateFormatter = remember {
        java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM)
            .withLocale(java.util.Locale.getDefault())
            .withZone(java.time.ZoneId.systemDefault())
    }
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
            val dimensions = remember(item.createdAt, dateFormatter) {
                formatDateTime(dateFormatter, item.createdAt)
            }
            val itemDescription = stringResource(
                R.string.media_thumbnail_description_with_meta,
                sourceLabel,
                dimensions,
            )
            val openLabel = stringResource(R.string.media_open_photo)
            Card(
                modifier = Modifier.aspectRatio(1f),
                onClick = if (openDetailEnabled) ({ onOpenDetail(item.id) }) else null,
                onClickLabel = openLabel,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Image(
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
