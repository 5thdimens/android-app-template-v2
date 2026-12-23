package com.template.feature.fieldsync.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.template.core.notifications.LocalNotificationCenter
import com.template.core.notifications.UiText
import com.template.domain.settings.model.ThemeId
import com.template.domain.settings.model.ThemeMode
import com.template.feature.fieldsync.R
import com.template.uikit.component.AppearanceSection
import com.template.uikit.component.Button
import com.template.uikit.component.Card
import com.template.uikit.component.CardVariant
import com.template.uikit.component.ImeAction
import com.template.uikit.component.Icon
import com.template.uikit.component.IconTint
import com.template.uikit.component.KeyboardType
import com.template.uikit.component.Text
import com.template.uikit.component.TextColor
import com.template.uikit.component.TextField
import com.template.uikit.component.TextRole
import com.template.uikit.theme.Icons
import com.template.uikit.theme.ShapeToken
import com.template.uikit.theme.Theme
import kotlinx.coroutines.launch

@Composable
fun SignInScreen(
    viewModel: SignInViewModel,
    onSignedIn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(state.signedIn) {
        if (state.signedIn) onSignedIn()
    }

    // No Scaffold, matching the original Breeze SignInScreen: the
    // content Box owns its insets via safeDrawingPadding (a Scaffold
    // would add the system-bar insets a second time via innerPadding).
    SignInContent(
        state = state,
        onEmailChange = viewModel::onEmailChange,
        onPasswordChange = viewModel::onPasswordChange,
        onCollectorNameChange = viewModel::onCollectorNameChange,
        onTogglePasswordVisibility = viewModel::onTogglePasswordVisibility,
        onToggleAuthMode = viewModel::onToggleAuthMode,
        onSubmit = viewModel::onSubmit,
        onThemeModeChange = viewModel::onThemeModeChange,
        onThemeIdChange = viewModel::onThemeIdChange,
        modifier = modifier.fillMaxSize(),
    )
}

/**
 * Stitch Sign In composition: centred 24dp card (max 420dp) on the page,
 * 56dp primary-soft sparkle disc, centred headline/subtitle, labelled
 * fields with a single inline error line, coral pill submit, and the
 * annotated sign-in/create-account mode toggle. Create mode reveals the
 * collector-name field and hides the forgot-password link.
 */
@Composable
private fun SignInContent(
    state: SignInUiState,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onCollectorNameChange: (String) -> Unit,
    onTogglePasswordVisibility: () -> Unit,
    onToggleAuthMode: () -> Unit,
    onSubmit: () -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit = {},
    onThemeIdChange: (ThemeId) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val spacing = Theme.spacing
    val notifier = LocalNotificationCenter.current
    val scope = rememberCoroutineScope()
    val forgotEmail = state.email.ifBlank {
        stringResource(R.string.fs_forgot_dialog_fallback_email)
    }

    // In-flight guard: rapid taps must not stack duplicate dialogs.
    var forgotInFlight by remember { mutableStateOf(false) }

    fun showForgotDialog() {
        if (forgotInFlight) return
        val center = notifier ?: return
        forgotInFlight = true
        scope.launch {
            try {
                center.alertDialog(
                    title = UiText.Res(R.string.fs_forgot_dialog_title),
                    message = UiText.Res(R.string.fs_forgot_dialog_message, forgotEmail),
                    confirmLabel = UiText.Res(R.string.fs_dialog_ok),
                )
            } finally {
                forgotInFlight = false
            }
        }
    }

    Box(
        modifier = modifier
            .background(Theme.colors.background)
            .safeDrawingPadding()
            // Shrink the viewport above the IME (pass 65, API 37 E2E):
            // safeDrawing excludes the IME inset, so without this the
            // card's lower half (Sign in button) sits under the keyboard
            // and outside the visible scroll region. The content remains
            // scrollable within the shrunken viewport.
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = spacing.pageMargin, vertical = spacing.xl),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            variant = CardVariant.OUTLINED,
            shape = ShapeToken.EXTRA_LARGE,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = spacing.authCardMaxWidth),
        ) {
            Column(
                modifier = Modifier.padding(spacing.xl),
                verticalArrangement = Arrangement.spacedBy(spacing.xl),
            ) {
                // Auth header
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(
                        modifier = Modifier
                            .size(spacing.tileLg)
                            .clip(CircleShape)
                            .background(Theme.colors.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            icon = Icons.AutoAwesome,
                            contentDescription = null,
                            tint = IconTint.ON_PRIMARY_CONTAINER,
                            modifier = Modifier.size(spacing.section),
                        )
                    }
                    Text(
                        text = stringResource(
                            if (state.isCreateAccountMode) {
                                R.string.fs_create_account_title
                            } else {
                                R.string.fs_signin_hero
                            },
                        ),
                        role = TextRole.HEADLINE_MEDIUM,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    Text(
                        text = stringResource(R.string.fs_signin_subtitle),
                        role = TextRole.BODY_MEDIUM,
                        color = TextColor.ON_SURFACE_VARIANT,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }

                // Auth form
                Column(verticalArrangement = Arrangement.spacedBy(spacing.lg)) {
                    if (state.isCreateAccountMode) {
                        Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                            Text(
                                text = stringResource(R.string.fs_collector_name_label),
                                role = TextRole.LABEL_MEDIUM,
                            )
                            TextField(
                                value = state.collectorName,
                                onValueChange = onCollectorNameChange,
                                enabled = !state.isSubmitting,
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = stringResource(R.string.fs_collector_name_placeholder),
                                isError = state.collectorNameError,
                                imeAction = ImeAction.NEXT,
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                        Text(
                            text = stringResource(R.string.fs_email_label),
                            role = TextRole.LABEL_MEDIUM,
                        )
                        TextField(
                            value = state.email,
                            onValueChange = onEmailChange,
                            enabled = !state.isSubmitting,
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = stringResource(R.string.fs_email_placeholder),
                            isError = state.emailError,
                            keyboardType = KeyboardType.EMAIL,
                            imeAction = ImeAction.NEXT,
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                        Text(
                            text = stringResource(R.string.fs_password_label),
                            role = TextRole.LABEL_MEDIUM,
                        )
                        TextField(
                            value = state.password,
                            onValueChange = onPasswordChange,
                            enabled = !state.isSubmitting,
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = stringResource(R.string.fs_password_placeholder),
                            isError = state.passwordError,
                            trailingIcon = if (state.passwordVisible) {
                                Icons.VisibilityOff
                            } else {
                                Icons.Visibility
                            },
                            trailingIconContentDescription = stringResource(
                                if (state.passwordVisible) {
                                    R.string.fs_password_hide
                                } else {
                                    R.string.fs_password_show
                                },
                            ),
                            trailingIconOnClick = onTogglePasswordVisibility,
                            isPassword = true,
                            passwordVisible = state.passwordVisible,
                            keyboardType = KeyboardType.PASSWORD,
                            imeAction = ImeAction.DONE,
                            onImeAction = onSubmit,
                        )
                        if (!state.isCreateAccountMode) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                Text(
                                    text = stringResource(R.string.fs_forgot_password),
                                    role = TextRole.LABEL_MEDIUM,
                                    color = TextColor.ON_PRIMARY_CONTAINER,
                                    modifier = Modifier
                                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                                        .defaultMinSize(minHeight = spacing.fieldHeight)
                                        .clickable(
                                            enabled = !state.isSubmitting,
                                            role = Role.Button,
                                        ) { showForgotDialog() }
                                        .padding(horizontal = spacing.xs, vertical = spacing.xs),
                                )
                            }
                        }
                    }

                    when (state.firstError) {
                        SignInFieldError.EMAIL -> Text(
                            text = stringResource(R.string.fs_error_invalid_email),
                            role = TextRole.BODY_SMALL,
                            color = TextColor.ERROR,
                        )
                        SignInFieldError.PASSWORD -> Text(
                            text = stringResource(R.string.fs_error_short_password),
                            role = TextRole.BODY_SMALL,
                            color = TextColor.ERROR,
                        )
                        SignInFieldError.COLLECTOR_NAME -> Text(
                            text = stringResource(R.string.fs_error_collector_name),
                            role = TextRole.BODY_SMALL,
                            color = TextColor.ERROR,
                        )
                        null -> Unit
                    }

                    Button(
                        text = stringResource(
                            if (state.isCreateAccountMode) {
                                R.string.fs_create_account_action
                            } else {
                                R.string.fs_sign_in
                            },
                        ),
                        onClick = onSubmit,
                        enabled = !state.isSubmitting,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // Mode toggle: ink-2 prompt + semibold ink action.
                Row(
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val prompt = buildAnnotatedString {
                        withStyle(SpanStyle(color = Theme.colors.onSurfaceVariant)) {
                            append(
                                stringResource(
                                    if (state.isCreateAccountMode) {
                                        R.string.fs_already_assigned
                                    } else {
                                        R.string.fs_no_account
                                    },
                                ) + " ",
                            )
                        }
                        withStyle(
                            SpanStyle(
                                color = Theme.colors.onSurface,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        ) {
                            append(
                                stringResource(
                                    if (state.isCreateAccountMode) {
                                        R.string.fs_sign_in
                                    } else {
                                        R.string.fs_create_account
                                    },
                                ),
                            )
                        }
                    }
                    Text(
                        text = prompt,
                        role = TextRole.BODY_SMALL,
                        modifier = Modifier
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                            .defaultMinSize(minHeight = spacing.fieldHeight)
                            // Frozen while submitting: flipping mode
                            // mid-flight would swap the form context under
                            // the in-flight sign-in (VM captured mode at
                            // submit time) and clear its errors.
                            .clickable(enabled = !state.isSubmitting, role = Role.Button) {
                                onToggleAuthMode()
                            }
                            .padding(horizontal = spacing.sm, vertical = spacing.gapXs),
                    )
                }

                // Appearance switcher (also in Settings): persisted
                // mode + design theme, applied immediately by the shell
                // so the whole login page re-renders in the new theme.
                // Frozen while submitting, like the rest of the form.
                AppearanceSection(
                    title = stringResource(R.string.fs_appearance_title),
                    modeOptions = listOf(
                        stringResource(R.string.fs_theme_system),
                        stringResource(R.string.fs_theme_light),
                        stringResource(R.string.fs_theme_dark),
                    ),
                    selectedModeIndex = state.themeMode.ordinal,
                    onModeSelect = { index ->
                        onThemeModeChange(ThemeMode.entries[index])
                    },
                    designThemeTitle = stringResource(R.string.fs_design_theme_title),
                    themeOptions = ThemeId.entries.map { themeId ->
                        stringResource(
                            when (themeId) {
                                ThemeId.BREEZE -> R.string.fs_theme_breeze
                            },
                        )
                    },
                    selectedThemeIndex = state.themeId.ordinal,
                    onThemeSelect = { index ->
                        onThemeIdChange(ThemeId.entries[index])
                    },
                    enabled = !state.isSubmitting,
                    modeTestTag = "signin_theme_mode_segmented",
                    themeTestTag = "signin_theme_id_segmented",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

}

@Preview(showBackground = true, widthDp = 390, heightDp = 760)
@Composable
private fun SignInPreview() {
    Theme {
        SignInContent(
            state = SignInUiState(),
            onEmailChange = {},
            onPasswordChange = {},
            onCollectorNameChange = {},
            onTogglePasswordVisibility = {},
            onToggleAuthMode = {},
            onSubmit = {},
        )
    }
}
