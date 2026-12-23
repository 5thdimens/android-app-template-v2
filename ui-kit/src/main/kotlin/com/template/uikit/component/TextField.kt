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
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.forEachChange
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.semantics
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
import kotlin.math.abs

enum class KeyboardType {
    TEXT, NUMBER, EMAIL, PASSWORD, PHONE, URI, DECIMAL,
}

/**
 * Input domain enforced by [TextField] and [OutlinedTextField].
 * - [TEXT]: arbitrary text (default)
 * - [INTEGER]: ASCII digits only
 * - [FLOAT]: digits with at most one normalised decimal separator
 */
enum class TextFieldInputType {
    TEXT, INTEGER, FLOAT,
}

private fun TextFieldInputType.defaultKeyboardType(): KeyboardType = when (this) {
    TextFieldInputType.TEXT -> KeyboardType.TEXT
    TextFieldInputType.INTEGER -> KeyboardType.NUMBER
    TextFieldInputType.FLOAT -> KeyboardType.DECIMAL
}

private fun resolveKeyboardType(
    inputType: TextFieldInputType,
    keyboardType: KeyboardType,
): KeyboardType = if (keyboardType == KeyboardType.TEXT && inputType != TextFieldInputType.TEXT) {
    inputType.defaultKeyboardType()
} else {
    keyboardType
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

/**
 * Bridges the wrapper's single IME callback to the state-based handler.
 * [runDefaultAction] defaults to true so filled fields retain the
 * callback-AND-default contract; a callback that fully owns navigation
 * (OTP's manual one-box advance) can opt out to avoid moving twice.
 */
@Composable
internal fun rememberKeyboardActionHandler(
    onImeAction: (() -> Unit)?,
    runDefaultAction: Boolean = true,
): KeyboardActionHandler? {
    val current by rememberUpdatedState(onImeAction)
    val present = onImeAction != null
    return remember(present, runDefaultAction) {
        if (!present) {
            null
        } else {
            object : KeyboardActionHandler {
                override fun onKeyboardAction(performDefaultAction: () -> Unit) {
                    current?.invoke()
                    if (runDefaultAction) performDefaultAction()
                }
            }
        }
    }
}

/**
 * Value-based Material fields use [KeyboardActions], whose non-null callbacks
 * replace Foundation's defaults. Invoke the wrapper callback and then the
 * default for the ACTUAL action (not merely the configured ImeAction), matching
 * the state-based handler above for Done, Next, Previous, Go, Search and Send.
 */
internal fun outlinedKeyboardActions(onImeAction: (() -> Unit)?): KeyboardActions {
    val callback = onImeAction ?: return KeyboardActions.Default
    return KeyboardActions(
        onDone = {
            callback()
            defaultKeyboardAction(UiImeAction.Done)
        },
        onGo = {
            callback()
            defaultKeyboardAction(UiImeAction.Go)
        },
        onNext = {
            callback()
            defaultKeyboardAction(UiImeAction.Next)
        },
        onPrevious = {
            callback()
            defaultKeyboardAction(UiImeAction.Previous)
        },
        onSearch = {
            callback()
            defaultKeyboardAction(UiImeAction.Search)
        },
        onSend = {
            callback()
            defaultKeyboardAction(UiImeAction.Send)
        },
    )
}

/**
 * True when [text] looks like a grouped paste with [decimalChar] as its
 * decimal separator, e.g. "1,234.56" (decimalChar='.') or "1.234,56"
 * (decimalChar=','): the other separator is followed by exactly three
 * digits before the decimal, and anything after the decimal is digits
 * (possibly none for a trailing decimal separator such as "1,234.").
 * Surrounding whitespace is ignored; the sanitiser below removes it.
 */
private fun looksLikeGroupedPaste(text: String, decimalChar: Char): Boolean {
    val candidate = text.trim()
    val decimal = candidate.lastIndexOf(decimalChar)
    if (decimal < 0) return false
    val other = if (decimalChar == '.') ',' else '.'
    val otherIndex = candidate.lastIndexOf(other, decimal - 1)
    if (otherIndex <= 0 || candidate[otherIndex - 1] !in '0'..'9') return false
    val afterDecimal = candidate.substring(decimal + 1)
    if (!afterDecimal.all { it in '0'..'9' }) return false
    val group = candidate.substring(otherIndex + 1, decimal)
    return group.length == 3 && group.all { it in '0'..'9' }
}

private fun groupedDecimalSeparator(text: String): Char? = when {
    looksLikeGroupedPaste(text, '.') -> '.'
    looksLikeGroupedPaste(text, ',') -> ','
    else -> null
}

private fun Char.isDecimalSeparator(): Boolean = this == '.' || this == ','

private fun String.digitCountBefore(index: Int): Int {
    val end = index.coerceIn(0, length)
    var count = 0
    for (i in 0 until end) {
        if (this[i] in '0'..'9') count++
    }
    return count
}

private fun String.asciiDigitCount(): Int = count { it in '0'..'9' }

/**
 * Digit offset of the decimal point already present in [original], or null
 * when it has no decimal separator. Grouped values use the last separator as
 * decimal; plain typing input keeps the first separator (see the transform
 * rules below).
 */
private fun originalDecimalDigitCount(original: String): Int? {
    val hasDot = '.' in original
    val hasComma = ',' in original
    if (!hasDot && !hasComma) return null
    val separatorFromEnd: Pair<Char, Boolean> = when {
        hasDot && hasComma -> when (groupedDecimalSeparator(original)) {
            '.' -> '.' to true
            ',' -> ',' to true
            else -> {
                val decimal = if (original.lastIndexOf('.') > original.lastIndexOf(',')) '.' else ','
                decimal to true
            }
        }
        hasDot -> '.' to false
        else -> ',' to false
    }
    val (separator, fromEnd) = separatorFromEnd
    val index = if (fromEnd) original.lastIndexOf(separator) else original.indexOf(separator)
    return if (index >= 0) original.digitCountBefore(index) else null
}

private fun firstSeparatorDigitCount(text: String): Int? {
    val index = text.indexOfFirst { it.isDecimalSeparator() }
    return if (index >= 0) text.digitCountBefore(index) else null
}

private fun groupedPasteDecimalDigitCount(text: String): Int? {
    val separator = groupedDecimalSeparator(text) ?: return null
    val index = if (separator == '.') text.lastIndexOf('.') else text.lastIndexOf(',')
    return if (index >= 0) text.digitCountBefore(index) else null
}

private fun normalizedWithDecimalAt(text: String, decimalDigitCount: Int?): String {
    val digits = buildString(text.length) {
        for (char in text) {
            if (char in '0'..'9') append(char)
        }
    }
    if (decimalDigitCount == null) return digits
    val split = decimalDigitCount.coerceIn(0, digits.length)
    return buildString(digits.length + 1) {
        append(digits, 0, split)
        append('.')
        append(digits, split, digits.length)
    }
}

private fun normalizedWithDecimalIndex(text: String, decimalIndex: Int): String =
    buildString(text.length) {
        for ((index, char) in text.withIndex()) {
            when {
                char in '0'..'9' -> append(char)
                index == decimalIndex -> append('.')
            }
        }
    }

/**
 * Normalizes [effective] to digits plus at most one decimal point. When the
 * original grouped decimal separator was deleted (e.g. "1,234.56" ->
 * "1,23456"), preserve the original decimal digit offset instead of
 * reclassifying the remaining thousands separator as decimal.
 */
private fun normalizedDecimalText(
    original: String,
    effective: String,
    preserveDecimalOffset: Boolean = false,
): String {
    // The edit itself removed/replaced the grouped decimal separator
    // (proven from change metadata by the caller): keep the decimal point
    // at the original digit offset instead of reclassifying whatever
    // separator remains. Covers separator->digit replacement, where the
    // digit count changed and the equal-count gate below cannot fire.
    if (preserveDecimalOffset) {
        val targetDigits = originalDecimalDigitCount(original)
        if (targetDigits != null) return normalizedWithDecimalAt(effective, targetDigits)
    }
    val originalGrouped = groupedDecimalSeparator(original)
    if (originalGrouped != null && groupedDecimalSeparator(effective) == null) {
        val first = effective.indexOf(originalGrouped)
        if (first < 0) {
            val alternate = if (originalGrouped == '.') ',' else '.'
            if (alternate in effective) {
                val targetDigits = originalDecimalDigitCount(original)
                // Structural proof this is an edit OF the grouped value (not
                // a retype over it): the effective digits still begin with
                // the original integer digits. Covers decimal-separator
                // deletion (equal digit counts) AND replacement by a digit
                // (count changed), where the thousands separator must not be
                // reclassified as the decimal point. A select-all retype
                // ("5,5" over "1,234.56") fails the prefix check and falls
                // through to fresh-value typing semantics.
                val integerDigits = original
                    .filter { it in '0'..'9' }
                    .take(targetDigits ?: 0)
                if (targetDigits != null &&
                    integerDigits.isNotEmpty() &&
                    effective.filter { it in '0'..'9' }.startsWith(integerDigits)
                ) {
                    return normalizedWithDecimalAt(effective, targetDigits)
                }
            }
        }
    }
    return normalizedWithDecimalIndex(effective, decimalSeparatorIndex(original, effective))
}

/**
 * True only for a single insertion at a collapsed end-of-text selection.
 * Foundation 1.13 exposes both the selection before the edit and the original
 * and proposed change ranges. Unlike a string-prefix check, this distinguishes
 * "1" + append ",234.56" from select-all replacement of "1" with "1,234.56"
 * even though both produce the same proposed string.
 */
private fun TextFieldBuffer.isEndAppend(original: String, proposed: String): Boolean {
    if (original.isEmpty() || proposed.length <= original.length ||
        !originalSelection.collapsed || originalSelection.max != original.length ||
        changes.changeCount != 1
    ) {
        return false
    }
    var isAppend = false
    changes.forEachChange { range, originalRange ->
        isAppend = originalRange.collapsed &&
            originalRange.max == original.length &&
            range.min == original.length &&
            range.max == proposed.length
    }
    return isAppend
}

/**
 * True when some change in this edit removed or replaced the grouped
 * decimal separator of [original] without replacing the whole value
 * (a select-all retype is a fresh value, not a separator edit). This is
 * what distinguishes "1,234.56" + replace '.' with '9' (preserve the
 * decimal offset) from typing a brand-new grouped value over it.
 */
private fun TextFieldBuffer.decimalSeparatorReplaced(original: String): Boolean {
    val grouped = groupedDecimalSeparator(original) ?: return false
    val separatorIndex = if (grouped == '.') {
        original.lastIndexOf('.')
    } else {
        original.lastIndexOf(',')
    }
    if (separatorIndex < 0) return false
    var replaced = false
    changes.forEachChange { _, originalRange ->
        if (!originalRange.collapsed &&
            originalRange.min <= separatorIndex &&
            separatorIndex < originalRange.max &&
            (originalRange.max - originalRange.min) < original.length
        ) {
            replaced = true
        }
    }
    return replaced
}

/**
 * Minimal, non-overlapping text replacement using Foundation's public,
 * selection-adjusting [TextFieldBuffer.replace]. Keeping the prefix/suffix
 * ranges disjoint also handles repeated characters (for example "1..2" ->
 * "1.2") without relying on another module's Kotlin-internal helpers.
 */
private fun TextFieldBuffer.replaceTextIfChanged(newText: String) {
    val current = toString()
    if (current == newText) return
    val prefixLimit = minOf(current.length, newText.length)
    var prefix = 0
    while (prefix < prefixLimit && current[prefix] == newText[prefix]) prefix++

    val suffixLimit = minOf(current.length - prefix, newText.length - prefix)
    var suffix = 0
    while (
        suffix < suffixLimit &&
        current[current.length - 1 - suffix] == newText[newText.length - 1 - suffix]
    ) {
        suffix++
    }
    replace(
        prefix,
        current.length - suffix,
        newText.subSequence(prefix, newText.length - suffix),
    )
}

/**
 * Keeps digits and at most one decimal separator (normalised to `.`).
 * A true end append keeps typing semantics; a replacement may recognise a
 * complete US/EU grouped value. The decision uses Foundation's edit metadata,
 * never just whether the proposed string starts with the original string.
 */
internal val DecimalInputTransformation: InputTransformation = object : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        val original = originalText.toString()
        val proposedText = toString()
        // ASCII digits only: Char.isDigit() admits non-ASCII Nd digits
        // (Arabic-Indic, fullwidth…) which downstream toDoubleOrNull
        // rejects — retaining them corrupts the value silently.
        // Separator rule: typing keeps the first separator ("123.4" + ".5"
        // stays "123.45"). A replacement with BOTH separator kinds treats the
        // last as decimal when the earlier one forms a 3-digit thousands
        // group ("1,234.56" -> "1234.56"). When the field already held a
        // decimal point, typing the OTHER separator (e.g. "12.3" + ",")
        // must not re-read the existing dot as grouping and morph the
        // value into "123." — the stray opposite separator is dropped
        // unless the entire proposed text is a grouped replacement.
        // Selection-only commits (cursor placement, range selection) arrive
        // with unchanged text. Normalizing here would strip grouping from a
        // prefilled grouped value ("1,234.56" -> "1234.56") BEFORE the real
        // edit, destroying the offset anchor the preservation rules below
        // depend on. A no-op edit sanitizes nothing.
        if (original == proposedText) return
        val isAppend = isEndAppend(original, proposedText)
        if (isAppend) {
            // End appends preserve the decimal point already present in the
            // field by digit offset. This handles externally prefilled grouped
            // values ("1,234.56" + "7" -> "1234.567") and EU grouping without
            // mistaking the thousands separator for the decimal point.
            val inserted = if (proposedText.startsWith(original)) {
                proposedText.substring(original.length)
            } else {
                ""
            }
            val existingDecimalDigits = originalDecimalDigitCount(original)
            val decimalDigits = existingDecimalDigits ?: run {
                val insertedGroupedDigits =
                    if (original.none { it.isDecimalSeparator() }) {
                        groupedPasteDecimalDigitCount(inserted)
                    } else {
                        null
                    }
                if (insertedGroupedDigits != null) {
                    original.asciiDigitCount() + insertedGroupedDigits
                } else {
                    firstSeparatorDigitCount(proposedText)
                }
            }
            replaceTextIfChanged(normalizedWithDecimalAt(proposedText, decimalDigits))
            return
        }
        val groupedDecimalChar = groupedDecimalSeparator(proposedText)
        val effective = when {
            groupedDecimalChar != null -> proposedText

            '.' in original && ',' !in original &&
                '.' in proposedText && ',' in proposedText ->
                proposedText.filterNot { it == ',' }

            ',' in original && '.' !in original &&
                ',' in proposedText && '.' in proposedText ->
                proposedText.filterNot { it == '.' }

            else -> proposedText
        }
        // Keep the edit minimal so Foundation adjusts the existing selection
        // instead of unnecessarily resetting the cursor to the end. When the
        // edit itself removed/replaced the grouped decimal separator, the
        // original digit offset wins over separator reclassification.
        replaceTextIfChanged(
            normalizedDecimalText(original, effective, decimalSeparatorReplaced(original)),
        )
    }
}

/** Keeps ASCII digits only (whole-number fields). */
internal val NumberInputTransformation: InputTransformation =
    InputTransformation.byValue { _, proposed -> proposed.filter { it in '0'..'9' } }

private fun TextFieldInputType.typeTransformation(): InputTransformation? = when (this) {
    TextFieldInputType.TEXT -> null
    TextFieldInputType.INTEGER -> NumberInputTransformation
    TextFieldInputType.FLOAT -> DecimalInputTransformation
}

private fun originalDecimalSeparator(text: String): Char? {
    val hasDot = '.' in text
    val hasComma = ',' in text
    return when {
        !hasDot && !hasComma -> null
        hasDot && hasComma -> groupedDecimalSeparator(text)
            ?: if (text.lastIndexOf('.') > text.lastIndexOf(',')) '.' else ','
        hasDot -> '.'
        else -> ','
    }
}

/**
 * Chooses which separator character in [effective] is the decimal point.
 * - A recognized grouped value uses its decimal separator.
 * - Otherwise preserve the original grouped decimal separator while it is
 *   present. If it was replaced/removed and the alternate separator appears
 *   more than once (grouping plus decimal), the last one is decimal.
 * - Plain fields preserve their existing decimal separator, else fall back
 *   to their first separator (typing semantics).
 */
private fun decimalSeparatorIndex(original: String, effective: String): Int {
    val grouped = groupedDecimalSeparator(effective)
    if (grouped != null) {
        return if (grouped == '.') effective.lastIndexOf('.') else effective.lastIndexOf(',')
    }
    val originalGrouped = groupedDecimalSeparator(original)
    if (originalGrouped != null) {
        val first = effective.indexOf(originalGrouped)
        if (first >= 0) {
            val second = effective.indexOf(originalGrouped, first + 1)
            if (second < 0) return first
            // The original decimal character can occur more than once when
            // the grouping separator was also changed to that character or
            // an extra decimal was typed. Pick the occurrence closest to the
            // original decimal digit offset (e.g. "1.234.56" from US
            // "1,234.56" keeps the second dot as decimal).
            val targetDigits = originalDecimalDigitCount(original)
            if (targetDigits != null) {
                var bestIndex = first
                var bestDistance = Int.MAX_VALUE
                var searchFrom = 0
                while (true) {
                    val index = effective.indexOf(originalGrouped, searchFrom)
                    if (index < 0) break
                    val distance = abs(effective.digitCountBefore(index) - targetDigits)
                    if (distance < bestDistance) {
                        bestDistance = distance
                        bestIndex = index
                    }
                    searchFrom = index + 1
                }
                return bestIndex
            }
            return first
        }
        val alternate = if (originalGrouped == '.') ',' else '.'
        if (alternate in effective) return effective.lastIndexOf(alternate)
    }
    val originalDecimal = originalDecimalSeparator(original)
    if (originalDecimal != null && originalDecimal in effective) {
        return effective.indexOf(originalDecimal)
    }
    return effective.indexOfFirst { it == '.' || it == ',' }
}

private fun TextFieldInputType.sanitizeProposed(original: String, proposed: String): String =
    when (this) {
        TextFieldInputType.TEXT -> proposed
        TextFieldInputType.INTEGER -> proposed.filter { it in '0'..'9' }
        TextFieldInputType.FLOAT -> {
            val cleaned = proposed.filter { it in '0'..'9' || it == '.' || it == ',' }
            // Typing semantics ONLY (pass-63 decision): the value-based API
            // exposes no selection/change metadata, so append-vs-replacement
            // cannot be distinguished — a prefix heuristic guesses wrong in
            // both directions (1000x errors). The contract here is plain
            // typed-float entry: the FIRST separator is the decimal point
            // and any later separators are dropped. Grouped paste/replace
            // correctness needs DecimalField, whose state-based transform
            // has the metadata this path lacks.
            val firstSeparator = cleaned.indexOfFirst { it.isDecimalSeparator() }
            if (firstSeparator < 0) cleaned else {
                normalizedWithDecimalAt(cleaned, cleaned.digitCountBefore(firstSeparator))
            }
        }
    }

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
 * Associates custom field chrome with the ACTUAL input semantics. A visible
 * label is the accessible name and a placeholder is the editable hint; neither
 * overwrites EditableText/Text, so the current value remains the value.
 * Merging is already Foundation's BasicTextField behaviour and ensures these
 * properties share its input node rather than forming an unlabeled wrapper.
 */
internal fun Modifier.fieldInputSemantics(label: String?, placeholder: String?): Modifier {
    if (label.isNullOrBlank() && placeholder.isNullOrBlank()) return this
    return semantics(mergeDescendants = true) {
        if (!label.isNullOrBlank()) contentDescription = label
        if (!placeholder.isNullOrBlank()) hintText = placeholder
    }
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
    // Input domain enforced by the field; defaults to arbitrary text.
    inputType: TextFieldInputType = TextFieldInputType.TEXT,
) {
    var isFocused by remember { mutableStateOf(false) }
    val active = isFocused || forceFocusedStyle
    val textFieldState = rememberSyncedTextFieldState(value, onValueChange)
    val keyboardActionHandler = rememberKeyboardActionHandler(onImeAction)
    val effectiveKeyboardType = resolveKeyboardType(inputType, keyboardType)
    val effectiveTransformation = remember(inputTransformation, inputType, maxLength) {
        val lengthGuard = maxLength?.let(::rejectBeyondLength)
        listOfNotNull(inputTransformation, inputType.typeTransformation(), lengthGuard)
            .reduceOrNull { acc, next -> acc.then(next) }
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
    val trailingActionDescription = trailingIconContentDescription
        ?.takeIf { it.isNotBlank() }
        ?: stringResource(com.template.uikit.R.string.uikit_text_field_action)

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
                        .fieldInputSemantics(label, placeholder)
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
                                keyboardType = effectiveKeyboardType.toMaterial(),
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
                                keyboardType = effectiveKeyboardType.toMaterial(),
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
                                contentDescription = trailingActionDescription,
                                // The affordance belongs to the field: a
                                // disabled field's clear/visibility toggle
                                // must not stay clickable.
                                enabled = enabled,
                            )
                        } else {
                            Icon(
                                icon = trailingIcon,
                                contentDescription = if (trailingIconContentDescription == null) {
                                    null
                                } else {
                                    trailingActionDescription
                                },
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
    // Length cap forwarded to TextField (rejecting transformation): without
    // it a multi-MB paste runs the decimal transform over the whole string
    // on the main thread and lands in caller state uncapped.
    maxLength: Int? = null,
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
        maxLength = maxLength,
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
        inputType = TextFieldInputType.FLOAT,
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
    // Length cap forwarded to TextField (see DecimalField).
    maxLength: Int? = null,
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
        maxLength = maxLength,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        showClearButton = showClearButton,
        clearContentDescription = clearContentDescription,
        keyboardType = KeyboardType.NUMBER,
        imeAction = imeAction,
        onImeAction = onImeAction,
        tabularNums = true,
        inputType = TextFieldInputType.INTEGER,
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
                            .onFocusChanged { isFocused = it.isFocused }
                            .fieldInputSemantics(label, placeholder),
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
    inputType: TextFieldInputType = TextFieldInputType.TEXT,
) {
    val colors = Theme.colors
    val status = Theme.statusColors
    val trailingActionDescription = trailingIconContentDescription
        ?.takeIf { it.isNotBlank() }
        ?: stringResource(com.template.uikit.R.string.uikit_text_field_action)
    val outlinedClearVisible = showClearButton && enabled && !readOnly &&
        value.isNotEmpty()
    val effectiveKeyboardType = resolveKeyboardType(inputType, keyboardType)
    val currentValue by rememberUpdatedState(value)
    val effectiveOnValueChange: (String) -> Unit = if (inputType == TextFieldInputType.TEXT) {
        onValueChange
    } else {
        { proposed -> onValueChange(inputType.sanitizeProposed(currentValue, proposed)) }
    }
    // Material validates 1 <= minLines <= maxLines internally and throws
    // in composition otherwise: clamp caller counts like [TextField] does.
    val safeMinLines = minLines.coerceIn(1, MAX_FIELD_MIN_LINES)
    val safeMaxLines = maxLines.coerceAtLeast(safeMinLines)
    MaterialOutlinedTextField(
        value = value,
        onValueChange = effectiveOnValueChange,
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
                            contentDescription = trailingActionDescription,
                            // Same rule as [TextField]: the trailing affordance
                            // belongs to the field and dies with it.
                            enabled = enabled,
                        )
                    } else {
                        Icon(
                            icon = glyph,
                            contentDescription = if (trailingIconContentDescription == null) {
                                null
                            } else {
                                trailingActionDescription
                            },
                        )
                    }
                }
            }
        },
        supportingText = supportingText?.let { text -> { Text(text = text, role = null) } },
        isError = isError,
        keyboardOptions = KeyboardOptions(
            keyboardType = effectiveKeyboardType.toMaterial(),
            imeAction = imeAction.toMaterial(),
        ),
        keyboardActions = outlinedKeyboardActions(onImeAction),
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
