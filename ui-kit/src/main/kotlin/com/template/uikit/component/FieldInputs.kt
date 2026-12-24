package com.template.uikit.component

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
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
 * Attachment field chrome shared by [ImageField] and [FileField]:
 * surface-2 fill, 14dp radius, 12dp padding and rhythm, and **no
 * border** (the specimen's dashed dropzone outline was removed on
 * request; the fill alone bounds the field, matching idle text
 * fields).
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
            .background(container, shape),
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

/** Specimen pill action: 32dp surface pill, line border, 16dp glyph.
 *  The drawn pill keeps its specimen geometry inside a clickable
 *  wrapper that measures at least 48dp tall ([Theme.spacing.fieldHeight])
 *  — the same wrap pattern as [CircleIconButton]. The wrapper itself
 *  owns the click, so the ring around the pill is a direct pointer hit
 *  for every pointer type; framework minimum-interactive modifiers can
 *  leave that ring to touch-only near-hit behavior. The 48dp reservation
 *  is real layout space,
 *  not invisible. */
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(
                Theme.spacing.xs,
                Alignment.CenterHorizontally,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(Theme.spacing.attachmentPillHeight)
                .clip(CircleShape)
                .background(Theme.colors.surface, CircleShape)
                .border(Theme.spacing.hairline, Theme.colors.outline, CircleShape)
                .padding(horizontal = Theme.spacing.md),
        ) {
            Icon(
                icon = icon,
                contentDescription = null,
                tint = if (enabled) IconTint.ON_SURFACE else IconTint.ON_SURFACE_VARIANT,
                modifier = Modifier.size(Theme.spacing.pillIcon),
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
 * Double-tap guard for the attachment fields' activity-result launches.
 * [tryAcquire] flips to in-flight and returns true only when no launch is
 * already pending, so a rapid second tap can never stack a second
 * picker/camera activity; [release] re-arms and is called on every result
 * and error path. Launch callbacks all run on the main thread, so a plain
 * flag suffices — the guard gates event handlers, it does not drive
 * composition (no snapshot state needed).
 */
private fun Context.needsCameraPermission(): Boolean =
    checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED &&
        packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions?.contains(Manifest.permission.CAMERA) == true

internal class LaunchInFlightGuard {
    var inFlight: Boolean = false
        private set

    fun tryAcquire(): Boolean {
        if (inFlight) return false
        inFlight = true
        return true
    }

    fun release() {
        inFlight = false
    }
}

/**
 * Photo attachment input (stitch New Survey "Site Photo Attachment"):
 * attachment field (borderless dropzone chrome) with camera-capture and photo-picker actions, a 128dp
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
    // The app declares CAMERA but the user refused it for "take photo".
    onCameraPermissionDenied: (() -> Unit)? = null,
) {
    val attached = model != null
    // One guard shared by both launchers: a take-photo launch in flight
    // also blocks the choose-file pill (and vice versa) until the result
    // or error callback releases it.
    val launchGuard = remember { LaunchInFlightGuard() }
    val currentEnabled by rememberUpdatedState(enabled)
    val takePhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview(),
    ) { bitmap ->
        // A picker can return after the form freezes. Always re-arm the
        // shared guard, but never mutate the value while disabled.
        launchGuard.release()
        if (currentEnabled && bitmap != null) onImagePicked(bitmap)
    }
    val context = LocalContext.current
    fun launchCamera() {
        runCatching { takePhotoLauncher.launch(null) }
            .onFailure {
                launchGuard.release()
                onLaunchError?.invoke()
            }
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted && currentEnabled) {
            launchCamera()
        } else {
            launchGuard.release()
            if (!granted) onCameraPermissionDenied?.invoke()
        }
    }
    val choosePhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        launchGuard.release()
        if (currentEnabled && uri != null) onImagePicked(uri)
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
                    if (launchGuard.tryAcquire()) {
                        // The capture intent throws for an app that declares but lacks CAMERA.
                        if (context.needsCameraPermission()) {
                            runCatching { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) }
                                .onFailure {
                                    launchGuard.release()
                                    onLaunchError?.invoke()
                                }
                        } else {
                            launchCamera()
                        }
                    }
                },
                modifier = Modifier.weight(1f),
            )
            PillAction(
                label = chooseFileLabel,
                icon = Icons.FolderOpen,
                enabled = enabled,
                onClick = {
                    if (launchGuard.tryAcquire()) {
                        runCatching {
                            choosePhotoLauncher.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly,
                                ),
                            )
                        }.onFailure {
                            launchGuard.release()
                            onLaunchError?.invoke()
                        }
                    }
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
    val launchGuard = remember { LaunchInFlightGuard() }
    val currentEnabled by rememberUpdatedState(enabled)
    val documentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        // Release even for a late/disabled result so re-enabling can launch
        // again. In particular, do not persist a grant for an ignored Uri.
        launchGuard.release()
        if (currentEnabled && uri != null) {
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
            title = fileName?.takeIf { it.isNotBlank() } ?: emptyTitle,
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
                    if (launchGuard.tryAcquire()) {
                        runCatching { documentLauncher.launch(mimeTypes) }
                            .onFailure {
                                launchGuard.release()
                                onLaunchError?.invoke()
                            }
                    }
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
/** Upper bound on eagerly composed [OtpField] boxes (see clamp there). */
private const val MAX_OTP_LENGTH = 32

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
    // Degenerate lengths render no boxes instead of crashing
    // composition (consistent with sibling count arguments), and absurd
    // lengths clamp: every box is a focusable text field composed
    // eagerly in a Row, so an unbounded length would hang/OOM the main
    // thread (32 boxes still exceeds any real OTP).
    val safeLength = length.coerceIn(0, MAX_OTP_LENGTH)
    var focusedIndex by remember { mutableIntStateOf(-1) }
    val focusRequesters = remember(safeLength) { List(safeLength) { FocusRequester() } }
    val digits: List<Char?> = remember(value, safeLength) {
        List(safeLength) { index -> value.getOrNull(index)?.takeIf { it.isDigit() } }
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
            for (index in 0 until safeLength) {
                val accessibleName = if (label.isNullOrBlank()) {
                    stringResource(
                        com.template.uikit.R.string.uikit_otp_box,
                        index + 1,
                        safeLength,
                    )
                } else {
                    stringResource(
                        com.template.uikit.R.string.uikit_otp_box_labeled,
                        label,
                        index + 1,
                        safeLength,
                    )
                }
                OtpBox(
                    digit = digits[index],
                    focused = focusedIndex == index,
                    isError = isError,
                    enabled = enabled,
                    isLast = index == safeLength - 1,
                    accessibleName = accessibleName,
                    focusRequester = focusRequesters[index],
                    onFocusChange = { focused ->
                        focusedIndex = if (focused) index else if (focusedIndex == index) -1 else focusedIndex
                    },
                    onDigit = { inserted ->
                        // Selection-aware inserted digits computed by
                        // OtpBox from the pre/post-edit text+selection:
                        // typing, corrections at either cursor side, and
                        // clipboard paste (insert-at-cursor) all land here
                        // as exactly the digits the user just entered.
                        val typed = inserted.filter { it.isDigit() }
                        // A non-empty insert with no digits (letter typed on
                        // a hardware keyboard, stray paste character) is
                        // IGNORED — not a deletion. Filtering first turned
                        // it into digit=null, wiping the box's digit and
                        // shifting the whole code ("4829" -> "829").
                        if (typed.isEmpty() && inserted.isNotEmpty()) return@OtpBox
                        val next = digits.toMutableList()
                        if (typed.length > 1) {
                            // Paste / autofill of multiple digits: distribute
                            // across the boxes from the current index instead
                            // of keeping only the last digit in this box.
                            var pos = index
                            for (ch in typed) {
                                if (pos >= safeLength) break
                                next[pos] = ch
                                pos++
                            }
                            emit(next)
                            focusRequesters[(pos.coerceAtMost(safeLength - 1))].requestFocus()
                        } else {
                            val digit = typed.lastOrNull()
                            next[index] = digit
                            emit(next)
                            val target = if (digit != null) index + 1 else index - 1
                            // Insertion advances and deletion retreats. At
                            // either boundary the current box keeps focus.
                            if (target in 0 until safeLength) {
                                focusRequesters[target].requestFocus()
                            }
                        }
                    },
                    onBackspaceOnEmpty = {
                        if (index > 0) focusRequesters[index - 1].requestFocus()
                    },
                    onAdvance = {
                        if (index + 1 < safeLength) focusRequesters[index + 1].requestFocus()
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
    accessibleName: String,
    focusRequester: FocusRequester,
    onFocusChange: (Boolean) -> Unit,
    onDigit: (String) -> Unit,
    onBackspaceOnEmpty: () -> Unit,
    onAdvance: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val onChange = rememberUpdatedState(onDigit)
    val currentDigit by rememberUpdatedState(digit)
    // Selection-aware digit entry: instead of forwarding the whole new
    // box text (which cannot distinguish append vs. cursor-side typing
    // vs. paste-insert), track (text, selection) pairs and forward only
    // the *inserted* digits, computed from the pre-edit selection:
    // insertedLen = newLen - (prevLen - replacedLen), read back around
    // the post-edit cursor. External digit changes (parent distribution)
    // sync in through the guard below and are never forwarded as edits.
    val textFieldState = rememberTextFieldState(initialText = digit?.toString() ?: "")
    var syncingExternal by remember { mutableStateOf(false) }
    LaunchedEffect(digit) {
        val want = digit?.toString() ?: ""
        if (textFieldState.text.toString() != want) {
            syncingExternal = true
            textFieldState.setTextAndPlaceCursorAtEnd(want)
            withFrameNanos {}
            syncingExternal = false
        }
    }
    LaunchedEffect(textFieldState) {
        var prevText: String? = null
        var prevSelection = textFieldState.selection
        snapshotFlow { textFieldState.text.toString() to textFieldState.selection }
            .collect { (newText, newSelection) ->
                val prev = prevText
                val oldSelection = prevSelection
                prevText = newText
                prevSelection = newSelection
                if (prev == null || newText == prev) return@collect
                val want = currentDigit?.toString() ?: ""
                if (syncingExternal || newText == want) return@collect
                val replacedLen = (oldSelection.end - oldSelection.start).coerceAtLeast(0)
                val insertedLen = newText.length - (prev.length - replacedLen)
                val inserted = if (insertedLen > 0) {
                    val end = newSelection.end.coerceIn(0, newText.length)
                    val start = (end - insertedLen).coerceIn(0, newText.length)
                    newText.substring(start, end)
                } else {
                    ""
                }
                onChange.value(inserted)
                // Poll for adoption instead of a single frame (same
                // rejection-resync as rememberSyncedTextFieldState): if
                // the authoritative digit still differs after the window
                // — rejected edit, or an adopted value identical to the
                // previous one (same-digit retype, where
                // LaunchedEffect(digit) never re-runs) — reset the box
                // text instead of leaving diverged text that the next
                // backspace would misread.
                var startNanos = -1L
                while (true) {
                    val frameNanos = withFrameNanos { it }
                    if (startNanos < 0L) startNanos = frameNanos
                    if (textFieldState.text.toString() != newText) break
                    if (newText == (currentDigit?.toString() ?: "")) break
                    if (frameNanos - startNanos >= 1_000_000_000L) break
                }
                val adoptWant = currentDigit?.toString() ?: ""
                if (!syncingExternal &&
                    textFieldState.text.toString() == newText &&
                    newText != adoptWant
                ) {
                    syncingExternal = true
                    textFieldState.setTextAndPlaceCursorAtEnd(adoptWant)
                    withFrameNanos {}
                    syncingExternal = false
                }
            }
    }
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
                onKeyboardAction = rememberKeyboardActionHandler(
                    onImeAction = onAdvance.takeIf { !isLast },
                    // onAdvance owns this navigation; running Next's default
                    // action too would move a second box.
                    runDefaultAction = false,
                ),
                cursorBrush = SolidColor(Theme.colors.primary),
                lineLimits = TextFieldLineLimits.SingleLine,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) {
                        contentDescription = accessibleName
                    }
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
                        .border(Theme.spacing.hairline, Theme.colors.outlineVariant, CircleShape),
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
                            .fieldInputSemantics(label = label, placeholder = placeholder)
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
internal fun parseHexColor(raw: String): Color? {
    val hex = raw.trim().removePrefix("#")
    if (hex.length != 6 && hex.length != 3) return null
    // toIntOrNull(16) accepts signs and Unicode digits (fullwidth,
    // Arabic-Indic, …). HEX is an ASCII format, so validate every char
    // explicitly before either parsing path.
    if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    val rgb = when (hex.length) {
        6 -> hex.toIntOrNull(16) ?: return null
        3 -> {
            val expanded = hex.map { ch -> ch.digitToInt(16) * 17 }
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
 * the caller owns [tags] and [text]. [removeTagContentDescription] is
 * required (never null/empty): the per-chip remove glyph is an
 * icon-only button, so an unlabeled one would be announced as an
 * unlabeled control — callers localise it like every other ui-kit label.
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
    removeTagContentDescription: String,
    testTag: String? = null,
) {
    var isFocused by remember { mutableStateOf(false) }
    val textFieldState = rememberSyncedTextFieldState(text, onTextChange)
    fun submit() {
        val candidate = textFieldState.text.toString().trim()
        if (candidate.isNotBlank() && candidate !in tags) {
            onTagsChange(tags + candidate)
        }
        if (candidate.isNotBlank()) textFieldState.clearInternalText()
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
                        onKeyboardAction = rememberKeyboardActionHandler(
                            onImeAction = { submitAction.value() },
                        ),
                        cursorBrush = SolidColor(Theme.colors.primary),
                        lineLimits = TextFieldLineLimits.SingleLine,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics(mergeDescendants = true) {
                                if (!label.isNullOrBlank()) contentDescription = label
                                if (!placeholder.isNullOrBlank()) hintText = placeholder
                            }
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
    removeContentDescription: String,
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
            // The clickable wrapper is the 48dp touch disc
            // ([Theme.spacing.fieldHeight]); the 14dp glyph stays the only
            // visual, centred exactly where the specimen's 28dp glyph box
            // put it. The wrapper owns the click so the ring is a direct
            // pointer hit for every pointer type (see [PillAction]).
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(Theme.spacing.fieldHeight)
                    .clip(CircleShape)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onRemove),
            ) {
                Icon(
                    icon = Icons.Close,
                    // Name the tag being removed: identical "Remove tag"
                    // buttons are indistinguishable to screen readers.
                    contentDescription = if (label.isBlank()) {
                        removeContentDescription
                    } else {
                        "$removeContentDescription: $label"
                    },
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
 * Content descriptions are required (never null/empty): the +/- buttons
 * are icon-only, so callers localise both labels like every other
 * ui-kit copy.
 */
@Composable
fun NumericStepper(
    value: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    minValue: Int = Int.MIN_VALUE,
    maxValue: Int = Int.MAX_VALUE,
    enabled: Boolean = true,
    decreaseContentDescription: String,
    increaseContentDescription: String,
    testTag: String? = null,
) {
    var chain: Modifier = modifier
    if (testTag != null) chain = chain.testTag(testTag)
    // Display/emit against the clamped value: an out-of-range caller
    // value must not step further out of range (100 with max 10 -> 99).
    val lo = minOf(minValue, maxValue)
    val hi = maxOf(minValue, maxValue)
    val clamped = value.coerceIn(lo, hi)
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
                contentDescription = decreaseContentDescription,
                enabled = enabled && clamped > lo,
                onClick = { onValueChange((clamped - 1).coerceAtLeast(lo)) },
            )
            Text(
                text = clamped.toString(),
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
                contentDescription = increaseContentDescription,
                enabled = enabled && clamped < hi,
                onClick = { onValueChange((clamped + 1).coerceAtMost(hi)) },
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
    // size, kept for visual parity with the Field Inputs screen). The
    // clickable wrapper is the 48dp touch disc ([Theme.spacing.fieldHeight])
    // and owns the click, so the ring around the 28dp visual is a direct
    // pointer hit for every pointer type — the same wrap pattern as
    // [CircleIconButton]. The 48dp reservation is real layout space.
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(Theme.spacing.fieldHeight)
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
                    modifier = Modifier.size(Theme.spacing.pillIcon),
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
