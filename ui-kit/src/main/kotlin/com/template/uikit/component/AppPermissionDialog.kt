package com.template.uikit.component

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

/**
 * Generic rationale dialog for runtime permissions.
 * Copy is supplied by the caller (feature strings); this component owns only
 * presentation. Shown *before* the system permission prompt so the user
 * knows why access is being requested.
 */
@Composable
fun AppPermissionRationaleDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onConfirm) {
                Text(confirmLabel)
            }
        },
        dismissButton = dismissLabel?.let { label ->
            {
                androidx.compose.material3.TextButton(onClick = onDismiss) {
                    Text(label)
                }
            }
        },
    )
}
