package com.template.feature.media.detail

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.template.domain.media.model.MediaItem
import com.template.domain.media.model.MediaSource
import com.template.feature.media.R
import com.template.feature.media.common.messageKeyToRes
import com.template.uikit.component.Button
import com.template.uikit.component.ButtonVariant
import com.template.uikit.component.ConfirmDialog
import com.template.uikit.component.EmptyState
import com.template.uikit.component.ErrorCard
import com.template.uikit.component.Image
import com.template.uikit.component.LoadingState
import com.template.uikit.component.Scaffold
import com.template.uikit.component.Text
import com.template.uikit.component.TextRole
import com.template.uikit.component.rememberSnackbarHostState
import com.template.uikit.theme.Icons
import com.template.uikit.theme.LocalSpacing
import java.io.File
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Full view of one private photo: image, metadata, delete.
 * Deliberately NO share/export actions — the file stays in the sandbox.
 */
@Composable
fun MediaDetailScreen(
    viewModel: MediaDetailViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val spacing = LocalSpacing.current
    val snackbarHostState = rememberSnackbarHostState()
    var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }

    // Clear BEFORE showing, keyed by the failure sequence (no replay).
    val errorText = state.errorKey?.let { stringResource(messageKeyToRes(it)) }
    LaunchedEffect(state.errorSeq) {
        val text = errorText
        if (text != null) {
            viewModel.onErrorShown()
            snackbarHostState.show(text)
        }
    }

    // While a delete is in flight, system Back is swallowed: popping now
    // would cancel the delete and leave the outcome unknown to the user.
    BackHandler(enabled = state.isDeleting) { }

    LaunchedEffect(state.deleted) {
        if (state.deleted) {
            viewModel.onDeletedNavigated()
            onBack()
        }
    }

    val item = state.item

    Scaffold(
        modifier = modifier,
        title = stringResource(R.string.media_detail_title),
        onBack = onBack,
        backContentDescription = stringResource(R.string.media_back),
        backEnabled = !state.isDeleting,
        snackbarHostState = snackbarHostState,
    ) { innerPadding ->
        when {
            state.isLoading -> LoadingState(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
            item == null -> {
                if (state.loadFailed) {
                    // Observation failed — distinct from "photo gone": offer Retry.
                    ErrorCard(
                        message = stringResource(R.string.media_load_error),
                        onRetry = viewModel::retry,
                        retryLabel = stringResource(R.string.media_retry),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    )
                } else {
                    EmptyState(
                        title = stringResource(R.string.media_detail_not_found),
                        actionLabel = stringResource(R.string.media_back),
                        onAction = onBack,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    )
                }
            }
            else -> {
                // Smart-cast: item is a non-null local val here.
                val context = LocalContext.current
                val sizeText = remember(item.sizeBytes, context) {
                    Formatter.formatShortFileSize(context, item.sizeBytes)
                }
                val dateText = remember(item.createdAt) { formatDate(item) }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .verticalScroll(rememberScrollState())
                        .padding(spacing.md),
                    verticalArrangement = Arrangement.spacedBy(spacing.md),
                ) {
                    if (state.loadFailed) {
                        // Retained item stays visible; surface the stale-load
                        // failure + retry instead of only a transient snackbar.
                        ErrorCard(
                            message = stringResource(R.string.media_load_error),
                            onRetry = viewModel::retry,
                            retryLabel = stringResource(R.string.media_retry),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Image(
                        model = File(item.ref),
                        contentDescription = stringResource(R.string.media_photo_description),
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f),
                        contentScale = ContentScale.Fit,
                    )

                    MetadataRow(
                        label = stringResource(R.string.media_source_picked).takeIf { item.source == MediaSource.PICKED }
                            ?: stringResource(R.string.media_source_camera),
                        value = dateText,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val width = item.widthPx
                        val height = item.heightPx
                        if (width != null && height != null) {
                            Text(
                                text = stringResource(R.string.media_dimensions, width, height),
                            )
                        }
                        Text(
                            // Localised by the platform formatter (units + locale).
                            text = sizeText,
                        )
                    }

                    Button(
                        text = stringResource(R.string.media_delete),
                        onClick = { showDeleteConfirm = true },
                        enabled = !state.isDeleting,
                        variant = ButtonVariant.DESTRUCTIVE,
                        icon = Icons.Delete,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }

    if (showDeleteConfirm) {
        ConfirmDialog(
            title = stringResource(R.string.media_delete_confirm_title),
            message = stringResource(R.string.media_delete_confirm_message),
            confirmLabel = stringResource(R.string.media_delete),
            dismissLabel = stringResource(R.string.media_cancel),
            destructive = true,
            onConfirm = {
                showDeleteConfirm = false
                viewModel.onDeleteConfirmed()
            },
            onDismiss = { showDeleteConfirm = false },
        )
    }
}

@Composable
private fun MetadataRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, role = TextRole.LABEL_LARGE)
        Text(text = value)
    }
}

private fun formatDate(item: MediaItem): String {
    val formatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)
        .withLocale(Locale.getDefault())
        .withZone(ZoneId.systemDefault())
    return formatter.format(item.createdAt)
}
