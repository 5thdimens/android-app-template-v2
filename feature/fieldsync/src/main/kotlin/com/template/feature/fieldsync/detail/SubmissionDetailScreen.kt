package com.template.feature.fieldsync.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.template.domain.survey.model.Survey
import com.template.domain.survey.model.SurveyCategory
import com.template.domain.survey.model.SyncStatus
import com.template.feature.fieldsync.R
import com.template.feature.fieldsync.common.FieldsyncBottomBar
import com.template.feature.fieldsync.common.TAB_SURVEYS
import com.template.feature.fieldsync.common.formatDecimal
import com.template.feature.fieldsync.common.formatDetailTimestamp
import com.template.feature.fieldsync.common.surveyErrorKeyToRes
import com.template.uikit.component.Card
import com.template.uikit.component.CardVariant
import com.template.uikit.component.CarouselDots
import com.template.uikit.component.CircleIconButton
import com.template.uikit.component.ConfirmDialog
import com.template.uikit.component.Divider
import com.template.uikit.component.ErrorCard
import com.template.uikit.component.HorizontalPager
import com.template.uikit.component.Icon
import com.template.uikit.component.IconTint
import com.template.uikit.component.Image
import com.template.uikit.component.LoadingState
import com.template.uikit.component.Scaffold
import com.template.uikit.component.Surface
import com.template.uikit.component.SurfaceColor
import com.template.uikit.component.Text
import com.template.uikit.component.TextColor
import com.template.uikit.component.TextRole
import com.template.uikit.component.rememberPagerState
import com.template.uikit.component.rememberSnackbarHostState
import com.template.uikit.theme.Icons
import com.template.uikit.theme.ShapeToken
import com.template.uikit.theme.Theme
import java.time.Instant
import kotlinx.coroutines.launch

@Composable
fun SubmissionDetailScreen(
    viewModel: SubmissionDetailViewModel,
    onBack: () -> Unit,
    onEdit: (String) -> Unit,
    onSearch: () -> Unit,
    onSelectTab: (Int) -> Unit,
    onSignedOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = rememberSnackbarHostState()
    val scope = rememberCoroutineScope()
    val shareMessage = stringResource(R.string.fs_share_unavailable)
    var showAlertsSheet by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.deleted) {
        if (state.deleted) onBack()
    }
    val errorText = state.errorKey?.let { stringResource(surveyErrorKeyToRes(it)) }
    LaunchedEffect(state.errorSeq) {
        if (errorText != null) {
            snackbarHostState.show(errorText)
            viewModel.onErrorShown()
        }
    }

    Scaffold(
        modifier = modifier,
        title = stringResource(R.string.fs_detail_title),
        onBack = onBack,
        backContentDescription = stringResource(R.string.fs_back),
        snackbarHostState = snackbarHostState,
        actions = {
            CircleIconButton(
                onClick = onSearch,
                icon = Icons.Search,
                contentDescription = stringResource(R.string.fs_search_content_description),
                testTag = "compact_search_button",
            )
            CircleIconButton(
                onClick = { showAlertsSheet = true },
                icon = Icons.Notifications,
                contentDescription = stringResource(R.string.fs_notifications),
                testTag = "compact_alerts_button",
            )
        },
        bottomBar = {
            FieldsyncBottomBar(selectedIndex = TAB_SURVEYS, onSelectTab = onSelectTab)
        },
    ) { innerPadding ->
        SubmissionDetailContent(
            state = state,
            onRetry = viewModel::retry,
            onEdit = onEdit,
            onShare = { scope.launch { snackbarHostState.show(shareMessage) } },
            onDeleteConfirmed = viewModel::onDeleteConfirmed,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        )
    }

    if (showAlertsSheet) {
        com.template.feature.fieldsync.common.SyncAlertsSheet(
            sessionEmail = state.sessionEmail,
            pendingCount = state.pendingCount,
            onDismiss = { showAlertsSheet = false },
            onSyncPending = viewModel::onSyncAllPending,
            onClearTemplates = {
                viewModel.onClearAllSurveys()
                onBack()
            },
            onSignOut = {
                viewModel.onSignOut()
                onSignedOut()
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubmissionDetailContent(
    state: SubmissionDetailUiState,
    onRetry: () -> Unit,
    onEdit: (String) -> Unit,
    onShare: () -> Unit,
    onDeleteConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }
    val survey = state.survey
    val spacing = Theme.spacing

    when {
        state.isLoading && survey == null -> LoadingState(modifier = modifier)
        state.notFound && survey == null -> Box(
            contentAlignment = Alignment.Center,
            modifier = modifier.fillMaxSize(),
        ) {
            Text(
                text = stringResource(R.string.fs_detail_not_found),
                role = TextRole.TITLE_MEDIUM,
                color = TextColor.ON_SURFACE_VARIANT,
            )
        }
        survey == null -> ErrorCard(
            message = stringResource(R.string.fs_load_failed),
            onRetry = onRetry,
            retryLabel = stringResource(R.string.fs_retry),
            modifier = modifier,
        )
        else -> {
            // Gallery pages by category (stitch hero pager): primary
            // category photo, then the other two site photos.
            val primaryRes = when (survey.category) {
                SurveyCategory.HYDROLOGY -> R.drawable.soil_hydrology
                SurveyCategory.URBAN_MATRIX -> R.drawable.urban_transect
                SurveyCategory.FLORA, SurveyCategory.FAUNA -> R.drawable.canopy_cover
            }
            val secondaryRes = if (primaryRes == R.drawable.soil_hydrology) {
                R.drawable.canopy_cover
            } else {
                R.drawable.soil_hydrology
            }
            val tertiaryRes = if (primaryRes == R.drawable.urban_transect) {
                R.drawable.canopy_cover
            } else {
                R.drawable.urban_transect
            }
            // The survey's own attached photo (private file) leads the
            // gallery when present; category stock photos follow.
            val gallery: List<Any> = buildList {
                survey.photoRef?.let { add(java.io.File(it)) }
                add(primaryRes)
                add(secondaryRes)
                add(tertiaryRes)
            }
            val pagerState = rememberPagerState(pageCount = { gallery.size })

            Box(
                contentAlignment = Alignment.TopCenter,
                modifier = modifier.fillMaxSize(),
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 600.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    // 1. Full-bleed hero gallery + pager dots.
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(spacing.detailHero),
                    ) {
                        HorizontalPager(
                            pageCount = gallery.size,
                            state = pagerState,
                            modifier = Modifier.fillMaxSize(),
                        ) { page ->
                            Image(
                                model = gallery[page],
                                contentDescription = stringResource(R.string.fs_detail_hero_description),
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        CarouselDots(
                            pageCount = gallery.size,
                            selectedIndex = pagerState.currentPage,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = spacing.section),
                        )
                    }

                    // 2. Overlapping white sheet (header + cards).
                    Surface(
                        color = SurfaceColor.SURFACE,
                        shape = ShapeToken.EXTRA_LARGE_TOP,
                        modifier = Modifier
                            .fillMaxWidth()
                            .layout { measurable, constraints ->
                                val placeable = measurable.measure(constraints)
                                val overlapPx = 16.dp.roundToPx()
                                layout(
                                    placeable.width,
                                    (placeable.height - overlapPx).coerceAtLeast(0),
                                ) {
                                    placeable.placeRelative(0, -overlapPx)
                                }
                            },
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(spacing.md),
                            modifier = Modifier.padding(
                                start = spacing.pageMargin,
                                end = spacing.pageMargin,
                                top = spacing.xl,
                                bottom = spacing.xl,
                            ),
                        ) {
                            // Title + sector/status + actions.
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = spacing.xs),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top,
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = spacing.sm),
                                ) {
                                    Text(
                                        text = survey.locationName,
                                        role = TextRole.HEADLINE_MEDIUM,
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = survey.sector,
                                            role = TextRole.BODY_MEDIUM,
                                            color = TextColor.ON_SURFACE_VARIANT,
                                            modifier = Modifier.align(Alignment.CenterVertically),
                                        )
                                        DetailStatusPill(survey.syncStatus)
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircleIconButton(
                                        onClick = { onEdit(survey.id) },
                                        icon = Icons.Edit,
                                        contentDescription = stringResource(R.string.fs_edit),
                                        testTag = "detail_edit_button",
                                    )
                                    CircleIconButton(
                                        onClick = onShare,
                                        icon = Icons.Share,
                                        contentDescription = stringResource(R.string.fs_share),
                                        testTag = "detail_share_button",
                                    )
                                    CircleIconButton(
                                        onClick = { showDeleteConfirm = true },
                                        icon = Icons.Delete,
                                        contentDescription = stringResource(R.string.fs_delete),
                                        testTag = "detail_delete_button",
                                    )
                                }
                            }

                            if (state.loadFailed) {
                                Text(
                                    text = stringResource(R.string.fs_load_failed),
                                    color = TextColor.ERROR,
                                    role = TextRole.BODY_SMALL,
                                )
                            }

                            Card(
                                variant = CardVariant.OUTLINED,
                                shape = ShapeToken.LARGE,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(spacing.md),
                                    modifier = Modifier.padding(spacing.lg),
                                ) {
                                    Text(
                                        text = stringResource(R.string.fs_attributes_title),
                                        role = TextRole.TITLE_MEDIUM,
                                    )
                                    AttributeRows(survey)
                                }
                            }

                            Card(
                                variant = CardVariant.OUTLINED,
                                shape = ShapeToken.LARGE,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(spacing.md),
                                    modifier = Modifier.padding(spacing.lg),
                                ) {
                                    Text(
                                        text = stringResource(R.string.fs_notes_title),
                                        role = TextRole.TITLE_MEDIUM,
                                    )
                                    Text(
                                        text = survey.notes,
                                        role = TextRole.BODY_MEDIUM,
                                        color = TextColor.ON_SURFACE_VARIANT,
                                    )
                                    Divider()
                                    survey.observations.forEachIndexed { index, observation ->
                                        ObservationRow(
                                            icon = observationIcon(index),
                                            text = observation,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirm && survey != null) {
        ConfirmDialog(
            title = stringResource(R.string.fs_delete_confirm_title),
            message = stringResource(R.string.fs_delete_confirm_message, survey.locationName),
            confirmLabel = stringResource(R.string.fs_delete),
            onConfirm = {
                showDeleteConfirm = false
                onDeleteConfirmed()
            },
            onDismiss = { showDeleteConfirm = false },
            dismissLabel = stringResource(R.string.fs_cancel),
            destructive = true,
        )
    }
}

@Composable
private fun AttributeRows(survey: Survey) {
    val spacing = Theme.spacing
    val notRecorded = stringResource(R.string.fs_value_not_recorded)
    val rows: List<Pair<Int, String>> = listOf(
        R.string.fs_attr_latitude to
            (survey.latitude?.let { signedCoordinate(it, "N", "S") } ?: notRecorded),
        R.string.fs_attr_longitude to
            (survey.longitude?.let { signedCoordinate(it, "E", "W") } ?: notRecorded),
        R.string.fs_attr_elevation to (survey.elevationM?.let {
            stringResource(R.string.fs_value_meters, formatDecimal(it))
        } ?: notRecorded),
        R.string.fs_attr_timestamp to formatDetailTimestamp(survey.collectedAt),
        R.string.fs_attr_canopy to (survey.canopyCoverPct?.let {
            stringResource(R.string.fs_value_percent, formatDecimal(it))
        } ?: notRecorded),
        R.string.fs_attr_species to (survey.speciesId ?: notRecorded),
        R.string.fs_attr_dbh to (survey.dbhCm?.let {
            stringResource(R.string.fs_value_centimeters, formatDecimal(it))
        } ?: notRecorded),
        R.string.fs_attr_collector to (survey.collector ?: notRecorded),
    )
    Column(
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        rows.chunked(2).forEach { pair ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.lg),
                modifier = Modifier.fillMaxWidth(),
            ) {
                pair.forEach { (labelRes, value) ->
                    Column(
                        verticalArrangement = Arrangement.spacedBy(spacing.micro),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            role = TextRole.LABEL_MEDIUM,
                            color = TextColor.ON_SURFACE_VARIANT,
                        )
                        if (labelRes == R.string.fs_attr_species) {
                            Text(
                                text = value,
                                role = TextRole.BODY_MEDIUM,
                                italic = true,
                            )
                        } else {
                            Text(
                                text = value,
                                role = TextRole.BODY_MEDIUM,
                                tabularNums = true,
                            )
                        }
                    }
                }
                if (pair.size == 1) {
                    androidx.compose.foundation.layout.Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ObservationRow(icon: Icons, text: String) {
    val spacing = Theme.spacing
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(
            icon = icon,
            contentDescription = null,
            tint = IconTint.ON_SURFACE_VARIANT,
            modifier = Modifier
                .padding(top = spacing.micro)
                .size(spacing.iconSm),
        )
        Text(
            text = text,
            role = TextRole.BODY_SMALL,
            tabularNums = true,
        )
    }
}

private fun signedCoordinate(value: Double, positiveSuffix: String, negativeSuffix: String): String =
    String.format(
        java.util.Locale.US,
        "%.4f %s",
        value,
        if (value >= 0) positiveSuffix else negativeSuffix,
    )

private fun observationIcon(index: Int): Icons = when (index % 3) {
    0 -> Icons.Sunny
    1 -> Icons.WaterDrop
    else -> Icons.Science
}

@Composable
private fun DetailStatusPill(status: SyncStatus) {
    val spacing = Theme.spacing
    val container: SurfaceColor
    val fg: TextColor
    val tint: IconTint
    val icon: Icons
    val labelRes: Int
    when (status) {
        SyncStatus.SYNCED -> {
            container = SurfaceColor.SUCCESS_CONTAINER
            fg = TextColor.ON_SUCCESS
            tint = IconTint.ON_SUCCESS
            icon = Icons.CheckCircleOutlined
            labelRes = R.string.fs_status_synced
        }
        SyncStatus.PENDING -> {
            container = SurfaceColor.WARNING_CONTAINER
            fg = TextColor.ON_WARNING
            tint = IconTint.ON_WARNING
            icon = Icons.ScheduleOutlined
            labelRes = R.string.fs_status_pending_sync
        }
        SyncStatus.DRAFT -> {
            container = SurfaceColor.PRIMARY_CONTAINER
            fg = TextColor.ON_PRIMARY_CONTAINER
            tint = IconTint.ON_PRIMARY_CONTAINER
            icon = Icons.Edit
            labelRes = R.string.fs_status_draft
        }
    }
    Surface(color = container, shape = ShapeToken.FULL) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xs),
        ) {
            Icon(
                icon = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(spacing.iconXs),
            )
            Text(
                text = stringResource(labelRes),
                role = TextRole.LABEL_SMALL,
                color = fg,
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 900)
@Composable
private fun SubmissionDetailPreview() {
    Theme {
        val sample = Survey(
            id = "sv-104",
            locationName = "Canopy Density Transect 4A",
            category = SurveyCategory.FLORA,
            sector = "Grid Sector 4, Phase 2",
            collectedAt = Instant.parse("2026-12-09T14:22:00Z"),
            syncStatus = SyncStatus.SYNCED,
            metricSummary = "3.4ha",
            latitude = 45.5152,
            longitude = -122.6784,
            elevationM = 64.2,
            canopyCoverPct = 74.5,
            speciesId = "Pseudotsuga menziesii",
            dbhCm = 48.2,
            collector = "Elena Vance",
            notes = "Canopy density reading taken at established sampling point B-4.",
            observations = listOf("Sub-canopy light meter reading stable at 1,450 lux"),
        )
        SubmissionDetailContent(
            state = SubmissionDetailUiState(
                isLoading = false,
                survey = sample,
            ),
            onRetry = {},
            onEdit = {},
            onShare = {},
            onDeleteConfirmed = {},
        )
    }
}
