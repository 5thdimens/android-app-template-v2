package com.template.uikit.component

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme

/**
 * Labelled form-field wrapper (stitch form pattern): label-medium label
 * (with an optional right-aligned qualifier such as "Optional"), the
 * field itself, then the body-small helper line — error-coloured when
 * [isError]. Screens compose their inputs inside; this owns only rhythm.
 */
@Composable
fun FormField(
    label: String,
    modifier: Modifier = Modifier,
    helperText: String? = null,
    isError: Boolean = false,
    enabled: Boolean = true,
    optionalLabel: String? = null,
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Theme.spacing.xs)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                role = TextRole.LABEL_MEDIUM,
                color = if (enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
            )
            if (optionalLabel != null) {
                Text(
                    text = optionalLabel,
                    role = TextRole.BODY_SMALL,
                    color = TextColor.ON_SURFACE_VARIANT,
                )
            }
        }
        content()
        if (helperText != null) {
            Text(
                text = helperText,
                role = TextRole.BODY_SMALL,
                color = if (isError) TextColor.ERROR else TextColor.ON_SURFACE_VARIANT,
            )
        }
    }
}

/**
 * Attachment field chrome shared by [ImageField] and [FileField].
 * Deliberately the same [FieldShell] as every other form field (idle
 * surface-3 fill, lifted surface-2 fill + 1.5dp primary outline once
 * attached) — no dashed dropzone outline.
 */
@Composable
private fun DropzoneShell(
    attached: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    FieldShell(
        modifier = modifier,
        active = attached && enabled,
        enabled = enabled,
    ) {
        Column(
            // 7dp vertical rhythm (spacing.labelGap); horizontal insets use tokens.
            verticalArrangement = Arrangement.spacedBy(Theme.spacing.labelGap),
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = Theme.spacing.md,
                    end = Theme.spacing.md,
                    top = Theme.spacing.md,
                    bottom = Theme.spacing.labelGap,
                ),
            content = content,
        )
    }
}

@Composable
private fun DropzoneHeader(
    icon: Icons,
    title: String,
    subtitle: String,
    enabled: Boolean = true,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Theme.spacing.md),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(Theme.spacing.tileSm)
                .clip(CircleShape)
                .background(
                    if (enabled) Theme.colors.primaryContainer else Theme.colors.surfaceVariant,
                ),
        ) {
            Icon(
                icon = icon,
                contentDescription = null,
                tint = if (enabled) IconTint.ON_PRIMARY_CONTAINER else IconTint.ON_SURFACE_VARIANT,
                modifier = Modifier.size(Theme.spacing.iconSm),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                role = TextRole.LABEL_MEDIUM,
                color = if (enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                maxLines = 1,
            )
            Text(
                text = subtitle,
                role = TextRole.BODY_SMALL,
                color = TextColor.ON_SURFACE_VARIANT,
                maxLines = 1,
            )
        }
    }
}

/** 48dp-touchtarget pill action with a 38dp visual (photo/file pickers). */
@Composable
private fun PillAction(
    label: String,
    icon: Icons,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    // clickable owns the merged button semantics (label text inside is
    // merged into the button node); no extra semantics block.
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minHeight = Theme.spacing.fieldHeight)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Surface(
            color = SurfaceColor.SURFACE,
            shape = com.template.uikit.theme.ShapeToken.FULL,
            bordered = true,
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(
                    Theme.spacing.xs,
                    Alignment.CenterHorizontally,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Theme.spacing.md),
            ) {
                Icon(
                    icon = icon,
                    contentDescription = null,
                    tint = if (enabled) IconTint.ON_SURFACE else IconTint.ON_SURFACE_VARIANT,
                    modifier = Modifier.size(Theme.spacing.lg),
                )
                Text(
                    text = label,
                    role = TextRole.LABEL_MEDIUM,
                    color = if (enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Photo attachment input (stitch New Survey "Site Photo Attachment"):
 * attachment field (shared flat field chrome) with camera-capture and photo-picker actions, a 128dp
 * preview with a Remove pill overlay once attached. [model] is a display
 * model (`Bitmap`, `Uri`, or drawable resource) echoed back through
 * [onImagePicked]; persistence belongs to the caller.
 */
@Composable
fun ImageField(
    model: Any?,
    onImagePicked: (Any) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    // Invoked when a launcher cannot start (no camera/activity found):
    // features surface this (e.g. snackbar) instead of a silent no-op tap.
    onLaunchError: (() -> Unit)? = null,
    placeholderModel: Any? = null,
    emptyTitle: String,
    emptySubtitle: String,
    attachedTitle: String,
    attachedSubtitle: String,
    takePhotoLabel: String,
    chooseFileLabel: String,
    removeLabel: String,
    previewContentDescription: String? = null,
) {
    val attached = model != null
    val takePhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview(),
    ) { bitmap ->
        if (bitmap != null) onImagePicked(bitmap)
    }
    val choosePhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) onImagePicked(uri)
    }

    DropzoneShell(attached = attached, modifier = modifier, enabled = enabled) {
        DropzoneHeader(
            icon = Icons.UploadFile,
            title = if (attached) attachedTitle else emptyTitle,
            subtitle = if (attached) attachedSubtitle else emptySubtitle,
            enabled = enabled,
        )
        if (attached) {
            Spacer(modifier = Modifier.height(Theme.spacing.gapXxs))
            Box(modifier = Modifier.fillMaxWidth()) {
                Image(
                    model = model,
                    contentDescription = previewContentDescription,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Theme.spacing.attachmentPreview)
                        .clip(Theme.shapes.extraSmall),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(Theme.spacing.sm)
                        .defaultMinSize(minHeight = Theme.spacing.fieldHeight)
                        .clip(CircleShape)
                        // Always-dark scrim over the photo (both modes):
                        // inverseSurface flips near-white in dark mode,
                        // which would strand the white ON_PRIMARY label.
                        .background(
                            Theme.colors.scrim.copy(
                                alpha = if (enabled) 0.82f else 0.5f,
                            ),
                        )
                        .clickable(enabled = enabled, role = Role.Button, onClick = onRemove),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Theme.spacing.xs),
                        modifier = Modifier.padding(horizontal = Theme.spacing.gapSm, vertical = Theme.spacing.gapXs),
                    ) {
                        Icon(
                            icon = Icons.Close,
                            contentDescription = null,
                            tint = IconTint.ON_PRIMARY,
                            modifier = Modifier.size(Theme.spacing.iconXs),
                        )
                        Text(
                            text = removeLabel,
                            role = TextRole.LABEL_SMALL,
                            color = TextColor.ON_PRIMARY,
                        )
                    }
                }
            }
        }
        if (!attached && placeholderModel != null) {
            Spacer(modifier = Modifier.height(Theme.spacing.gapXxs))
            Image(
                model = placeholderModel,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Theme.spacing.attachmentPreview)
                    .clip(Theme.shapes.extraSmall),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(Theme.spacing.sm),
            modifier = Modifier.fillMaxWidth(),
        ) {
            PillAction(
                label = takePhotoLabel,
                icon = Icons.PhotoCamera,
                enabled = enabled,
                onClick = {
                    runCatching { takePhotoLauncher.launch(null) }
                        .onFailure { onLaunchError?.invoke() }
                },
                modifier = Modifier.weight(1f),
            )
            PillAction(
                label = chooseFileLabel,
                icon = Icons.FolderOpen,
                enabled = enabled,
                onClick = {
                    runCatching {
                        choosePhotoLauncher.launch(
                            PickVisualMediaRequest(
                                ActivityResultContracts.PickVisualMedia.ImageOnly,
                            ),
                        )
                    }.onFailure { onLaunchError?.invoke() }
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * Generic file attachment input (documents and other non-image files):
 * same dropzone chrome as [ImageField], backed by the system document
 * picker ([mimeTypes] filter). The caller owns deriving a display name
 * from the picked [Uri] and any persistence.
 */
@Composable
fun FileField(
    fileName: String?,
    onFilePicked: (Uri) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    // Invoked when the document picker cannot start (see ImageField).
    onLaunchError: (() -> Unit)? = null,
    emptyTitle: String,
    emptySubtitle: String,
    chooseFileLabel: String,
    removeLabel: String,
    attachedSubtitle: String? = null,
    mimeTypes: Array<String> = arrayOf("*/*"),
) {
    val context = LocalContext.current
    val attached = !fileName.isNullOrBlank()
    val documentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            // Persist the read grant so the caller's stored reference
            // survives process death/reboot (best-effort: providers that
            // refuse persistable grants still deliver a session-scoped Uri).
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            onFilePicked(uri)
        }
    }

    DropzoneShell(attached = attached, modifier = modifier, enabled = enabled) {
        DropzoneHeader(
            icon = Icons.AttachFile,
            title = fileName ?: emptyTitle,
            subtitle = if (attached) {
                attachedSubtitle ?: emptySubtitle
            } else {
                emptySubtitle
            },
            enabled = enabled,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(Theme.spacing.sm),
            modifier = Modifier.fillMaxWidth(),
        ) {
            PillAction(
                label = chooseFileLabel,
                icon = Icons.FolderOpen,
                enabled = enabled,
                onClick = {
                    runCatching { documentLauncher.launch(mimeTypes) }
                        .onFailure { onLaunchError?.invoke() }
                },
                modifier = Modifier.weight(1f),
            )
            if (attached) {
                PillAction(
                    label = removeLabel,
                    icon = Icons.Close,
                    enabled = enabled,
                    onClick = onRemove,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun FieldInputsPreview() {
    Theme {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Theme.spacing.md),
            verticalArrangement = Arrangement.spacedBy(Theme.spacing.md),
        ) {
            ImageField(
                model = null,
                onImagePicked = {},
                onRemove = {},
                emptyTitle = "No photo attached",
                emptySubtitle = "JPG or PNG, up to 25 MB",
                attachedTitle = "Photo attached",
                attachedSubtitle = "Tap remove to clear",
                takePhotoLabel = "Take photo",
                chooseFileLabel = "Choose file",
                removeLabel = "Remove",
            )
            FileField(
                fileName = null,
                onFilePicked = {},
                onRemove = {},
                emptyTitle = "No document attached",
                emptySubtitle = "PDF up to 25 MB",
                chooseFileLabel = "Choose file",
                removeLabel = "Remove",
            )
            FileField(
                fileName = "transect_notes.pdf",
                onFilePicked = {},
                onRemove = {},
                emptyTitle = "No document attached",
                emptySubtitle = "PDF up to 25 MB",
                attachedSubtitle = "Attached document",
                chooseFileLabel = "Choose file",
                removeLabel = "Remove",
            )
        }
    }
}
