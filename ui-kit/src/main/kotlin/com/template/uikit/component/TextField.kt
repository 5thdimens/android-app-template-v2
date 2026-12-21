package com.template.uikit.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.byValue
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.input.then
import androidx.compose.material3.OutlinedTextField as MaterialOutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction as UiImeAction
import androidx.compose.ui.text.input.KeyboardType as UiKeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Icons
import com.template.uikit.theme.ShapeToken
import com.template.uikit.theme.Theme
import com.template.uikit.theme.resolve

enum class KeyboardType {
    TEXT, NUMBER, EMAIL, PASSWORD, PHONE, URI, DECIMAL,
}

internal fun KeyboardType.toMaterial(): UiKeyboardType = when (this) {
    KeyboardType.TEXT -> UiKeyboardType.Text
    KeyboardType.NUMBER -> UiKeyboardType.Number
    KeyboardType.EMAIL -> UiKeyboardType.Email
    KeyboardType.PASSWORD -> UiKeyboardType.Password
    KeyboardType.PHONE -> UiKeyboardType.Phone
    KeyboardType.URI -> UiKeyboardType.Uri
    KeyboardType.DECIMAL -> UiKeyboardType.Decimal
}

enum class ImeAction { UNSPECIFIED, DONE, SEARCH, SEND, NEXT, GO, PREVIOUS }

internal fun ImeAction.toMaterial(): UiImeAction = when (this) {
    ImeAction.UNSPECIFIED -> UiImeAction.Unspecified
    ImeAction.DONE -> UiImeAction.Done
    ImeAction.SEARCH -> UiImeAction.Search
    ImeAction.SEND -> UiImeAction.Send
    ImeAction.NEXT -> UiImeAction.Next
    ImeAction.GO -> UiImeAction.Go
    ImeAction.PREVIOUS -> UiImeAction.Previous
}

/**
 * Controlled adapter between the ui-kit's public `String` value API and the
 * state-based `BasicTextField`/`BasicSecureTextField` (foundation 1.13):
 * the internal [TextFieldState] owns cursor/selection/composition, external
 * changes are pushed in only when they differ (typing therefore never
 * resets the cursor), and internal edits are forwarded to [onValueChange].
 *
 * Parents must adopt forwarded edits into [value] **synchronously**
 * (all in-repo consumers update a `StateFlow` in the callback). If a parent
 * rejects an edit, or transforms it into a different string, the field
 * resyncs to the authoritative [value] instead of diverging from it —
 * but a parent that adopts asynchronously (debounce/repo round-trip)
 * will see its late value land as an external change. Prefer expressing
 * filtering as an [InputTransformation], which never reaches this adapter.
 */
/** Frame-time bound for polling parent adoption of an edit (see below). */
private const val ADOPTION_WINDOW_NANOS = 1_000_000_000L

/** Upper bound on a field's enforced minimum height, in lines (see clamp). */
private const val MAX_FIELD_MIN_LINES = 50

@Composable
internal fun rememberSyncedTextFieldState(
    value: String,
    onValueChange: (String) -> Unit,
): TextFieldState {
    val state = rememberTextFieldState(initialText = value)
    val currentValue by rememberUpdatedState(value)
    val currentOnChange by rememberUpdatedState(onValueChange)
    LaunchedEffect(value) {
        if (state.text.toString() != value) {
            state.syncExternalValue(value)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { next ->
            if (next != currentValue) {
                currentOnChange(next)
                // Poll for adoption instead of a single frame: a
                // synchronous parent adopts within the first frame, but
                // an async (VM/StateFlow) parent under load may need
                // several frames — resyncing after one frame reverts
                // legitimate edits (pass-30 journey flake: search text
                // reverted before the VM recomposed). Bounded by frame
                // time (~1s); a rejecting parent simply pays the bound
                // before the resync lands. If the edit was rejected or
                // transformed, the authoritative value still differs:
                // resync rather than leaving text the parent never
                // accepted.
                var startNanos = -1L
                while (true) {
                    val frameNanos = withFrameNanos { it }
                    if (startNanos < 0L) startNanos = frameNanos
                    if (state.text.toString() != next) break
                    if (next == currentValue) break
                    if (frameNanos - startNanos >= ADOPTION_WINDOW_NANOS) break
                }
                if (state.text.toString() == next && next != currentValue) {
                    state.syncExternalValue(currentValue)
                }
            }
        }
    }
    return state
}

/**
 * Clears this state through its own edit path, so the adapter's
 * snapshotFlow collector forwards the clear to the parent AND resyncs
 * if the parent rejects it. Calling the parent's onValueChange("")
 * directly would bypass that machinery and leave a rejecting parent's
 * field permanently diverged from its authoritative value.
 */
internal fun TextFieldState.clearInternalText() {
    val len = text.length
    if (len == 0) return
    edit { replace(0, len, "") }
}

/**
 * Pushes an authoritative external [newValue] into this state. When the
 * new text is a prefix-extension/removal of the current text (the common
 * programmatic-append/clear cases) the selection is preserved (clamped)
 * instead of being thrown to the end; unrelated replacements keep the
 * place-cursor-at-end behavior.
 */
private fun TextFieldState.syncExternalValue(newValue: String) {
    val current = text.toString()
    if (current == newValue) return
    if (newValue.startsWith(current) || current.startsWith(newValue)) {
        val sel = selection
        edit {
            replace(0, current.length, newValue)
            selection = TextRange(
                sel.start.coerceIn(0, newValue.length),
                sel.end.coerceIn(0, newValue.length),
            )
        }
    } else {
        setTextAndPlaceCursorAtEnd(newValue)
    }
}

/** Bridges the wrapper's single IME callback to the state-based handler. */
@Composable
internal fun rememberKeyboardActionHandler(
    onImeAction: (() -> Unit)?,
): KeyboardActionHandler? {
    val current by rememberUpdatedState(onImeAction)
    val present = onImeAction != null
    return remember(present) {
        if (!present) {
            null
        } else {
            object : KeyboardActionHandler {
                override fun onKeyboardAction(performDefaultAction: () -> Unit) {
                    // Callback AND default action: suppressing the default
                    // silently broke focus-advance (IME Next between
                    // fields) whenever a callback was supplied.
                    current?.invoke()
                    performDefaultAction()
                }
            }
        }
    }
}

/**
 * Keeps digits and at most one decimal separator (normalised to `.`).
 * Note: `byValue` invokes the transform as (original, proposed) —
 * verified against the foundation bytecode; filtering the first
 * argument would sanitise the pre-edit text instead of the edit.
 */
internal val DecimalInputTransformation: InputTransformation =
    InputTransformation.byValue { original, proposed ->
        // ASCII digits only: Char.isDigit() admits non-ASCII Nd digits
        // (Arabic-Indic, fullwidth…) which downstream toDoubleOrNull
        // rejects — retaining them corrupts the value silently.
        // Separator rule (see decimalIndex below): typing keeps the
        // first separator ("123.4" + ".5" stays "123.45"); a paste with
        // BOTH separator kinds treats the last as decimal and earlier
        // ones as thousands grouping ("1,234.56" -> "1234.56", previously
        // corrupted to "1.23456").
        // Both separator kinds present -> the LAST one is decimal
        // (thousands-grouped paste, US or EU). A single kind -> the first
        // one is decimal (typing; second separator is dropped).
        val hasDot = '.' in proposed
        val hasComma = ',' in proposed
        val decimalIndex = if (hasDot && hasComma) {
            maxOf(proposed.lastIndexOf('.'), proposed.lastIndexOf(','))
        } else {
            val firstDot = proposed.indexOf('.')
            val firstComma = proposed.indexOf(',')
            when {
                firstDot < 0 -> firstComma
                firstComma < 0 -> firstDot
                else -> minOf(firstDot, firstComma)
            }
        }
        buildString(proposed.length) {
            for ((index, char) in proposed.withIndex()) {
                when {
                    char in '0'..'9' -> append(char)
                    index == decimalIndex -> append('.')
                }
            }
        }
    }

/** Keeps ASCII digits only (whole-number fields). */
internal val NumberInputTransformation: InputTransformation =
    InputTransformation.byValue { _, proposed -> proposed.filter { it in '0'..'9' } }

/**
 * Rejects edits that would exceed [maxLength] (previous text wins).
 * A negative cap (caller-computed budget gone wrong) clamps to 0 —
 * and deletions are always accepted, so even a 0-cap field with
 * prefilled text can be emptied by backspace instead of freezing.
 */
internal fun rejectBeyondLength(maxLength: Int): InputTransformation =
    InputTransformation.byValue { original, proposed ->
        val cap = maxLength.coerceAtLeast(0)
        if (proposed.length <= cap || proposed.length < original.length) proposed else original
    }

/**
 * Shared Breeze field chrome behind every text-entry component in this
 * library (text, number, search, dropdown, date/time), per the Stitch
 * Field Inputs specimen: idle fill is surface-2 with no visible border;
 * focus lifts the fill to surface and draws a 1.5dp primary outline
 * (the specimen's border+ring pair), both animated over the 120ms
 * state-change motion token. Errors tint the fill with danger-soft at
 * [StatusColors.errorFieldFillAlpha] under an error outline; the
 * validated/success state keeps the idle fill under a success outline;
 * read-only fields carry the faintest hairline (line-2) instead of no
 * border. Error wins over success when both are set.
 */
@Composable
internal fun FieldShell(
    modifier: Modifier = Modifier,
    shapeToken: ShapeToken = ShapeToken.MEDIUM,
    active: Boolean,
    isError: Boolean = false,
    isSuccess: Boolean = false,
    isReadOnly: Boolean = false,
    enabled: Boolean = true,
    minHeight: androidx.compose.ui.unit.Dp? = null,
    content: @Composable () -> Unit,
) {
    val shape = shapeToken.resolve()
    val colors = Theme.colors
    val status = Theme.statusColors
    val motionMs = Theme.motion.stateChangeMs
    val success = isSuccess && !isError
    val container by animateColorAsState(
        targetValue = when {
            !enabled -> colors.surfaceVariant.copy(alpha = 0.55f)
            isError -> colors.errorContainer.copy(alpha = status.errorFieldFillAlpha)
            active -> colors.surface
            else -> colors.surfaceVariant
        },
        animationSpec = tween(motionMs),
        label = "field_container",
    )
    val border by animateColorAsState(
        targetValue = when {
            isError -> colors.error
            success -> status.success
            active -> colors.primary
            isReadOnly -> colors.outlineVariant
            else -> Color.Transparent
        },
        animationSpec = tween(motionMs),
        label = "field_border",
    )
    Surface(
        shape = shape,
        color = container,
        border = BorderStroke(if (active || isError || success) 1.5.dp else 1.dp, border),
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = minHeight ?: Theme.spacing.fieldHeight),
    ) {
        content()
    }
}

@Composable
private fun FieldLabelLine(label: String, enabled: Boolean = true) {
    Text(
        text = label,
        role = TextRole.LABEL_MEDIUM,
        color = if (enabled) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
        modifier = Modifier.padding(bottom = Theme.spacing.xs),
    )
}

@Composable
private fun FieldSupportingLine(text: String, isError: Boolean, isSuccess: Boolean = false) {
    Text(
        text = text,
        role = TextRole.BODY_SMALL,
        color = when {
            isError -> TextColor.ERROR
            isSuccess -> TextColor.SUCCESS
            else -> TextColor.ON_SURFACE_VARIANT
        },
        modifier = Modifier.padding(top = Theme.spacing.xs),
    )
}

/**
 * Shared field clear (×) affordance: 48dp merged button semantics with the
 * close glyph; [contentDescription] is the accessible name (callers localise
 * it — the ui-kit never hardcodes user-visible copy). Callers decide
 * visibility (content present + field enabled/editable); this button itself
 * still honours [enabled] so a frozen form cannot be cleared under a save.
 */
@Composable
internal fun ClearFieldButton(
    contentDescription: String?,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    // An icon-only button with no accessible name is announced as an
    // unlabeled control: fall back to the library's own localised
    // "Clear" string when the caller supplies null/blank.
    val effectiveDescription = contentDescription?.takeIf { it.isNotBlank() }
        ?: stringResource(com.template.uikit.R.string.uikit_clear)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .defaultMinSize(
                minWidth = Theme.spacing.fieldHeight,
                minHeight = Theme.spacing.fieldHeight,
            )
            .clickable(enabled = enabled, role = Role.Button) { onClick() },
    ) {
        Icon(
            icon = Icons.Close,
            contentDescription = effectiveDescription,
            tint = IconTint.ON_SURFACE_VARIANT,
            modifier = Modifier.size(Theme.spacing.iconSm),
        )
    }
}

/**
 * Breeze filled text field: flat neutral fill, no underline indicator,
 * 14dp radius, 48dp minimum height. [label] renders as the form label
 * above the field (the stitch form pattern); [supportingText] renders as
 * the helper line below it. Leading/trailing glyphs are [Icons] tokens
 * at 18dp. [isSuccess] shows the validated state (success outline +
 * check glyph + green helper); [isError] wins when both are set.
 */
@Composable
fun TextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    singleLine: Boolean = true,
    maxLines: Int = 1,
    minLines: Int = 1,
    leadingIcon: Icons? = null,
    trailingIcon: Icons? = null,
    trailingIconContentDescription: String? = null,
    // When set, the trailing glyph becomes an icon button (password
    // visibility toggles) instead of a static glyph.
    trailingIconOnClick: (() -> Unit)? = null,
    // Clear (×) affordance (opt-in, off by default — only search fields
    // show one by default): shown before the trailing glyph while the
    // field has text, is enabled and not read-only; tapping forwards
    // `onValueChange("")` exactly like selecting-and-deleting the text
    // (parents that reject edits resync via the synced adapter).
    // [clearContentDescription] is its localised accessible name.
    showClearButton: Boolean = false,
    clearContentDescription: String? = null,
    // Password masking owned here: callers pass visibility state only,
    // never raw VisualTransformation types.
    isPassword: Boolean = false,
    passwordVisible: Boolean = true,
    shape: ShapeToken = ShapeToken.MEDIUM,
    // Optional type-role override (e.g. BODY_MEDIUM for the search field,
    // whose mock placeholder sets in one line at body-md size).
    textRole: TextRole? = null,
    // Validated/success state (Stitch Field Inputs): success outline +
    // trailing check glyph + green supporting line. Error wins.
    isSuccess: Boolean = false,
    // Legacy Material filled-field knob kept for call-site compatibility;
    // the Breeze chrome never draws an indicator line.
    showIndicator: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.TEXT,
    imeAction: ImeAction = ImeAction.UNSPECIFIED,
    onImeAction: (() -> Unit)? = null,
    // Placeholder ink: ink-3 per the Stitch Field Inputs specimen.
    // Retained for source compatibility; the flag no longer changes
    // the colour (ink-3 is now the default for every field).
    placeholderInk3: Boolean = false,
    tabularNums: Boolean = false,
    // Input-level filtering (decimal/number sanitising, length caps):
    // rejected edits never reach [onValueChange], unlike callback filtering.
    inputTransformation: InputTransformation? = null,
    maxLength: Int? = null,
    // Dropdown/menu anchors force the focused chrome while expanded.
    forceFocusedStyle: Boolean = false,
    // Date/time-pair fields sit tighter to their leading glyph.
    compactHorizontalPadding: Boolean = false,
) {
    var isFocused by remember { mutableStateOf(false) }
    val active = isFocused || forceFocusedStyle
    val textFieldState = rememberSyncedTextFieldState(value, onValueChange)
    val keyboardActionHandler = rememberKeyboardActionHandler(onImeAction)
    val effectiveTransformation = remember(inputTransformation, maxLength) {
        val lengthGuard = maxLength?.let(::rejectBeyondLength)
        when {
            inputTransformation == null -> lengthGuard
            lengthGuard == null -> inputTransformation
            else -> inputTransformation.then(lengthGuard)
        }
    }
    val colors = Theme.colors
    val status = Theme.statusColors

    val textStyle = (textRole?.toTextStyle() ?: Theme.typography.bodyMedium).copy(
        // Read-only values set in ink-2 (Stitch read-only specimen);
        // editable values ink, disabled ink-2.
        color = if (enabled && !readOnly) colors.onSurface else colors.onSurfaceVariant,
        fontFeatureSettings = if (tabularNums) "tnum" else null,
    )
    val placeholderColor = status.ink3

    val spacing = Theme.spacing
    val startPadding = when {
        leadingIcon != null && compactHorizontalPadding -> spacing.micro
        leadingIcon != null -> spacing.xs
        compactHorizontalPadding -> spacing.md
        else -> spacing.lg
    }
    // Automatic success/error glyphs occupy the trailing slot too, so
    // they sit at the xs inset like a caller trailing glyph (specimen:
    // glyph centred ~21dp from the right edge in a 36dp slot).
    val endPadding = when {
        trailingIcon != null || isError || (isSuccess && !isError) -> spacing.xs
        compactHorizontalPadding -> spacing.gapSm
        else -> spacing.lg
    }
    // Specimen: leading glyph centred ~21dp from the edge, text at 40dp
    // (pl-10) — a 36dp slot after the xs start inset lands both.
    val leadingWidth = spacing.tileSm

    Column(modifier = modifier) {
        if (label != null) FieldLabelLine(label, enabled)
        FieldShell(
            shapeToken = shape,
            active = active,
            isError = isError,
            isSuccess = isSuccess,
            isReadOnly = readOnly,
            enabled = enabled,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = startPadding, end = endPadding),
            ) {
                if (leadingIcon != null) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.defaultMinSize(
                            minWidth = leadingWidth,
                            minHeight = spacing.fieldHeight,
                        ),
                    ) {
                        Icon(
                            icon = leadingIcon,
                            contentDescription = null,
                            tint = IconTint.ON_SURFACE_VARIANT,
                            modifier = Modifier.size(spacing.iconSm),
                        )
                    }
                }
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = spacing.md),
                ) {
                    // Placeholder follows the INTERNAL field text, not the
                    // external value: during the one-frame adoption window
                    // (and for rejecting parents) the two can differ, and
                    // the placeholder must track what is actually shown.
                    if (textFieldState.text.isEmpty() && !placeholder.isNullOrEmpty()) {
                        androidx.compose.material3.Text(
                            text = placeholder,
                            style = (textRole?.toTextStyle() ?: Theme.typography.bodyMedium)
                                .copy(color = placeholderColor),
                            // Text validates maxLines > 0: clamp like the
                            // field's own line limits below.
                            maxLines = if (singleLine) 1 else maxLines.coerceAtLeast(1),
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    // Password masking uses the secure flavor (its own
                    // obfuscation transformation); plain text uses the
                    // regular state-based field. Toggling visibility swaps
                    // the node, which also drops IME focus — acceptable at
                    // the trailing-icon tap that causes the toggle.
                    val fieldModifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { isFocused = it.isFocused }
                    val lineLimits = if (singleLine) {
                        TextFieldLineLimits.SingleLine
                    } else {
                        // MultiLine requires 1 <= min <= max (throws IAE
                        // otherwise): clamp caller line counts so a bad
                        // min/max can never crash composition. The min cap
                        // also bounds the minimum-height arithmetic in
                        // unbounded-height parents (scroll columns), where
                        // an absurd minLines would demand a gigantic box.
                        val safeMin = minLines.coerceIn(1, MAX_FIELD_MIN_LINES)
                        TextFieldLineLimits.MultiLine(
                            minHeightInLines = safeMin,
                            maxHeightInLines = maxLines.coerceAtLeast(safeMin),
                        )
                    }
                    if (isPassword && !passwordVisible) {
                        BasicSecureTextField(
                            state = textFieldState,
                            modifier = fieldModifier,
                            enabled = enabled,
                            readOnly = readOnly,
                            inputTransformation = effectiveTransformation,
                            textStyle = textStyle,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = keyboardType.toMaterial(),
                                imeAction = imeAction.toMaterial(),
                            ),
                            onKeyboardAction = keyboardActionHandler,
                            cursorBrush = SolidColor(colors.primary),
                        )
                    } else {
                        BasicTextField(
                            state = textFieldState,
                            modifier = fieldModifier,
                            enabled = enabled,
                            readOnly = readOnly,
                            inputTransformation = effectiveTransformation,
                            textStyle = textStyle,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = keyboardType.toMaterial(),
                                imeAction = imeAction.toMaterial(),
                            ),
                            onKeyboardAction = keyboardActionHandler,
                            lineLimits = lineLimits,
                            cursorBrush = SolidColor(colors.primary),
                        )
                    }
                }
                if (showClearButton && enabled && !readOnly &&
                    textFieldState.text.isNotEmpty()
                ) {
                    ClearFieldButton(
                        contentDescription = clearContentDescription,
                        enabled = enabled,
                    ) { textFieldState.clearInternalText() }
                }
                if (trailingIcon == null && isSuccess && !isError) {
                    // Validated-state check (Stitch specimen); a caller
                    // trailing glyph wins over the automatic check.
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.defaultMinSize(
                            minWidth = spacing.tileSm,
                            minHeight = spacing.fieldHeight,
                        ),
                    ) {
                        Icon(
                            icon = Icons.CheckCircle,
                            contentDescription = null,
                            tint = IconTint.SUCCESS,
                            modifier = Modifier.size(spacing.iconSm),
                        )
                    }
                }
                if (trailingIcon == null && isError) {
                    // Error-state glyph (Stitch specimen trailing error);
                    // a caller trailing glyph wins over the automatic one.
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.defaultMinSize(
                            minWidth = spacing.tileSm,
                            minHeight = spacing.fieldHeight,
                        ),
                    ) {
                        Icon(
                            icon = Icons.Error,
                            contentDescription = null,
                            tint = IconTint.ERROR,
                            modifier = Modifier.size(spacing.iconSm),
                        )
                    }
                }
                if (trailingIcon != null) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.defaultMinSize(
                            // Static glyphs sit in the 36dp specimen slot;
                            // the clickable toggle keeps the wider box
                            // (its 48dp IconButton governs the size anyway).
                            minWidth = if (trailingIconOnClick != null) spacing.tileMd else spacing.tileSm,
                            minHeight = spacing.fieldHeight,
                        ),
                    ) {
                        if (trailingIconOnClick != null) {
                            IconButton(
                                onClick = trailingIconOnClick,
                                icon = trailingIcon,
                                contentDescription = trailingIconContentDescription ?: stringResource(com.template.uikit.R.string.uikit_text_field_action),
                                // The affordance belongs to the field: a
                                // disabled field's clear/visibility toggle
                                // must not stay clickable.
                                enabled = enabled,
                            )
                        } else {
                            Icon(
                                icon = trailingIcon,
                                contentDescription = trailingIconContentDescription,
                                tint = IconTint.ON_SURFACE_VARIANT,
                                modifier = Modifier.size(spacing.iconSm),
                            )
                        }
                    }
                }
            }
        }
        if (supportingText != null) FieldSupportingLine(supportingText, isError, isSuccess)
    }
}

/**
 * Decimal number input (canopy cover, soil moisture, …): decimal keyboard,
 * tabular figures, optional trailing unit glyph slot via [trailingIcon].
 */
@Composable
fun DecimalField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    leadingIcon: Icons? = null,
    trailingIcon: Icons? = null,
    isSuccess: Boolean = false,
    showClearButton: Boolean = false,
    clearContentDescription: String? = null,
    imeAction: ImeAction = ImeAction.NEXT,
    onImeAction: (() -> Unit)? = null,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = label,
        placeholder = placeholder,
        supportingText = supportingText,
        isError = isError,
        isSuccess = isSuccess,
        enabled = enabled,
        readOnly = readOnly,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        showClearButton = showClearButton,
        clearContentDescription = clearContentDescription,
        keyboardType = KeyboardType.DECIMAL,
        imeAction = imeAction,
        onImeAction = onImeAction,
        tabularNums = true,
        // Paste/hardware-keyboard input is sanitised here, not just the
        // soft keyboard: digits + one normalised decimal separator.
        inputTransformation = DecimalInputTransformation,
    )
}

/** Whole-number input (counts, quantities): number keyboard, tabular figures. */
@Composable
fun NumberField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    leadingIcon: Icons? = null,
    trailingIcon: Icons? = null,
    isSuccess: Boolean = false,
    showClearButton: Boolean = false,
    clearContentDescription: String? = null,
    imeAction: ImeAction = ImeAction.NEXT,
    onImeAction: (() -> Unit)? = null,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = label,
        placeholder = placeholder,
        supportingText = supportingText,
        isError = isError,
        isSuccess = isSuccess,
        enabled = enabled,
        readOnly = readOnly,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        showClearButton = showClearButton,
        clearContentDescription = clearContentDescription,
        keyboardType = KeyboardType.NUMBER,
        imeAction = imeAction,
        onImeAction = onImeAction,
        tabularNums = true,
        inputTransformation = NumberInputTransformation,
    )
}

/**
 * Multi-line notes input with the character counter inside the field
 * (bottom-right, tabular, ink-2) exactly as the stitch form specifies.
 * Input beyond [maxLength] is rejected at the field.
 */
@Composable
fun TextAreaField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    maxLength: Int? = null,
    label: String? = null,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    isSuccess: Boolean = false,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    minLines: Int = 3,
    maxLines: Int = 5,
    keyboardType: KeyboardType = KeyboardType.TEXT,
    imeAction: ImeAction = ImeAction.UNSPECIFIED,
    onImeAction: (() -> Unit)? = null,
    // Clear (×) at the shell's top-end while the field has text (see
    // [TextField]); text wraps clear of it.
    showClearButton: Boolean = false,
    clearContentDescription: String? = null,
) {
    var isFocused by remember { mutableStateOf(false) }
    val textFieldState = rememberSyncedTextFieldState(value, onValueChange)
    val keyboardActionHandler = rememberKeyboardActionHandler(onImeAction)
    val lengthGuard = remember(maxLength) { maxLength?.let(::rejectBeyondLength) }
    val clearVisible = showClearButton && enabled && !readOnly &&
        textFieldState.text.isNotEmpty()
    val colors = Theme.colors
    Column(modifier = modifier) {
        if (label != null) FieldLabelLine(label, enabled)
        FieldShell(active = isFocused, isError = isError, isSuccess = isSuccess, isReadOnly = readOnly, enabled = enabled, minHeight = Theme.spacing.textAreaMinHeight) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = Theme.spacing.lg,
                            end = if (clearVisible) {
                                Theme.spacing.fieldHeight + Theme.spacing.sm
                            } else {
                                Theme.spacing.lg
                            },
                            top = Theme.spacing.md,
                            bottom = Theme.spacing.xl,
                        ),
                ) {
                    if (textFieldState.text.isEmpty() && !placeholder.isNullOrEmpty()) {
                        Text(
                            text = placeholder,
                            role = TextRole.BODY_MEDIUM,
                            color = TextColor.ON_SURFACE_VARIANT,
                        )
                    }
                    BasicTextField(
                        state = textFieldState,
                        enabled = enabled,
                        readOnly = readOnly,
                        inputTransformation = lengthGuard,
                        textStyle = Theme.typography.bodyMedium.copy(
                            color = if (enabled && !readOnly) colors.onSurface else colors.onSurfaceVariant,
                        ),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = keyboardType.toMaterial(),
                            imeAction = imeAction.toMaterial(),
                        ),
                        onKeyboardAction = keyboardActionHandler,
                        cursorBrush = SolidColor(colors.primary),
                        // Clamped (1 <= min <= max, min capped): MultiLine
                        // throws IAE on invalid caller line counts, and an
                        // absurd min would demand a gigantic box in
                        // unbounded-height parents.
                        lineLimits = TextFieldLineLimits.MultiLine(
                            minHeightInLines = minLines.coerceIn(1, MAX_FIELD_MIN_LINES),
                            maxHeightInLines = maxLines.coerceAtLeast(
                                minLines.coerceIn(1, MAX_FIELD_MIN_LINES),
                            ),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { isFocused = it.isFocused },
                    )
                }
                if (clearVisible) {
                    Box(modifier = Modifier.align(Alignment.TopEnd)) {
                        // Through the synced edit path like [TextField]: the
                        // button vanishes immediately and a rejecting parent
                        // resyncs instead of leaving diverged text.
                        ClearFieldButton(
                            contentDescription = clearContentDescription,
                            enabled = enabled,
                        ) { textFieldState.clearInternalText() }
                    }
                }
                if (maxLength != null) {
                    // Counter follows the internal field text (what the user
                    // sees), not the possibly-lagging external value.
                    Text(
                        text = "${textFieldState.text.length}/${maxLength.coerceAtLeast(0)}",
                        role = TextRole.BODY_SMALL,
                        color = TextColor.ON_SURFACE_VARIANT,
                        tabularNums = true,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = Theme.spacing.md, bottom = Theme.spacing.sm),
                    )
                }
            }
        }
        if (supportingText != null) FieldSupportingLine(supportingText, isError, isSuccess)
    }
}

/**
 * Outlined counterpart of [TextField]; identical token contract.
 *
 * Deliberately stays on Material's value-based outlined API: the M3
 * state-based outlined overloads changed the label-position contract
 * ([androidx.compose.material3.TextFieldLabelPosition]), so migrating
 * this legacy variant is a separate, visual-diff-reviewed step. The
 * deprecated `VisualTransformation` password masking is therefore
 * suppressed here (and only here) until that migration.
 */
@Suppress("DEPRECATION")
@Composable
fun OutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    isSuccess: Boolean = false,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    singleLine: Boolean = true,
    maxLines: Int = 1,
    minLines: Int = 1,
    leadingIcon: Icons? = null,
    trailingIcon: Icons? = null,
    trailingIconContentDescription: String? = null,
    trailingIconOnClick: (() -> Unit)? = null,
    // Clear (×) before the trailing glyph while the field has text (the
    // value-based API reads [value] directly here); see [TextField].
    showClearButton: Boolean = false,
    clearContentDescription: String? = null,
    isPassword: Boolean = false,
    passwordVisible: Boolean = true,
    shape: ShapeToken = ShapeToken.MEDIUM,
    keyboardType: KeyboardType = KeyboardType.TEXT,
    imeAction: ImeAction = ImeAction.UNSPECIFIED,
    onImeAction: (() -> Unit)? = null,
) {
    val colors = Theme.colors
    val status = Theme.statusColors
    val outlinedClearVisible = showClearButton && enabled && !readOnly &&
        value.isNotEmpty()
    // Material validates 1 <= minLines <= maxLines internally and throws
    // in composition otherwise: clamp caller counts like [TextField] does.
    val safeMinLines = minLines.coerceIn(1, MAX_FIELD_MIN_LINES)
    val safeMaxLines = maxLines.coerceAtLeast(safeMinLines)
    MaterialOutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        label = label?.let { text -> { Text(text = text, role = null) } },
        placeholder = placeholder?.let { text -> { Text(text = text, role = null) } },
        leadingIcon = leadingIcon?.let { glyph ->
            { Icon(icon = glyph, contentDescription = null) }
        },
        trailingIcon = if (trailingIcon == null &&
            !(isSuccess && !isError) && !isError && !outlinedClearVisible
        ) {
            null
        } else {
            {
                if (outlinedClearVisible) {
                    // Value-based outlined API: no internal synced state,
                    // so the parent callback is the only path (a rejecting
                    // parent simply keeps its value — no divergence).
                    ClearFieldButton(
                        contentDescription = clearContentDescription,
                        enabled = enabled,
                    ) { onValueChange("") }
                }
                if (trailingIcon == null && isSuccess && !isError) {
                    Icon(
                        icon = Icons.CheckCircle,
                        contentDescription = null,
                        tint = IconTint.SUCCESS,
                        modifier = Modifier.size(Theme.spacing.iconSm),
                    )
                }
                if (trailingIcon == null && isError) {
                    Icon(
                        icon = Icons.Error,
                        contentDescription = null,
                        tint = IconTint.ERROR,
                        modifier = Modifier.size(Theme.spacing.iconSm),
                    )
                }
                val glyph = trailingIcon
                if (glyph != null) {
                    if (trailingIconOnClick != null) {
                        IconButton(
                            onClick = trailingIconOnClick,
                            icon = glyph,
                            contentDescription = trailingIconContentDescription ?: stringResource(com.template.uikit.R.string.uikit_text_field_action),
                            // Same rule as [TextField]: the trailing affordance
                            // belongs to the field and dies with it.
                            enabled = enabled,
                        )
                    } else {
                        Icon(icon = glyph, contentDescription = trailingIconContentDescription)
                    }
                }
            }
        },
        supportingText = supportingText?.let { text -> { Text(text = text, role = null) } },
        isError = isError,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType.toMaterial(),
            imeAction = imeAction.toMaterial(),
        ),
        keyboardActions = if (onImeAction != null) {
            KeyboardActions(onAny = { onImeAction() })
        } else {
            KeyboardActions.Default
        },
        singleLine = singleLine,
        maxLines = safeMaxLines,
        minLines = safeMinLines,
        shape = shape.resolve(),
        visualTransformation = if (isPassword && !passwordVisible) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        // Aligned to the filled Field Inputs palette: surface fill with
        // a hairline outline idle, primary outline on focus, success
        // outlines green. Containers stay surface in every state: the
        // value-based outlined API paints the floating-label notch in
        // the container colour, so a tinted idle/error container would
        // show a white label patch (verified on device) — the filled
        // variant carries the tints instead.
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = colors.onSurface,
            unfocusedTextColor = if (readOnly) colors.onSurfaceVariant else colors.onSurface,
            disabledTextColor = colors.onSurfaceVariant,
            errorTextColor = colors.onSurface,
            focusedContainerColor = colors.surface,
            unfocusedContainerColor = colors.surface,
            disabledContainerColor = colors.surfaceVariant,
            errorContainerColor = colors.surface,
            cursorColor = colors.primary,
            focusedBorderColor = if (isSuccess && !isError) status.success else colors.primary,
            unfocusedBorderColor = if (isSuccess && !isError) status.success else colors.outline,
            disabledBorderColor = colors.outlineVariant,
            errorBorderColor = colors.error,
            focusedLabelColor = if (isSuccess && !isError) TextColor.SUCCESS.resolve() else colors.primary,
            unfocusedLabelColor = if (isSuccess && !isError) TextColor.SUCCESS.resolve() else colors.onSurfaceVariant,
            errorLabelColor = colors.error,
            focusedLeadingIconColor = colors.onSurfaceVariant,
            unfocusedLeadingIconColor = colors.onSurfaceVariant,
            focusedTrailingIconColor = colors.onSurfaceVariant,
            unfocusedTrailingIconColor = colors.onSurfaceVariant,
            focusedPlaceholderColor = status.ink3,
            unfocusedPlaceholderColor = status.ink3,
        ),
    )
}

@Preview(showBackground = true)
@Composable
private fun TextFieldPreview() {
    Theme {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Theme.spacing.md),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Theme.spacing.md),
        ) {
            TextField(
                value = "Filled value",
                onValueChange = {},
                label = "Name",
                leadingIcon = Icons.Person,
            )
            DecimalField(
                value = "74.5",
                onValueChange = {},
                label = "Canopy Cover",
                supportingText = "Percentage of overhead foliage obstruction",
            )
            TextField(
                value = "PLOT-04-B",
                onValueChange = {},
                label = "Validated / Success",
                isSuccess = true,
                supportingText = "Plot identifier verified in registry",
            )
            TextAreaField(
                value = "",
                onValueChange = {},
                maxLength = 280,
                label = "Notes",
                placeholder = "Dense understory observed near transect marker B",
            )
            OutlinedTextField(
                value = "",
                onValueChange = {},
                label = "Email",
                placeholder = "you@example.com",
                supportingText = "We never share it",
                keyboardType = KeyboardType.EMAIL,
            )
        }
    }
}
