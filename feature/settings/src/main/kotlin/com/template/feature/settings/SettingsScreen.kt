package com.template.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.template.core.notifications.LocalNotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.UiText
import com.template.domain.settings.model.ThemeId
import com.template.domain.settings.model.ThemeMode
import com.template.uikit.component.AppearanceSection
import com.template.uikit.component.Button
import com.template.uikit.component.ButtonVariant
import com.template.uikit.component.Card
import com.template.uikit.component.MaxWidthContainer
import com.template.uikit.component.Scaffold
import com.template.uikit.component.SectionHeader
import com.template.uikit.component.Text
import com.template.uikit.component.TextColor
import com.template.uikit.component.TextRole
import com.template.uikit.theme.Theme

/**
 * Settings screen: appearance (persisted theme mode) and onboarding state.
 * Passive UI — every action forwards to [SettingsViewModel]; the persisted
 * preferences flow drives [SettingsUiState].
 */
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val spacing = Theme.spacing
    val notifier = LocalNotificationCenter.current

    // One-shot save errors only (seq-keyed, rotation-safe): saveable so a
    // config change does not reset the marker and replay the snackbar.
    var shownSeq by rememberSaveable { mutableIntStateOf(-1) }
    LaunchedEffect(state.saveErrorSeq) {
        if (state.saveErrorSeq > shownSeq && state.saveErrorSeq > 0) {
            shownSeq = state.saveErrorSeq
            notifier?.snackbar(
                UiText.Res(R.string.settings_save_error),
                severity = NotificationSeverity.ERROR,
            )
        }
    }

    Scaffold(
        modifier = modifier,
        title = stringResource(R.string.settings_title),
        onBack = onBack,
        backContentDescription = stringResource(R.string.settings_back_content_description),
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
                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    SectionHeader(
                        title = stringResource(R.string.settings_appearance_title),
                        supportingText = stringResource(R.string.settings_appearance_supporting),
                    )
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(spacing.md)) {
                            AppearanceSection(
                                modeOptions = listOf(
                                    stringResource(R.string.settings_theme_system),
                                    stringResource(R.string.settings_theme_light),
                                    stringResource(R.string.settings_theme_dark),
                                ),
                                selectedModeIndex = state.themeMode.ordinal,
                                onModeSelect = { index ->
                                    viewModel.onThemeModeChange(ThemeMode.entries[index])
                                },
                                designThemeTitle = stringResource(R.string.settings_design_theme_title),
                                themeOptions = ThemeId.entries.map { themeId ->
                                    stringResource(
                                        when (themeId) {
                                            ThemeId.BREEZE -> R.string.settings_theme_breeze
                                        },
                                    )
                                },
                                selectedThemeIndex = state.themeId.ordinal,
                                onThemeSelect = { index ->
                                    viewModel.onThemeIdChange(ThemeId.entries[index])
                                },
                                modeTestTag = "theme_mode_segmented",
                                themeTestTag = "theme_id_segmented",
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    SectionHeader(title = stringResource(R.string.settings_onboarding_title))
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(spacing.md)) {
                            Text(
                                text = stringResource(
                                    if (state.onboardingCompleted) {
                                        R.string.settings_onboarding_completed
                                    } else {
                                        R.string.settings_onboarding_pending
                                    },
                                ),
                                role = TextRole.BODY_MEDIUM,
                                color = TextColor.ON_SURFACE_VARIANT,
                            )
                            Button(
                                text = stringResource(R.string.settings_onboarding_restart),
                                onClick = viewModel::onRestartOnboarding,
                                variant = ButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .padding(top = spacing.md)
                                    .testTag("restart_onboarding_button"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsScreenPreview() {
    Theme {
        // Preview only renders chrome; the real screen is VM-driven.
        Scaffold(title = "Settings", onBack = {}) { innerPadding ->
            Text(
                text = "Appearance",
                role = TextRole.TITLE_MEDIUM,
                modifier = Modifier.padding(innerPadding),
            )
        }
    }
}
