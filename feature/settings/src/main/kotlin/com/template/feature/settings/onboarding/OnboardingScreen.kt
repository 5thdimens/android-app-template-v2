package com.template.feature.settings.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.template.feature.settings.R
import com.template.uikit.component.Button
import com.template.uikit.component.ButtonVariant
import com.template.uikit.component.MaxWidthContainer
import com.template.uikit.component.Scaffold
import com.template.uikit.component.Text
import com.template.uikit.component.TextColor
import com.template.uikit.component.TextRole
import com.template.uikit.theme.Theme

private val PAGE_TITLES = intArrayOf(
    R.string.onboarding_page1_title,
    R.string.onboarding_page2_title,
    R.string.onboarding_page3_title,
)

private val PAGE_BODIES = intArrayOf(
    R.string.onboarding_page1_body,
    R.string.onboarding_page2_body,
    R.string.onboarding_page3_body,
)

/**
 * First-run onboarding: three short pages with Back/Next, Skip, and a
 * final "Get started". [onFinished] fires only after the completion flag is
 * persisted, so the host can route away (first run) or pop back (replay).
 */
@Composable
fun OnboardingScreen(
    viewModel: OnboardingViewModel,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.finished) {
        if (state.finished) {
            viewModel.onFinishedNavigated()
            onFinished()
        }
    }

    val spacing = Theme.spacing
    val page = state.page
    Scaffold(
        modifier = modifier,
        title = stringResource(R.string.onboarding_title),
        actions = {
            Button(
                text = stringResource(R.string.onboarding_skip),
                onClick = viewModel::onSkip,
                variant = ButtonVariant.TEXT,
                enabled = !state.saving,
                modifier = Modifier.testTag("onboarding_skip_button"),
            )
        },
    ) { innerPadding ->
        MaxWidthContainer(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = spacing.lg, vertical = spacing.lg),
                verticalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                Text(
                    text = stringResource(R.string.onboarding_step, page + 1, OnboardingViewModel.PAGE_COUNT),
                    role = TextRole.LABEL_LARGE,
                    color = TextColor.ON_SURFACE_VARIANT,
                    modifier = Modifier.testTag("onboarding_step"),
                )
                Text(
                    text = stringResource(PAGE_TITLES[page]),
                    role = TextRole.HEADLINE_SMALL,
                    modifier = Modifier.testTag("onboarding_title"),
                )
                Text(
                    text = stringResource(PAGE_BODIES[page]),
                    role = TextRole.BODY_LARGE,
                    color = TextColor.ON_SURFACE_VARIANT,
                    modifier = Modifier.testTag("onboarding_body"),
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = spacing.lg),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    Button(
                        text = stringResource(R.string.onboarding_back),
                        onClick = viewModel::onBack,
                        variant = ButtonVariant.OUTLINED,
                        enabled = !state.isFirstPage && !state.saving,
                        modifier = Modifier.testTag("onboarding_back_button"),
                    )
                    Button(
                        text = stringResource(
                            if (state.isLastPage) R.string.onboarding_get_started else R.string.onboarding_next,
                        ),
                        onClick = viewModel::onNext,
                        enabled = !state.saving,
                        modifier = Modifier.testTag("onboarding_next_button"),
                    )
                }
            }
        }
    }
}
