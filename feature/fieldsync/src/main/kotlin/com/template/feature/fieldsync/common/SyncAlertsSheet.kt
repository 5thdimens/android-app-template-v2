package com.template.feature.fieldsync.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import com.template.feature.fieldsync.R
import com.template.uikit.component.Icon
import com.template.uikit.component.IconTint
import com.template.uikit.component.ModalBottomSheet
import com.template.uikit.component.Surface
import com.template.uikit.component.SurfaceColor
import com.template.uikit.component.Text
import com.template.uikit.component.TextColor
import com.template.uikit.component.TextRole
import com.template.uikit.component.rememberBottomSheetState
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme

/**
 * Sector sync status + account actions, opened from the top-bar bell on
 * Surveys / Guidelines / Submission Detail. Written fresh on the ui-kit
 * [ModalBottomSheet] wrapper (the stitch1 `FieldAlertsSheet` component
 * was not ported — only its copy and behaviour are reproduced).
 */
@Composable
fun SyncAlertsSheet(
    sessionEmail: String,
    pendingCount: Int,
    onDismiss: () -> Unit,
    onSyncPending: () -> Unit,
    onClearTemplates: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSettings: (() -> Unit)? = null,
) {
    val spacing = Theme.spacing
    val statusColors = Theme.statusColors
    val sheetState = rememberBottomSheetState()
    LaunchedEffect(Unit) { sheetState.show() }

    ModalBottomSheet(
        state = sheetState,
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.lg)
                .padding(bottom = spacing.xl),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            Text(
                text = stringResource(R.string.fs_alerts_title),
                role = TextRole.HEADLINE_MEDIUM,
            )
            if (sessionEmail.isNotBlank()) {
                Text(
                    text = stringResource(R.string.fs_alerts_signed_in, sessionEmail),
                    role = TextRole.BODY_SMALL,
                    color = TextColor.ON_SURFACE_VARIANT,
                )
            }

            val hasPending = pendingCount > 0
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Theme.shapes.medium)
                    .background(
                        if (hasPending) statusColors.warningContainer
                        else statusColors.successContainer,
                    ),
            ) {
                Row(
                    modifier = Modifier.padding(spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    Icon(
                        icon = if (hasPending) Icons.CloudSync else Icons.CheckCircle,
                        contentDescription = null,
                        tint = if (hasPending) {
                            IconTint.ON_WARNING_CONTAINER
                        } else {
                            IconTint.ON_SUCCESS_CONTAINER
                        },
                    )
                    Text(
                        text = if (hasPending) {
                            stringResource(R.string.fs_alerts_pending, pendingCount)
                        } else {
                            stringResource(R.string.fs_alerts_synced)
                        },
                        role = TextRole.BODY_MEDIUM,
                        color = if (hasPending) {
                            TextColor.ON_WARNING_CONTAINER
                        } else {
                            TextColor.ON_SUCCESS_CONTAINER
                        },
                    )
                }
            }

            if (hasPending) {
                SheetActionRow(
                    icon = Icons.CloudSync,
                    title = stringResource(R.string.fs_alerts_sync_title),
                    subtitle = stringResource(R.string.fs_alerts_sync_subtitle),
                    onClick = {
                        onSyncPending()
                        onDismiss()
                    },
                )
            }
            SheetActionRow(
                icon = Icons.DeleteSweep,
                title = stringResource(R.string.fs_alerts_clear_title),
                subtitle = stringResource(R.string.fs_alerts_clear_subtitle),
                onClick = {
                    onClearTemplates()
                    onDismiss()
                },
            )
            if (onOpenSettings != null) {
                SheetActionRow(
                    icon = Icons.Settings,
                    title = stringResource(R.string.fs_alerts_settings_title),
                    subtitle = stringResource(R.string.fs_alerts_settings_subtitle),
                    onClick = {
                        onOpenSettings()
                        onDismiss()
                    },
                )
            }
            SheetActionRow(
                icon = Icons.Logout,
                title = stringResource(R.string.fs_alerts_signout_title),
                subtitle = stringResource(R.string.fs_alerts_signout_subtitle),
                onClick = {
                    onSignOut()
                    onDismiss()
                },
            )
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: Icons,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val spacing = Theme.spacing
    Surface(
        color = SurfaceColor.SURFACE_VARIANT,
        shape = com.template.uikit.theme.ShapeToken.MEDIUM,
        bordered = true,
        modifier = Modifier
            .fillMaxWidth()
            .clip(Theme.shapes.medium)
            .semantics(mergeDescendants = true) { role = Role.Button }
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            // Decorative: the title text below already names the row;
            // a content description here made TalkBack read it twice.
            Icon(icon = icon, contentDescription = null, tint = IconTint.ON_SURFACE)
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, role = TextRole.TITLE_MEDIUM)
                Text(
                    text = subtitle,
                    role = TextRole.BODY_SMALL,
                    color = TextColor.ON_SURFACE_VARIANT,
                )
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 300)
@Composable
private fun SyncAlertsSheetPreview() {
    Theme {
        SyncAlertsSheet(
            sessionEmail = "elena@example.com",
            pendingCount = 3,
            onDismiss = {},
            onSyncPending = {},
            onClearTemplates = {},
            onSignOut = {},
        )
    }
}
