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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import com.template.uikit.component.AppEmptyState
import com.template.uikit.component.AppErrorCard
import com.template.uikit.component.AppImage
import com.template.uikit.component.AppLoadingState
import com.template.uikit.theme.LocalAppSpacing
import java.io.File
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Full view of one private photo: image, metadata, delete.
 * Deliberately NO share/export actions — the file stays in the sandbox.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaDetailScreen(
    viewModel: MediaDetailViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val spacing = LocalAppSpacing.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }

    // Clear BEFORE showing, keyed by the failure sequence (no replay).
    val errorText = state.errorKey?.let { stringResource(messageKeyToRes(it)) }
    LaunchedEffect(state.errorSeq) {
        val text = errorText
        if (text != null) {
            viewModel.onErrorShown()
            snackbarHostState.showSnackbar(text)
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
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.media_detail_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !state.isDeleting) {
                        Icon(
                            imageVector = Icons.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.media_back),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        when {
            state.isLoading -> AppLoadingState(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
            item == null -> {
                if (state.loadFailed) {
                    // Observation failed — distinct from "photo gone": offer Retry.
                    AppErrorCard(
                        message = stringResource(R.string.media_load_error),
                        onRetry = viewModel::retry,
                        retryLabel = stringResource(R.string.media_retry),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    )
                } else {
                    AppEmptyState(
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
                        AppErrorCard(
                            message = stringResource(R.string.media_load_error),
                            onRetry = viewModel::retry,
                            retryLabel = stringResource(R.string.media_retry),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    AppImage(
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
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        Text(
                            // Localised by the platform formatter (units + locale).
                            text = sizeText,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }

                    Button(
                        onClick = { showDeleteConfirm = true },
                        enabled = !state.isDeleting,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = null,
                        )
                        Text(
                            text = stringResource(R.string.media_delete),
                            modifier = Modifier.padding(start = spacing.sm),
                        )
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.media_delete_confirm_title)) },
            text = { Text(stringResource(R.string.media_delete_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        viewModel.onDeleteConfirmed()
                    },
                ) { Text(stringResource(R.string.media_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.media_cancel))
                }
            },
        )
    }
}

@Composable
private fun MetadataRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun formatDate(item: MediaItem): String {
    val formatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)
        .withLocale(Locale.getDefault())
        .withZone(ZoneId.systemDefault())
    return formatter.format(item.createdAt)
}
