package com.template.uikit.component

import androidx.compose.runtime.Composable

/**
 * Generic rationale dialog for runtime permissions.
 * Copy is supplied by the caller (feature strings); this component owns only
 * presentation. Shown *before* the system permission prompt so the user
 * knows why access is being requested.
 *
 * Thin delegate over [ConfirmDialog] kept for existing callers; new
 * code should use `ConfirmDialog` directly.
 */
@Composable
fun PermissionRationaleDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String? = null,
    confirmEnabled: Boolean = true,
    dismissEnabled: Boolean = true,
    dismissOnBackPress: Boolean = true,
    dismissOnClickOutside: Boolean = true,
) {
    ConfirmDialog(
        title = title,
        message = message,
        confirmLabel = confirmLabel,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        dismissLabel = dismissLabel,
        confirmEnabled = confirmEnabled,
        dismissEnabled = dismissEnabled,
        dismissOnBackPress = dismissOnBackPress,
        dismissOnClickOutside = dismissOnClickOutside,
    )
}
