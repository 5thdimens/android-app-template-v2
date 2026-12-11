package com.template.uikit.component

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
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
    optionalLabel: String? = null,
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = label, role = TextRole.LABEL_MEDIUM, color = TextColor.ON_SURFACE)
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
 * Dashed attachment dropzone shared by [ImageField] and [FileField]:
 * idle surface-3 with a dashed ink-3 outline; once something is attached
 * the fill lifts to surface-2 and the outline turns solid primary.
 */
@Composable
private fun DropzoneShell(
    attached: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Theme.colors
    val status = Theme.statusColors
    val bg by animateColorAsState(
        targetValue = if (attached) colors.surfaceVariant else status.surface3,
        animationSpec = tween(Theme.motion.stateChangeMs),
        label = "dropzone_bg",
    )
    val strokeColor by animateColorAsState(
        targetValue = if (attached) {
            colors.primary
        } else {
            status.ink3.copy(alpha = 0.55f)
        },
        animationSpec = tween(Theme.motion.stateChangeMs),
        label = "dropzone_border",
    )
    Column(
        verticalArrangement = Arrangement.spacedBy(7.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .drawBehind {
                val strokeWidth = if (attached) 1.5.dp.toPx() else 1.25.dp.toPx()
                val half = strokeWidth / 2f
                val radius = (14.dp.toPx() - half).coerceAtLeast(0f)
                drawRoundRect(
                    color = strokeColor,
                    topLeft = Offset(half, half),
                    size = Size(size.width - strokeWidth, size.height - strokeWidth),
                    cornerRadius = CornerRadius(radius, radius),
                    style = Stroke(
                        width = strokeWidth,
                        pathEffect = if (attached) {
                            null
                        } else {
                            PathEffect.dashPathEffect(
                                floatArrayOf(5.dp.toPx(), 4.dp.toPx()),
                                0f,
                            )
                        },
                    ),
                )
            }
            .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 7.dp),
        content = content,
    )
}

@Composable
private fun DropzoneHeader(
    icon: Icons,
    title: String,
    subtitle: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(Theme.colors.primaryContainer),
        ) {
            Icon(
                icon = icon,
                contentDescription = null,
                tint = IconTint.ON_PRIMARY_CONTAINER,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                role = TextRole.LABEL_MEDIUM,
                color = TextColor.ON_SURFACE,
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
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(CircleShape)
            .semantics(mergeDescendants = true) { role = Role.Button }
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
                    4.dp,
                    Alignment.CenterHorizontally,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
            ) {
                Icon(
                    icon = icon,
                    contentDescription = null,
                    tint = IconTint.ON_SURFACE,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = label,
                    role = TextRole.LABEL_MEDIUM,
                    color = TextColor.ON_SURFACE,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Photo attachment input (stitch New Survey "Site Photo Attachment"):
 * dashed dropzone with camera-capture and photo-picker actions, a 128dp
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

    DropzoneShell(attached = attached, modifier = modifier) {
        DropzoneHeader(
            icon = Icons.UploadFile,
            title = if (attached) attachedTitle else emptyTitle,
            subtitle = if (attached) attachedSubtitle else emptySubtitle,
        )
        if (attached) {
            Spacer(modifier = Modifier.height(5.dp))
            Box(modifier = Modifier.fillMaxWidth()) {
                Image(
                    model = model,
                    contentDescription = previewContentDescription,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(128.dp)
                        .clip(RoundedCornerShape(10.dp)),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(CircleShape)
                        .background(Theme.colors.inverseSurface.copy(alpha = 0.82f))
                        .semantics(mergeDescendants = true) { role = Role.Button }
                        .clickable(enabled = enabled, role = Role.Button, onClick = onRemove),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            icon = Icons.Close,
                            contentDescription = null,
                            tint = IconTint.ON_PRIMARY,
                            modifier = Modifier.size(14.dp),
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
            Spacer(modifier = Modifier.height(5.dp))
            Image(
                model = placeholderModel,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(128.dp)
                    .clip(RoundedCornerShape(10.dp)),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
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

    DropzoneShell(attached = attached, modifier = modifier) {
        DropzoneHeader(
            icon = Icons.AttachFile,
            title = fileName ?: emptyTitle,
            subtitle = if (attached) {
                attachedSubtitle ?: emptySubtitle
            } else {
                emptySubtitle
            },
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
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
