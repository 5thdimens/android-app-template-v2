package com.template.app.diagnostics

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.template.app.R
import com.template.core.telemetry.LogEntry
import com.template.domain.network.model.NetworkState
import com.template.domain.network.model.NetworkTransport
import com.template.uikit.component.Button
import com.template.uikit.component.ButtonVariant
import com.template.uikit.component.Card
import com.template.uikit.component.CardVariant
import com.template.uikit.component.Divider
import com.template.uikit.component.LinearProgressIndicator
import com.template.uikit.component.MaxWidthContainer
import com.template.uikit.component.Scaffold
import com.template.uikit.component.SectionHeader
import com.template.uikit.component.Text
import com.template.uikit.component.TextColor
import com.template.uikit.component.TextRole
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val LOG_TIME: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US).withZone(ZoneId.systemDefault())

/**
 * Debug-only diagnostics screen: live connection summary, explicit remote
 * upload/download check and the on-device scrubbed log buffer. Release
 * builds never register the route; production screens stay unchanged.
 */
@Composable
fun DiagnosticsScreen(
    viewModel: DiagnosticsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val spacing = Theme.spacing
    val context = LocalContext.current
    val network = state.network
    val online = network?.isOnline == true

    Scaffold(
        modifier = modifier,
        title = stringResource(R.string.diagnostics_title),
        onBack = onBack,
        backContentDescription = stringResource(R.string.diagnostics_back),
    ) { innerPadding ->
        MaxWidthContainer(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.md),
                verticalArrangement = Arrangement.spacedBy(spacing.lg),
            ) {
                // Connection summary + deep link to system network settings.
                SectionHeader(title = stringResource(R.string.diagnostics_connection_title))
                Card(variant = CardVariant.OUTLINED, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(spacing.md),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    ) {
                        Text(
                            text = networkDescription(network),
                            role = TextRole.BODY_LARGE,
                            modifier = Modifier.testTag("diagnostics_network_status"),
                        )
                        Button(
                            text = stringResource(R.string.diagnostics_connection_settings),
                            onClick = viewModel::onOpenNetworkSettings,
                            variant = ButtonVariant.OUTLINED,
                            icon = Icons.Settings,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("diagnostics_network_settings_button"),
                        )
                    }
                }

                // Explicit remote transfer round-trip (never automatic).
                SectionHeader(
                    title = stringResource(R.string.diagnostics_remote_title),
                    supportingText = stringResource(R.string.diagnostics_remote_supporting),
                )
                Card(variant = CardVariant.OUTLINED, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(spacing.md),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    ) {
                        val photo = state.latestPhoto
                        if (photo == null) {
                            Text(
                                text = stringResource(R.string.diagnostics_remote_no_photo),
                                role = TextRole.BODY_MEDIUM,
                                color = TextColor.ON_SURFACE_VARIANT,
                            )
                        } else {
                            Text(
                                text = stringResource(
                                    R.string.diagnostics_remote_latest_photo,
                                    LOG_TIME.format(
                                        Instant.ofEpochMilli(photo.createdAt.toEpochMilli()),
                                    ),
                                    Formatter.formatShortFileSize(context, photo.sizeBytes),
                                ),
                                role = TextRole.BODY_MEDIUM,
                            )
                        }
                        if (!online) {
                            Text(
                                text = stringResource(R.string.diagnostics_remote_offline_hint),
                                role = TextRole.BODY_SMALL,
                                color = TextColor.ON_SURFACE_VARIANT,
                                modifier = Modifier.testTag("diagnostics_remote_offline_hint"),
                            )
                        }

                        Button(
                            text = if (state.isUploading) {
                                stringResource(
                                    R.string.diagnostics_remote_uploading,
                                    ((state.uploadProgress ?: 0f) * 100f).roundToInt(),
                                )
                            } else {
                                stringResource(R.string.diagnostics_remote_upload)
                            },
                            onClick = viewModel::onUploadLatestPhoto,
                            enabled = online && photo != null && !state.isUploading &&
                                !state.isDownloading,
                            icon = Icons.UploadFile,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("diagnostics_upload_button"),
                        )
                        if (state.isUploading) {
                            LinearProgressIndicator(
                                progress = state.uploadProgress,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("diagnostics_upload_progress"),
                            )
                        }

                        state.uploaded?.let { uploaded ->
                            Text(
                                text = stringResource(
                                    R.string.diagnostics_remote_uploaded,
                                    uploaded.id,
                                ),
                                role = TextRole.BODY_MEDIUM,
                                color = TextColor.SUCCESS,
                                modifier = Modifier.testTag("diagnostics_upload_result"),
                            )
                            val downloadUrl = uploaded.downloadUrl
                            if (downloadUrl != null) {
                                Button(
                                    text = if (state.isDownloading) {
                                        stringResource(
                                            R.string.diagnostics_remote_downloading,
                                            ((state.downloadProgress ?: 0f) * 100f).roundToInt(),
                                        )
                                    } else {
                                        stringResource(R.string.diagnostics_remote_download)
                                    },
                                    onClick = viewModel::onDownloadUploadedCopy,
                                    enabled = online && !state.isDownloading && !state.isUploading,
                                    variant = ButtonVariant.OUTLINED,
                                    icon = Icons.Download,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("diagnostics_download_button"),
                                )
                                if (state.isDownloading) {
                                    LinearProgressIndicator(
                                        progress = state.downloadProgress,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("diagnostics_download_progress"),
                                    )
                                }
                            }
                        }

                        state.downloadSummary?.let { summary ->
                            val formattedSize =
                                Formatter.formatShortFileSize(context, summary.sizeBytes)
                            Text(
                                text = if (summary.sha256 != null) {
                                    stringResource(
                                        R.string.diagnostics_remote_downloaded,
                                        formattedSize,
                                    )
                                } else {
                                    stringResource(
                                        R.string.diagnostics_remote_downloaded_no_hash,
                                        formattedSize,
                                    )
                                },
                                role = TextRole.BODY_MEDIUM,
                                color = TextColor.SUCCESS,
                                modifier = Modifier.testTag("diagnostics_download_result"),
                            )
                        }
                    }
                }

                // On-device scrubbed telemetry snapshot.
                SectionHeader(
                    title = stringResource(R.string.diagnostics_logs_title),
                    supportingText = stringResource(R.string.diagnostics_logs_supporting),
                )
                Card(variant = CardVariant.OUTLINED, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(spacing.md),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                            Button(
                                text = stringResource(R.string.diagnostics_logs_copy),
                                onClick = viewModel::onCopyLogs,
                                enabled = state.logs.isNotEmpty(),
                                variant = ButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("diagnostics_copy_logs_button"),
                            )
                            Button(
                                text = stringResource(R.string.diagnostics_logs_clear),
                                onClick = viewModel::onClearLogs,
                                enabled = state.logs.isNotEmpty(),
                                variant = ButtonVariant.SURFACE,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("diagnostics_clear_logs_button"),
                            )
                        }
                        if (state.logs.isEmpty()) {
                            Text(
                                text = stringResource(R.string.diagnostics_logs_empty),
                                role = TextRole.BODY_MEDIUM,
                                color = TextColor.ON_SURFACE_VARIANT,
                                modifier = Modifier.testTag("diagnostics_logs_empty"),
                            )
                        } else {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(spacing.sm),
                                modifier = Modifier.testTag("diagnostics_log_list"),
                            ) {
                                state.logs.forEachIndexed { index, entry ->
                                    LogEntryRow(entry)
                                    if (index != state.logs.lastIndex) Divider()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LogEntryRow(entry: LogEntry) {
    Column(verticalArrangement = Arrangement.spacedBy(Theme.spacing.xs)) {
        Text(
            text = "${LOG_TIME.format(Instant.ofEpochMilli(entry.epochMillis))} · " +
                "${entry.level.name} · ${entry.tag}",
            role = TextRole.LABEL_SMALL,
            color = when (entry.level) {
                com.template.core.telemetry.LogLevel.ERROR -> TextColor.ERROR
                com.template.core.telemetry.LogLevel.WARN -> TextColor.WARNING
                else -> TextColor.ON_SURFACE_VARIANT
            },
            tabularNums = true,
        )
        Text(
            text = entry.message + (entry.throwableType?.let { " ($it)" } ?: ""),
            role = TextRole.BODY_SMALL,
        )
    }
}

@Composable
private fun networkDescription(network: NetworkState?): String = when {
    network == null -> stringResource(R.string.diagnostics_connection_unknown)
    network.isOnline && network.isMetered -> stringResource(R.string.diagnostics_connection_metered)
    network.isOnline -> when (network.transport) {
        NetworkTransport.WIFI -> stringResource(R.string.diagnostics_connection_online_wifi)
        NetworkTransport.CELLULAR -> stringResource(R.string.diagnostics_connection_online_cellular)
        NetworkTransport.ETHERNET, NetworkTransport.VPN, NetworkTransport.OTHER, null ->
            stringResource(R.string.diagnostics_connection_online_other)
    }
    network.isConnected -> stringResource(R.string.diagnostics_connection_no_internet)
    else -> stringResource(R.string.diagnostics_connection_offline)
}
