package com.template.feature.fieldsync.surveys

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.template.core.notifications.LocalNotificationCenter
import com.template.core.notifications.UiText
import com.template.domain.survey.model.Survey
import com.template.domain.survey.model.SurveyCategory
import com.template.domain.survey.model.SyncStatus
import com.template.feature.fieldsync.R
import com.template.feature.fieldsync.common.FieldsyncBottomBar
import com.template.feature.fieldsync.common.TAB_SURVEYS
import com.template.feature.fieldsync.common.formatListTimestamp
import com.template.uikit.component.Button
import com.template.uikit.component.Card
import com.template.uikit.component.CardVariant
import com.template.uikit.component.CircleIconButton
import com.template.uikit.component.ErrorCard
import com.template.uikit.component.FilterChip
import com.template.uikit.component.Icon
import com.template.uikit.component.Image
import com.template.uikit.component.IconTint
import com.template.uikit.component.LoadingState
import com.template.uikit.component.Scaffold
import com.template.uikit.component.SearchField
import com.template.uikit.component.Surface
import com.template.uikit.component.SurfaceColor
import com.template.uikit.component.Text
import com.template.uikit.component.TextColor
import com.template.uikit.component.TextRole
import com.template.uikit.component.TopAppBarVariant
import com.template.uikit.theme.Icons
import com.template.uikit.theme.ShapeToken
import com.template.uikit.theme.Theme
import java.time.Instant
import kotlinx.coroutines.launch

@Composable
fun SurveysScreen(
    viewModel: SurveysViewModel,
    onOpenNewSurvey: () -> Unit,
    onOpenDetail: (String) -> Unit,
    onSelectTab: (Int) -> Unit,
    onSignedOut: () -> Unit,
    onOpenSettings: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val notifier = LocalNotificationCenter.current
    val searchFocusRequester = remember { FocusRequester() }
    var showAlertsSheet by rememberSaveable { mutableStateOf(false) }

    val downloaded = state.templatesDownloaded
    Scaffold(
        modifier = modifier,
        // Mock empty-state screen is titled "No Surveys Yet" under the
        // compact bar; the downloaded list reads "Surveys" large.
        title = stringResource(
            if (downloaded) R.string.fs_surveys_title else R.string.fs_no_surveys_title,
        ),
        topAppBarVariant = if (downloaded) {
            TopAppBarVariant.LARGE
        } else {
            TopAppBarVariant.SMALL
        },
        // Stitch wiring: on the empty state both back and search trigger
        // the template download.
        onBack = if (downloaded) null else viewModel::onDownloadTemplates,
        backContentDescription = stringResource(R.string.fs_back),
        actions = {
            CircleIconButton(
                onClick = {
                    if (downloaded) {
                        runCatching { searchFocusRequester.requestFocus() }
                    } else {
                        viewModel.onDownloadTemplates()
                    }
                },
                icon = Icons.Search,
                contentDescription = stringResource(R.string.fs_search_content_description),
                testTag = "header_search_button",
            )
            CircleIconButton(
                onClick = { showAlertsSheet = true },
                icon = Icons.Notifications,
                contentDescription = stringResource(R.string.fs_notifications),
                testTag = "header_alerts_button",
            )
        },
        bottomBar = {
            FieldsyncBottomBar(selectedIndex = TAB_SURVEYS, onSelectTab = onSelectTab)
        },
    ) { innerPadding ->
        SurveysContent(
            state = state,
            searchFocusRequester = searchFocusRequester,
            onQueryChange = viewModel::onQueryChange,
            onFilterChange = viewModel::onFilterChange,
            onToggleSort = viewModel::onToggleSort,
            onDownloadTemplates = viewModel::onDownloadTemplates,
            onRetry = viewModel::retry,
            onOpenNewSurvey = onOpenNewSurvey,
            onOpenDetail = onOpenDetail,
            onExportAll = {
                notifier?.snackbar(UiText.Res(R.string.fs_export_unavailable))
            },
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
            onClearTemplates = viewModel::onClearAllSurveys,
            onSignOut = {
                viewModel.onSignOut()
                onSignedOut()
            },
            onOpenSettings = onOpenSettings,
        )
    }
}

@Composable
private fun SurveysContent(
    state: SurveysUiState,
    searchFocusRequester: FocusRequester = FocusRequester(),
    onQueryChange: (String) -> Unit,
    onFilterChange: (SurveyFilter) -> Unit,
    onToggleSort: () -> Unit,
    onDownloadTemplates: () -> Unit,
    onRetry: () -> Unit,
    onOpenNewSurvey: () -> Unit,
    onOpenDetail: (String) -> Unit,
    onExportAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = Theme.spacing

    when {
        state.isLoading && state.surveys.isEmpty() -> LoadingState(modifier = modifier)
        !state.templatesDownloaded -> NoTemplatesState(
            onDownloadTemplates,
            modifier,
        )
        state.loadFailed && state.surveys.isEmpty() -> Column(modifier = modifier) {
            SearchAndFilters(state, onQueryChange, onFilterChange, searchFocusRequester)
            ErrorCard(
                message = stringResource(R.string.fs_load_failed),
                onRetry = onRetry,
                retryLabel = stringResource(R.string.fs_retry),
            )
        }
        else -> Box(
            contentAlignment = Alignment.TopCenter,
            modifier = modifier,
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = spacing.contentMaxWidth),
                contentPadding = PaddingValues(
                    start = spacing.pageMargin,
                    end = spacing.pageMargin,
                    top = spacing.sm,
                    bottom = spacing.xl,
                ),
                verticalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                item { SearchAndFilters(state, onQueryChange, onFilterChange, searchFocusRequester) }

                // Toolbar: visible count left; sort pill + New Survey right.
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.fs_submissions_count,
                                state.visibleSurveys.size,
                            ),
                            role = TextRole.BODY_SMALL,
                            color = TextColor.ON_SURFACE_VARIANT,
                            tabularNums = true,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                        ) {
                            SortPill(newestFirst = state.newestFirst, onClick = onToggleSort)
                            Button(
                                text = stringResource(R.string.fs_new_survey),
                                onClick = onOpenNewSurvey,
                                icon = Icons.Add,
                                minHeight = spacing.tileSm,
                                iconSize = spacing.lg,
                                labelRole = TextRole.LABEL_MEDIUM,
                                maxLines = 1,
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                    horizontal = spacing.cardInset,
                                    vertical = spacing.sm,
                                ),
                            )
                        }
                    }
                }

                // Section header: title + total pill, Export All trailing.
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                            modifier = Modifier.weight(1f),
                        ) {
                            // Weighted (fill=false) so the title
                            // ellipsizes before the count pill is
                            // squeezed: unweighted, the long title is
                            // measured first at 360dp and crushes the
                            // badge into a narrow oval that clips its
                            // digit.
                            Text(
                                text = stringResource(R.string.fs_active_submissions),
                                role = TextRole.TITLE_LARGE,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            // Hoisted: semantics{} is not a composable context.
                            val badgeDescription = stringResource(
                                R.string.fs_submissions_count,
                                state.surveys.size,
                            )
                            Surface(
                                color = SurfaceColor.SURFACE_VARIANT,
                                shape = ShapeToken.FULL,
                                bordered = true,
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.fs_submissions_total_pill,
                                        state.surveys.size,
                                    ),
                                    role = TextRole.LABEL_MEDIUM,
                                    color = TextColor.ON_SURFACE_VARIANT,
                                    tabularNums = true,
                                    modifier = Modifier
                                        .semantics {
                                            contentDescription = badgeDescription
                                        }
                                        // Wider/flatter than the mock's
                                        // 8/4dp: a single-digit count at
                                        // 8/4dp is near-square and reads
                                        // as a blob, not a pill.
                                        .padding(
                                            horizontal = spacing.sm,
                                            vertical = spacing.micro,
                                        ),
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(Theme.shapes.small)
                                .semantics(mergeDescendants = true) { role = Role.Button }
                                .clickable(role = Role.Button, onClick = onExportAll)
                                .padding(horizontal = spacing.micro, vertical = spacing.xs),
                        ) {
                            Text(
                                text = stringResource(R.string.fs_export_all),
                                role = TextRole.LABEL_MEDIUM,
                                color = TextColor.ON_SURFACE,
                            )
                            Icon(
                                icon = Icons.ArrowRight,
                                contentDescription = null,
                                tint = IconTint.ON_SURFACE,
                                modifier = Modifier.size(spacing.lg),
                            )
                        }
                    }
                }

                if (state.visibleSurveys.isEmpty()) {
                    item {
                        Surface(
                            color = SurfaceColor.SURFACE_VARIANT,
                            shape = ShapeToken.LARGE,
                            bordered = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = spacing.sm),
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(spacing.gapXs),
                                modifier = Modifier.padding(spacing.xl),
                            ) {
                                Text(
                                    text = stringResource(R.string.fs_no_results_title),
                                    role = TextRole.TITLE_MEDIUM,
                                )
                                Text(
                                    text = stringResource(R.string.fs_no_results_message),
                                    role = TextRole.BODY_SMALL,
                                    color = TextColor.ON_SURFACE_VARIANT,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                )
                            }
                        }
                    }
                } else {
                    items(state.visibleSurveys, key = { it.id }) { survey ->
                        SurveyCard(survey = survey, onClick = { onOpenDetail(survey.id) })
                    }
                }

                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.gapXs),
                        modifier = Modifier.padding(top = spacing.xs),
                    ) {
                        Icon(
                            icon = Icons.LocalShipping,
                            contentDescription = null,
                            tint = IconTint.ON_SURFACE_VARIANT,
                            modifier = Modifier.size(spacing.iconXs),
                        )
                        Text(
                            text = stringResource(R.string.fs_list_footer_note),
                            role = TextRole.LABEL_MEDIUM,
                            color = TextColor.ON_SURFACE_VARIANT,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchAndFilters(
    state: SurveysUiState,
    onQueryChange: (String) -> Unit,
    onFilterChange: (SurveyFilter) -> Unit,
    focusRequester: FocusRequester,
) {
    val spacing = Theme.spacing
    Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
        SearchField(
            query = state.query,
            onQueryChange = onQueryChange,
            placeholder = stringResource(R.string.fs_search_surveys_hint),
            focusRequester = focusRequester,
            clearContentDescription = stringResource(R.string.fs_clear_search),
            testTag = "survey_search_input",
        )
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(vertical = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            FilterChip(
                label = stringResource(R.string.fs_filter_all),
                selected = state.filter == SurveyFilter.ALL,
                onClick = { onFilterChange(SurveyFilter.ALL) },
                showCheckWhenSelected = false,
            )
            FilterChip(
                label = stringResource(R.string.fs_filter_pending),
                selected = state.filter == SurveyFilter.PENDING,
                onClick = { onFilterChange(SurveyFilter.PENDING) },
                showCheckWhenSelected = false,
            )
            FilterChip(
                label = stringResource(R.string.fs_filter_flora),
                selected = state.filter == SurveyFilter.FLORA,
                onClick = { onFilterChange(SurveyFilter.FLORA) },
                showCheckWhenSelected = false,
            )
            FilterChip(
                label = stringResource(R.string.fs_filter_hydrology),
                selected = state.filter == SurveyFilter.HYDROLOGY,
                onClick = { onFilterChange(SurveyFilter.HYDROLOGY) },
                showCheckWhenSelected = false,
            )
        }
    }
}

@Composable
private fun SortPill(newestFirst: Boolean, onClick: () -> Unit) {
    val spacing = Theme.spacing
    Surface(
        color = SurfaceColor.SURFACE_VARIANT,
        shape = ShapeToken.FULL,
        bordered = true,
        modifier = Modifier
            .defaultMinSize(minHeight = spacing.tileSm)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
            .semantics(mergeDescendants = true) { role = Role.Button }
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.sm),
        ) {
            Icon(
                icon = Icons.SwapVert,
                contentDescription = null,
                tint = IconTint.ON_SURFACE,
                modifier = Modifier.size(spacing.lg),
            )
            Text(
                text = stringResource(
                    if (newestFirst) R.string.fs_sort_newest else R.string.fs_sort_oldest,
                ),
                role = TextRole.LABEL_MEDIUM,
                color = TextColor.ON_SURFACE,
            )
        }
    }
}

@Composable
private fun NoTemplatesState(onDownloadTemplates: () -> Unit, modifier: Modifier = Modifier) {
    val spacing = Theme.spacing
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = spacing.pageMargin, vertical = spacing.xl),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.lg),
            modifier = Modifier.widthIn(max = spacing.searchMaxWidth),
        ) {
            // Stitch spec (240x128, object-cover, object-top): the
            // original Stitch illustration (1200x896) carries its
            // subject in the upper portion, so the top-anchored crop
            // cuts only empty lower margin and the full
            // clipboard/leaf/pin subject renders uncropped.
            // Mirrors ui-kit EmptyState's illustration slot.
            Image(
                model = R.drawable.empty_templates,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier
                    .size(width = spacing.illustrationWidth, height = spacing.illustrationHeight)
                    .clip(Theme.shapes.extraLarge),
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
                modifier = Modifier.widthIn(max = spacing.emptyTextMaxWidth),
            ) {
                Text(
                    text = stringResource(R.string.fs_no_templates_title),
                    role = TextRole.HEADLINE_MEDIUM,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.fs_no_templates_message),
                    role = TextRole.BODY_MEDIUM,
                    color = TextColor.ON_SURFACE_VARIANT,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
            Button(
                text = stringResource(R.string.fs_download_templates),
                onClick = onDownloadTemplates,
                icon = Icons.Download,
            )
        }
    }
}

@Composable
private fun SurveyCard(survey: Survey, onClick: () -> Unit) {
    val spacing = Theme.spacing
    val (tileColor, tileTint, tileIcon) = categoryTile(survey.category)
    val bordered = tileColor == SurfaceColor.SURFACE_VARIANT

    Card(
        variant = CardVariant.OUTLINED,
        shape = ShapeToken.LARGE,
        onClick = onClick,
        onClickLabel = stringResource(R.string.fs_survey_open, survey.locationName),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            Surface(
                color = tileColor,
                shape = ShapeToken.FULL,
                bordered = bordered,
                modifier = Modifier.size(spacing.tileMd),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        icon = tileIcon,
                        contentDescription = null,
                        tint = tileTint,
                        modifier = Modifier.size(spacing.iconMd),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        text = survey.locationName,
                        role = TextRole.TITLE_MEDIUM,
                        maxLines = 2,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = spacing.sm),
                    )
                    StatusPill(survey)
                }
                Text(
                    text = stringResource(
                        R.string.fs_category_line_format,
                        survey.sector,
                        stringResource(categoryLabelRes(survey.category)),
                    ),
                    role = TextRole.BODY_SMALL,
                    color = TextColor.ON_SURFACE_VARIANT,
                )
                Text(
                    text = stringResource(
                        R.string.fs_metric_line_format,
                        formatListTimestamp(survey.collectedAt),
                        survey.metricSummary,
                    ),
                    role = TextRole.LABEL_MEDIUM,
                    color = TextColor.ON_SURFACE_VARIANT,
                    tabularNums = true,
                )
            }
            Icon(
                icon = Icons.ArrowRight,
                contentDescription = null,
                tint = IconTint.ON_SURFACE_VARIANT,
                modifier = Modifier.size(spacing.iconSm),
            )
        }
    }
}

@Composable
private fun StatusPill(survey: Survey) {
    val spacing = Theme.spacing
    val (container, textColor) = when (survey.syncStatus) {
        SyncStatus.SYNCED -> SurfaceColor.SUCCESS_CONTAINER to TextColor.ON_SUCCESS_CONTAINER
        SyncStatus.PENDING -> SurfaceColor.WARNING_CONTAINER to TextColor.ON_WARNING_CONTAINER
        SyncStatus.DRAFT -> SurfaceColor.PRIMARY_CONTAINER to TextColor.ON_PRIMARY_CONTAINER
    }
    val label = when (survey.syncStatus) {
        SyncStatus.SYNCED -> stringResource(R.string.fs_status_synced)
        SyncStatus.PENDING -> if (survey.pendingCount > 0) {
            stringResource(R.string.fs_status_pending_count, survey.pendingCount)
        } else {
            stringResource(R.string.fs_status_pending)
        }
        SyncStatus.DRAFT -> stringResource(R.string.fs_status_draft)
    }
    Surface(color = container, shape = ShapeToken.FULL) {
        Text(
            text = label,
            role = TextRole.LABEL_MEDIUM,
            color = textColor,
            tabularNums = true,
            modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.micro),
        )
    }
}

private fun categoryLabelRes(category: SurveyCategory): Int = when (category) {
    SurveyCategory.FLORA -> R.string.fs_category_flora
    SurveyCategory.HYDROLOGY -> R.string.fs_category_hydrology
    SurveyCategory.FAUNA -> R.string.fs_category_fauna
    SurveyCategory.URBAN_MATRIX -> R.string.fs_category_urban
}

@Composable
private fun categoryTile(
    category: SurveyCategory,
): Triple<SurfaceColor, IconTint, Icons> = when (category) {
    SurveyCategory.FLORA -> Triple(
        SurfaceColor.TERTIARY_CONTAINER,
        IconTint.ON_TERTIARY_CONTAINER,
        Icons.Tag,
    )
    SurveyCategory.HYDROLOGY -> Triple(
        SurfaceColor.SECONDARY_CONTAINER,
        IconTint.ON_SECONDARY_CONTAINER,
        Icons.WaterDrop,
    )
    SurveyCategory.FAUNA -> Triple(
        SurfaceColor.PRIMARY_CONTAINER,
        IconTint.ON_PRIMARY_CONTAINER,
        Icons.HistoryEdu,
    )
    SurveyCategory.URBAN_MATRIX -> Triple(
        SurfaceColor.SURFACE_VARIANT,
        IconTint.ON_SURFACE,
        Icons.Location,
    )
}

@Preview(showBackground = true, widthDp = 390, heightDp = 760)
@Composable
private fun SurveysPreview() {
    Theme {
        val sample = Survey(
            id = "sv-104",
            locationName = "Canopy Density Transect 4A",
            category = SurveyCategory.FLORA,
            sector = "Grid Sector 4, Phase 2",
            collectedAt = Instant.parse("2026-12-09T14:22:00Z"),
            syncStatus = SyncStatus.PENDING,
            pendingCount = 12,
            metricSummary = "3.4ha",
        )
        SurveysContent(
            state = SurveysUiState(
                isLoading = false,
                templatesDownloaded = true,
                surveys = listOf(sample),
            ),
            onQueryChange = {},
            onFilterChange = {},
            onToggleSort = {},
            onDownloadTemplates = {},
            onRetry = {},
            onOpenNewSurvey = {},
            onOpenDetail = {},
            onExportAll = {},
        )
    }
}
