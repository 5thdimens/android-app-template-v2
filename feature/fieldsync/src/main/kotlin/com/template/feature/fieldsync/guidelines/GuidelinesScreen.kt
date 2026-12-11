package com.template.feature.fieldsync.guidelines

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.template.feature.fieldsync.R
import com.template.feature.fieldsync.common.FieldsyncBottomBar
import com.template.feature.fieldsync.common.TAB_GUIDELINES
import com.template.feature.fieldsync.common.surveyErrorKeyToRes
import com.template.uikit.component.Card
import com.template.uikit.component.CardVariant
import com.template.uikit.component.CircleIconButton
import com.template.uikit.component.Icon
import com.template.uikit.component.IconTint
import com.template.uikit.component.Scaffold
import com.template.uikit.component.SearchField
import com.template.uikit.component.Surface
import com.template.uikit.component.SurfaceColor
import com.template.uikit.component.Text
import com.template.uikit.component.TextColor
import com.template.uikit.component.TextRole
import com.template.uikit.component.TopAppBarVariant
import com.template.uikit.component.rememberSnackbarHostState
import com.template.uikit.theme.Icons
import com.template.uikit.theme.ShapeToken
import com.template.uikit.theme.Theme

@Composable
fun GuidelinesScreen(
    viewModel: GuidelinesViewModel,
    onSelectTab: (Int) -> Unit,
    onSignedOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = rememberSnackbarHostState()
    var showAlertsSheet by rememberSaveable { mutableStateOf(false) }

    val errorText = state.errorKey?.let {
        stringResource(surveyErrorKeyToRes(it))
    }
    LaunchedEffect(state.errorSeq) {
        if (errorText != null) {
            snackbarHostState.show(errorText)
            viewModel.onErrorShown()
        }
    }

    Scaffold(
        modifier = modifier,
        title = stringResource(R.string.fs_guidelines_title),
        topAppBarVariant = TopAppBarVariant.LARGE,
        snackbarHostState = snackbarHostState,
        actions = {
            CircleIconButton(
                onClick = viewModel::onToggleSearch,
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
            FieldsyncBottomBar(selectedIndex = TAB_GUIDELINES, onSelectTab = onSelectTab)
        },
    ) { innerPadding ->
        GuidelinesContent(
            query = state.query,
            showSearch = state.showSearch,
            onQueryChange = viewModel::onQueryChange,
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
        )
    }
}

private data class Sop(
    val icon: Icons,
    val tileColor: SurfaceColor,
    val tileTint: IconTint,
    @StringRes val codeRes: Int,
    @StringRes val titleRes: Int,
    @StringRes val bodyRes: Int,
)

private val SOPS = listOf(
    Sop(
        icon = Icons.MyLocation,
        tileColor = SurfaceColor.PRIMARY_CONTAINER,
        tileTint = IconTint.ON_PRIMARY_CONTAINER,
        codeRes = R.string.fs_sop01_label,
        titleRes = R.string.fs_sop01_title,
        bodyRes = R.string.fs_sop01_body,
    ),
    Sop(
        icon = Icons.HealthAndSafety,
        tileColor = SurfaceColor.SECONDARY_CONTAINER,
        tileTint = IconTint.ON_SECONDARY_CONTAINER,
        codeRes = R.string.fs_sop02_label,
        titleRes = R.string.fs_sop02_title,
        bodyRes = R.string.fs_sop02_body,
    ),
    Sop(
        icon = Icons.CloudSync,
        tileColor = SurfaceColor.TERTIARY_CONTAINER,
        tileTint = IconTint.ON_TERTIARY_CONTAINER,
        codeRes = R.string.fs_sop03_label,
        titleRes = R.string.fs_sop03_title,
        bodyRes = R.string.fs_sop03_body,
    ),
)

private val COMPLIANCE_RULES = listOf(
    R.string.fs_compliance_1,
    R.string.fs_compliance_2,
    R.string.fs_compliance_3,
)

@Composable
private fun GuidelinesContent(
    query: String = "",
    showSearch: Boolean = false,
    onQueryChange: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val spacing = Theme.spacing
    val searchFocusRequester = remember { FocusRequester() }
    LaunchedEffect(showSearch) {
        if (showSearch) runCatching { searchFocusRequester.requestFocus() }
    }

    // Filtered in-screen (static content); matching mirrors stitch:
    // SOP title/body/code and compliance rule copy, case-insensitive.
    val trimmed = query.trim()
    fun matches(text: String) = trimmed.isEmpty() || text.contains(trimmed, ignoreCase = true)
    val sopTexts = SOPS.map { sop ->
        Triple(stringResource(sop.titleRes), stringResource(sop.bodyRes), stringResource(sop.codeRes))
    }
    val filteredSops = SOPS.filterIndexed { index, _ ->
        val (title, body, code) = sopTexts[index]
        matches(title) || matches(body) || matches(code)
    }
    val ruleTexts = COMPLIANCE_RULES.map { stringResource(it) }
    val filteredRules = COMPLIANCE_RULES.filterIndexed { index, _ -> matches(ruleTexts[index]) }

    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = modifier,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp),
            contentPadding = PaddingValues(
                start = spacing.pageMargin,
                end = spacing.pageMargin,
                top = spacing.sm,
                bottom = spacing.xl,
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.gapSm),
        ) {
            if (showSearch) {
                item {
                    SearchField(
                        query = query,
                        onQueryChange = onQueryChange,
                        placeholder = stringResource(R.string.fs_guidelines_search_hint),
                        focusRequester = searchFocusRequester,
                        clearContentDescription = stringResource(R.string.fs_clear_search),
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
            }
            items(filteredSops.size) { index ->
                SopCard(filteredSops[index])
            }
            if (filteredRules.isNotEmpty()) {
                item {
                    Surface(
                        color = SurfaceColor.SURFACE_VARIANT,
                        shape = ShapeToken.LARGE,
                        bordered = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = spacing.xs),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(spacing.md),
                            modifier = Modifier.padding(spacing.lg),
                        ) {
                            Text(
                                text = stringResource(R.string.fs_compliance_title),
                                role = TextRole.TITLE_MEDIUM,
                            )
                            filteredRules.forEach { ruleRes ->
                                ComplianceRow(textRes = ruleRes)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SopCard(sop: Sop) {
    val spacing = Theme.spacing
    Card(variant = CardVariant.OUTLINED, shape = ShapeToken.LARGE, modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(spacing.lg),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = spacing.sm),
                ) {
                    Surface(
                        color = sop.tileColor,
                        shape = ShapeToken.FULL,
                        modifier = Modifier.size(spacing.tileSm),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                icon = sop.icon,
                                contentDescription = stringResource(sop.titleRes),
                                tint = sop.tileTint,
                                modifier = Modifier.size(spacing.iconSm),
                            )
                        }
                    }
                    Text(
                        text = stringResource(sop.titleRes),
                        role = TextRole.TITLE_MEDIUM,
                    )
                }
                Surface(
                    color = SurfaceColor.SURFACE_VARIANT,
                    shape = ShapeToken.FULL,
                    bordered = true,
                ) {
                    Text(
                        text = stringResource(sop.codeRes),
                        role = TextRole.LABEL_SMALL,
                        color = TextColor.ON_SURFACE_VARIANT,
                        modifier = Modifier.padding(
                            horizontal = spacing.sm,
                            vertical = spacing.xs,
                        ),
                    )
                }
            }
            Text(
                text = stringResource(sop.bodyRes),
                role = TextRole.BODY_MEDIUM,
                color = TextColor.ON_SURFACE_VARIANT,
            )
        }
    }
}

@Composable
private fun ComplianceRow(@StringRes textRes: Int) {
    val spacing = Theme.spacing
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(
            icon = Icons.CheckCircleOutlined,
            contentDescription = null,
            tint = IconTint.ON_PRIMARY_CONTAINER,
            modifier = Modifier
                .padding(top = spacing.micro)
                .size(spacing.iconMd),
        )
        Text(
            text = stringResource(textRes),
            role = TextRole.BODY_MEDIUM,
        )
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 760)
@Composable
private fun GuidelinesPreview() {
    Theme {
        GuidelinesContent()
    }
}
