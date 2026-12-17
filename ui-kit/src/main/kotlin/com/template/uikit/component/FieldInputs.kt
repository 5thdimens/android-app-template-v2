package com.template.uikit.component

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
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
    // Validated state: helper line sets in success green (error wins).
    isSuccess: Boolean = false,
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
                color = when {
                    isError -> TextColor.ERROR
                    isSuccess -> TextColor.SUCCESS
                    else -> TextColor.ON_SURFACE_VARIANT
                },
            )
        }
    }
}

/**
 * Attachment field chrome shared by [ImageField] and [FileField], per
 * the Stitch Field Inputs specimen ("File & Photo Upload" dropzone):
 * surface-2 fill, 1dp **dashed** line border, 14dp radius, 12dp
 * padding and rhythm. (This replaces the earlier shared solid
 * [FieldShell] chrome — the specimen dropzone is visually distinct
 * from text fields.)
 */
@Composable
private fun DropzoneShell(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = Theme.shapes.medium
    val container = if (enabled) {
        Theme.colors.surfaceVariant
    } else {
        Theme.colors.surfaceVariant.copy(alpha = 0.55f)
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(container, shape)
            .dashedBorder(Theme.colors.outline, shape),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(Theme.spacing.md),
            modifier = Modifier
                .fillMaxWidth()
                .padding(Theme.spacing.md),
            content = content,
        )
    }
}

/** 1dp dashed stroke following [shape]'s outline (dropzone border). */
@Composable
private fun Modifier.dashedBorder(color: Color, shape: Shape): Modifier {
    return drawBehind {
        val strokeWidth = 1.dp.toPx()
        val inset = strokeWidth / 2
        val radius = (shape as? RoundedCornerShape)
            ?.topStart?.toPx(size, this)
            ?: 14.dp.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(inset, inset),
            size = Size(size.width - strokeWidth, size.height - strokeWidth),
            cornerRadius = CornerRadius(radius, radius),
            style = Stroke(
                width = strokeWidth,
                pathEffect = PathEffect.dashPathEffect(
                    floatArrayOf(6.dp.toPx(), 4.dp.toPx()),
                ),
            ),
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
        // Specimen: plain 18dp paperclip glyph in ink-2 (no tile).
        Icon(
            icon = icon,
            contentDescription = null,
            tint = IconTint.ON_SURFACE_VARIANT,
            modifier = Modifier.size(Theme.spacing.iconSm),
        )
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

/** Specimen pill action: 32dp surface pill, line border, 16dp glyph. */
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
            .height(Theme.spacing.attachmentPillHeight)
            .clip(CircleShape)
            .background(Theme.colors.surface, CircleShape)
            .border(1.dp, Theme.colors.outline, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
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
                modifier = Modifier.size(16.dp),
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

/**
 * Photo attachment input (stitch New Survey "Site Photo Attachment"):
 * attachment field (dashed dropzone chrome) with camera-capture and photo-picker actions, a 128dp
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

    DropzoneShell(modifier = modifier, enabled = enabled) {
        DropzoneHeader(
            icon = Icons.Paperclip,
            title = if (attached) attachedTitle else emptyTitle,
            subtitle = if (attached) attachedSubtitle else emptySubtitle,
            enabled = enabled,
        )
        if (attached) {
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

    DropzoneShell(modifier = modifier, enabled = enabled) {
        DropzoneHeader(
            icon = Icons.Paperclip,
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

/**
 * Multi-box verification-code field (Stitch Field Inputs "OTP /
 * Verification Code"): [length] 44dp boxes on the shared field chrome;
 * the focused box lifts to surface + primary outline, filled boxes stay
 * idle, empty future boxes show a `•` placeholder in ink-3. Typing a
 * digit advances focus, clearing a box retreats (backspace on an empty
 * box hops to the previous one). [value] is the digit string; gaps are
 * not preserved (the emitted value is the filled digits in order).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OtpField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    length: Int = 6,
    label: String? = null,
    enabled: Boolean = true,
    isError: Boolean = false,
    testTag: String? = null,
) {
    require(length > 0) { "OtpField length must be positive" }
    var focusedIndex by remember { mutableIntStateOf(-1) }
    val focusRequesters = remember(length) { List(length) { FocusRequester() } }
    val digits: List<Char?> = remember(value, length) {
        List(length) { index -> value.getOrNull(index)?.takeIf { it.isDigit() } }
    }

    fun emit(next: List<Char?>) {
        onValueChange(next.mapNotNull { it }.joinToString(separator = ""))
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Theme.spacing.xs)) {
        if (label != null) {
            Text(
                text = label,
                role = TextRole.LABEL_MEDIUM,
                color = if (enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
            )
        }
        var chain: Modifier = Modifier.fillMaxWidth()
        if (testTag != null) chain = chain.testTag(testTag)
        Row(
            horizontalArrangement = Arrangement.spacedBy(Theme.spacing.sm),
            modifier = chain,
        ) {
            for (index in 0 until length) {
                OtpBox(
                    digit = digits[index],
                    focused = focusedIndex == index,
                    isError = isError,
                    enabled = enabled,
                    isLast = index == length - 1,
                    focusRequester = focusRequesters[index],
                    onFocusChange = { focused ->
                        focusedIndex = if (focused) index else if (focusedIndex == index) -1 else focusedIndex
                    },
                    onDigit = { newText ->
                        val next = digits.toMutableList()
                        val digit = newText.lastOrNull { it.isDigit() }
                        next[index] = digit
                        emit(next)
                        val target = if (digit != null) index + 1 else index - 1
                        if (digit != null && target in 0 until length) {
                            focusRequesters[target].requestFocus()
                        }
                    },
                    onBackspaceOnEmpty = {
                        if (index > 0) focusRequesters[index - 1].requestFocus()
                    },
                    onAdvance = {
                        if (index + 1 < length) focusRequesters[index + 1].requestFocus()
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun OtpBox(
    digit: Char?,
    focused: Boolean,
    isError: Boolean,
    enabled: Boolean,
    isLast: Boolean,
    focusRequester: FocusRequester,
    onFocusChange: (Boolean) -> Unit,
    onDigit: (String) -> Unit,
    onBackspaceOnEmpty: () -> Unit,
    onAdvance: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val onChange = rememberUpdatedState(onDigit)
    val textFieldState = rememberSyncedTextFieldState(
        value = digit?.toString() ?: "",
        onValueChange = { onChange.value(it) },
    )
    FieldShell(
        modifier = modifier,
        active = focused,
        isError = isError,
        enabled = enabled,
        minHeight = Theme.spacing.otpBoxHeight,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(Theme.spacing.otpBoxHeight),
        ) {
            if (digit == null) {
                Text(
                    text = "•",
                    role = TextRole.TITLE_MEDIUM,
                    color = TextColor.INK3,
                )
            }
            BasicTextField(
                state = textFieldState,
                enabled = enabled,
                textStyle = Theme.typography.titleMedium.copy(
                    color = Theme.colors.onSurface,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    fontFeatureSettings = "tnum",
                ),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NUMBER.toMaterial(),
                    imeAction = if (isLast) ImeAction.DONE.toMaterial() else ImeAction.NEXT.toMaterial(),
                ),
                onKeyboardAction = rememberKeyboardActionHandler(onAdvance.takeIf { !isLast }),
                cursorBrush = SolidColor(Theme.colors.primary),
                lineLimits = TextFieldLineLimits.SingleLine,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onFocusChanged { onFocusChange(it.isFocused) }
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown &&
                            event.key == Key.Backspace &&
                            textFieldState.text.isEmpty()
                        ) {
                            onBackspaceOnEmpty()
                            true
                        } else {
                            false
                        }
                    },
            )
        }
    }
}

/**
 * HEX colour field (Stitch "Color Marker Input"): a 24dp circular
 * swatch parsed from the value, a borderless tabular input, and an
 * optional suffix label ([suffixLabel], e.g. "HEX" — caller-localised,
 * never hardcoded here). Unparseable values show an empty swatch.
 */
@Composable
fun ColorField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    suffixLabel: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    enabled: Boolean = true,
    testTag: String? = null,
) {
    var isFocused by remember { mutableStateOf(false) }
    val textFieldState = rememberSyncedTextFieldState(value, onValueChange)
    val swatch = remember(value) { parseHexColor(value) }
    Column(modifier = modifier) {
        if (label != null) {
            Text(
                text = label,
                role = TextRole.LABEL_MEDIUM,
                color = if (enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                modifier = Modifier.padding(bottom = Theme.spacing.xs),
            )
        }
        var chain: Modifier = Modifier.fillMaxWidth()
        if (testTag != null) chain = chain.testTag(testTag)
        FieldShell(
            modifier = chain,
            active = isFocused,
            isError = isError,
            enabled = enabled,
            minHeight = Theme.spacing.otpBoxHeight,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Theme.spacing.sm),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Theme.spacing.md, vertical = Theme.spacing.sm),
            ) {
                Box(
                    modifier = Modifier
                        .size(Theme.spacing.colorSwatch)
                        .clip(CircleShape)
                        .background(swatch ?: Color.Transparent)
                        .border(1.dp, Theme.colors.outlineVariant, CircleShape),
                )
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier.weight(1f),
                ) {
                    if (textFieldState.text.isEmpty() && !placeholder.isNullOrEmpty()) {
                        Text(
                            text = placeholder,
                            role = TextRole.BODY_MEDIUM,
                            color = TextColor.INK3,
                            maxLines = 1,
                        )
                    }
                    BasicTextField(
                        state = textFieldState,
                        enabled = enabled,
                        textStyle = Theme.typography.bodyMedium.copy(
                            color = if (enabled) Theme.colors.onSurface else Theme.colors.onSurfaceVariant,
                            fontFeatureSettings = "tnum",
                        ),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.TEXT.toMaterial()),
                        cursorBrush = SolidColor(Theme.colors.primary),
                        lineLimits = TextFieldLineLimits.SingleLine,
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { isFocused = it.isFocused },
                    )
                }
                if (suffixLabel != null) {
                    Text(
                        text = suffixLabel,
                        role = TextRole.LABEL_SMALL,
                        color = if (enabled) TextColor.ON_SURFACE_VARIANT else TextColor.ON_SURFACE_VARIANT,
                    )
                }
            }
        }
        if (supportingText != null) {
            Text(
                text = supportingText,
                role = TextRole.BODY_SMALL,
                color = if (isError) TextColor.ERROR else TextColor.ON_SURFACE_VARIANT,
                modifier = Modifier.padding(top = Theme.spacing.xs),
            )
        }
    }
}

/** Parses `#RRGGBB` / `#RGB` (with or without `#`) to an opaque color. */
private fun parseHexColor(raw: String): Color? {
    val hex = raw.trim().removePrefix("#")
    val rgb = when (hex.length) {
        6 -> hex.toIntOrNull(16) ?: return null
        3 -> {
            val expanded = hex.map { ch ->
                val v = ch.digitToIntOrNull(16) ?: return null
                v * 17
            }
            (expanded[0] shl 16) or (expanded[1] shl 8) or expanded[2]
        }
        else -> return null
    }
    return Color(red = (rgb shr 16) and 0xFF, green = (rgb shr 8) and 0xFF, blue = rgb and 0xFF)
}

/**
 * Multi-select tag input (Stitch "Multi-Select Tags"): entered [tags]
 * as removable surface chips (line border, label-sm, 14dp close glyph)
 * inside the shared field shell, followed by an inline text entry.
 * Submitting (IME next/done) offers the trimmed text via
 * [onTagsChange] unless blank or already present. Fully controlled:
 * the caller owns [tags] and [text].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagInput(
    tags: List<String>,
    onTagsChange: (List<String>) -> Unit,
    text: String,
    onTextChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    enabled: Boolean = true,
    removeTagContentDescription: String? = null,
    testTag: String? = null,
) {
    var isFocused by remember { mutableStateOf(false) }
    val textFieldState = rememberSyncedTextFieldState(text, onTextChange)
    fun submit() {
        val candidate = textFieldState.text.toString().trim()
        if (candidate.isNotBlank() && candidate !in tags) {
            onTagsChange(tags + candidate)
        }
        if (candidate.isNotBlank()) onTextChange("")
    }
    val submitAction = rememberUpdatedState(::submit)
    Column(modifier = modifier) {
        if (label != null) {
            Text(
                text = label,
                role = TextRole.LABEL_MEDIUM,
                color = if (enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                modifier = Modifier.padding(bottom = Theme.spacing.xs),
            )
        }
        var chain: Modifier = Modifier.fillMaxWidth()
        if (testTag != null) chain = chain.testTag(testTag)
        FieldShell(
            modifier = chain,
            active = isFocused,
            isError = isError,
            enabled = enabled,
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Theme.spacing.xs),
                verticalArrangement = Arrangement.spacedBy(Theme.spacing.xs),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Theme.spacing.md, vertical = Theme.spacing.sm),
            ) {
                tags.forEach { tag ->
                    TagChip(
                        label = tag,
                        onRemove = { onTagsChange(tags - tag) },
                        enabled = enabled,
                        removeContentDescription = removeTagContentDescription,
                    )
                }
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .defaultMinSize(minHeight = Theme.spacing.stepperButton)
                        .padding(horizontal = Theme.spacing.xs),
                ) {
                    if (textFieldState.text.isEmpty() && !placeholder.isNullOrEmpty()) {
                        Text(
                            text = placeholder,
                            role = TextRole.BODY_SMALL,
                            color = TextColor.INK3,
                            maxLines = 1,
                        )
                    }
                    BasicTextField(
                        state = textFieldState,
                        enabled = enabled,
                        textStyle = Theme.typography.bodySmall.copy(
                            color = if (enabled) Theme.colors.onSurface else Theme.colors.onSurfaceVariant,
                        ),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.TEXT.toMaterial(),
                            imeAction = ImeAction.DONE.toMaterial(),
                        ),
                        onKeyboardAction = rememberKeyboardActionHandler { submitAction.value() },
                        cursorBrush = SolidColor(Theme.colors.primary),
                        lineLimits = TextFieldLineLimits.SingleLine,
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { isFocused = it.isFocused },
                    )
                }
            }
        }
        if (supportingText != null) {
            Text(
                text = supportingText,
                role = TextRole.BODY_SMALL,
                color = if (isError) TextColor.ERROR else TextColor.ON_SURFACE_VARIANT,
                modifier = Modifier.padding(top = Theme.spacing.xs),
            )
        }
    }
}

@Composable
private fun TagChip(
    label: String,
    onRemove: () -> Unit,
    enabled: Boolean,
    removeContentDescription: String?,
) {
    Surface(
        color = SurfaceColor.SURFACE,
        shape = com.template.uikit.theme.ShapeToken.FULL,
        bordered = true,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = Theme.spacing.sm, end = Theme.spacing.micro),
        ) {
            Text(
                text = label,
                role = TextRole.LABEL_SMALL,
                color = if (enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                maxLines = 1,
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(Theme.spacing.stepperButton)
                    .clip(CircleShape)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onRemove),
            ) {
                Icon(
                    icon = Icons.Close,
                    contentDescription = removeContentDescription ?: "",
                    tint = IconTint.ON_SURFACE_VARIANT,
                    modifier = Modifier.size(Theme.spacing.iconXs),
                )
            }
        }
    }
}

/**
 * Numeric stepper (Stitch Field Inputs): surface-2 tile with 28dp
 * circular surface +/- buttons (line border) around a tabular
 * label-medium value. Buttons disable at [minValue]/[maxValue].
 * Content descriptions are caller-localised (may be null).
 */
@Composable
fun NumericStepper(
    value: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    minValue: Int = Int.MIN_VALUE,
    maxValue: Int = Int.MAX_VALUE,
    enabled: Boolean = true,
    decreaseContentDescription: String? = null,
    increaseContentDescription: String? = null,
    testTag: String? = null,
) {
    var chain: Modifier = modifier
    if (testTag != null) chain = chain.testTag(testTag)
    Surface(
        modifier = chain,
        color = SurfaceColor.SURFACE_VARIANT,
        shape = com.template.uikit.theme.ShapeToken.MEDIUM,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(
                horizontal = Theme.spacing.sm,
                vertical = Theme.spacing.gapXs,
            ),
        ) {
            StepperButton(
                icon = Icons.Remove,
                contentDescription = decreaseContentDescription ?: "",
                enabled = enabled && value > minValue,
                onClick = { onValueChange((value - 1).coerceAtLeast(minValue)) },
            )
            Text(
                text = value.toString(),
                role = TextRole.LABEL_MEDIUM,
                color = if (enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                tabularNums = true,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = Theme.spacing.sm),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            StepperButton(
                icon = Icons.Add,
                contentDescription = increaseContentDescription ?: "",
                enabled = enabled && value < maxValue,
                onClick = { onValueChange((value + 1).coerceAtMost(maxValue)) },
            )
        }
    }
}

@Composable
private fun StepperButton(
    icon: Icons,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    // Specimen: 28dp circular button with a 16dp glyph (the web target
    // size, kept for visual parity with the Field Inputs screen).
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(Theme.spacing.stepperButton)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Surface(
            color = SurfaceColor.SURFACE,
            shape = com.template.uikit.theme.ShapeToken.FULL,
            bordered = true,
            modifier = Modifier.size(Theme.spacing.stepperButton),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    icon = icon,
                    contentDescription = contentDescription,
                    tint = if (enabled) IconTint.ON_SURFACE else IconTint.ON_SURFACE_VARIANT,
                    modifier = Modifier.size(16.dp),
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
            var otp by remember { mutableStateOf("4829") }
            OtpField(
                value = otp,
                onValueChange = { otp = it },
                label = "OTP / Verification Code",
            )
            var hex by remember { mutableStateOf("#F44C26") }
            ColorField(
                value = hex,
                onValueChange = { hex = it },
                label = "Color Marker Input",
                suffixLabel = "HEX",
            )
            var tags by remember { mutableStateOf(listOf("Oak Canopy", "Sector 4")) }
            var tagText by remember { mutableStateOf("") }
            TagInput(
                tags = tags,
                onTagsChange = { tags = it },
                text = tagText,
                onTextChange = { tagText = it },
                label = "Multi-Select Tags",
                placeholder = "Add tag...",
                removeTagContentDescription = "Remove tag",
            )
            var count by remember { mutableStateOf(12) }
            NumericStepper(
                value = count,
                onValueChange = { count = it },
                decreaseContentDescription = "Decrease",
                increaseContentDescription = "Increase",
            )
        }
    }
}
