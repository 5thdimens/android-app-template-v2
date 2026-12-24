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
import com.template.uikit.theme.Icons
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
    onOpenDiagnostics: (() -> Unit)? = null,
    onReplayOnboarding: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val spacing = Theme.spacing
    val notifier = LocalNotificationCenter.current

    // One-shot save errors: the ViewModel owns the signal and its
    // consumption, so rotation neither replays nor drops it, and a process
    // death (fresh VM) cannot leave a restored high-water mark suppressing
    // later errors.
    LaunchedEffect(state.saveErrorPending) {
        if (state.saveErrorPending) {
            notifier?.snackbar(
                UiText.Res(R.string.settings_save_error),
                severity = NotificationSeverity.ERROR,
            )
            viewModel.onSaveErrorShown()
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
                                // Derived from entries (like ThemeId below):
                                // reordering/adding a ThemeMode can never
                                // silently mislabel a segment.
                                modeOptions = ThemeMode.entries.map { mode ->
                                    stringResource(
                                        when (mode) {
                                            ThemeMode.SYSTEM -> R.string.settings_theme_system
                                            ThemeMode.LIGHT -> R.string.settings_theme_light
                                            ThemeMode.DARK -> R.string.settings_theme_dark
                                        },
                                    )
                                },
                                selectedModeIndex = ThemeMode.entries.indexOf(state.themeMode),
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
                                selectedThemeIndex = ThemeId.entries.indexOf(state.themeId),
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
                                onClick = onReplayOnboarding,
                                variant = ButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .padding(top = spacing.md)
                                    .testTag("restart_onboarding_button"),
                            )
                        }
                    }
                }

                if (onOpenDiagnostics != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                        SectionHeader(title = stringResource(R.string.settings_diagnostics_title))
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(spacing.md)) {
                                Text(
                                    text = stringResource(R.string.settings_diagnostics_supporting),
                                    role = TextRole.BODY_MEDIUM,
                                    color = TextColor.ON_SURFACE_VARIANT,
                                )
                                Button(
                                    text = stringResource(R.string.settings_diagnostics_open),
                                    onClick = onOpenDiagnostics,
                                    variant = ButtonVariant.OUTLINED,
                                    icon = Icons.Build,
                                    modifier = Modifier
                                        .padding(top = spacing.md)
                                        .testTag("open_diagnostics_button"),
                                )
                            }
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
