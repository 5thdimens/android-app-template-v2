package com.template.uikit.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextRange
import com.template.uikit.theme.Theme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Regressions for decimal replacement/append ambiguity in Foundation 1.13. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class DecimalInputTransformationAuditTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun assertDecimalEdit(
        initial: String,
        selection: TextRange,
        insertedText: String,
        expected: String,
    ) {
        var value by mutableStateOf(initial)
        composeRule.setContent {
            Theme {
                DecimalField(value = value, onValueChange = { value = it })
            }
        }
        val field = composeRule.onNode(hasSetTextAction())
        field.performTextInputSelection(selection)
        field.performTextInput(insertedText)
        composeRule.waitForIdle()
        assertEquals(expected, value)
    }

    private fun assertDecimalReplacement(
        initial: String,
        replacement: String,
        expected: String,
    ) {
        var value by mutableStateOf(initial)
        composeRule.setContent {
            Theme {
                DecimalField(value = value, onValueChange = { value = it })
            }
        }
        composeRule.onNode(hasSetTextAction()).performTextReplacement(replacement)
        composeRule.waitForIdle()
        assertEquals(expected, value)
    }

    private fun selectAll(text: String) = TextRange(0, text.length)

    private fun cursorAtEnd(text: String) = TextRange(text.length)

    @Test
    fun usGroupedPaste_sharedPrefixSelectAllReplacement_normalises() {
        assertDecimalEdit(
            initial = "1",
            selection = selectAll("1"),
            insertedText = "1,234.56",
            expected = "1234.56",
        )
    }

    @Test
    fun euGroupedPaste_sharedPrefixSelectAllReplacement_normalises() {
        assertDecimalEdit(
            initial = "1",
            selection = selectAll("1"),
            insertedText = "1.234,56",
            expected = "1234.56",
        )
    }

    @Test
    fun euGroupedPaste_replacingEntireOriginalPrefix_normalisesWithoutScaling() {
        assertDecimalEdit(
            initial = "1.234",
            selection = selectAll("1.234"),
            insertedText = "1.234,56",
            expected = "1234.56",
        )
    }

    @Test
    fun usGroupedPaste_replacingEntireOriginalPrefix_normalisesWithoutScaling() {
        assertDecimalEdit(
            initial = "1,234",
            selection = selectAll("1,234"),
            insertedText = "1,234.56",
            expected = "1234.56",
        )
    }

    @Test
    fun usGroupedPaste_leadingAndTrailingWhitespace_normalises() {
        assertDecimalEdit(
            initial = "1",
            selection = selectAll("1"),
            insertedText = "  1,234.56  ",
            expected = "1234.56",
        )
    }

    @Test
    fun euGroupedPaste_leadingAndTrailingWhitespace_normalises() {
        assertDecimalEdit(
            initial = "1.234",
            selection = selectAll("1.234"),
            insertedText = "  1.234,56  ",
            expected = "1234.56",
        )
    }

    @Test
    fun dotDecimalAppend_trailingWhitespace_preservesScale() {
        assertDecimalEdit(
            initial = "1.234",
            selection = cursorAtEnd("1.234"),
            insertedText = ",5  ",
            expected = "1.2345",
        )
    }

    @Test
    fun commaDecimalAppend_leadingAndTrailingWhitespace_preservesScale() {
        assertDecimalEdit(
            initial = "1,234",
            selection = cursorAtEnd("1,234"),
            insertedText = "  .5  ",
            expected = "1.2345",
        )
    }

    @Test
    fun usGroupedPrefill_endAppend_preservesDecimalPoint() {
        assertDecimalEdit(
            initial = "1,234.56",
            selection = cursorAtEnd("1,234.56"),
            insertedText = "7",
            expected = "1234.567",
        )
    }

    @Test
    fun euGroupedPrefill_endAppend_preservesDecimalPoint() {
        assertDecimalEdit(
            initial = "1.234,56",
            selection = cursorAtEnd("1.234,56"),
            insertedText = "7",
            expected = "1234.567",
        )
    }

    @Test
    fun completeUsGroupedPaste_appendedToPlainValue_keepsGroupedDecimal() {
        assertDecimalEdit(
            initial = "1",
            selection = cursorAtEnd("1"),
            insertedText = "1,234.56",
            expected = "11234.56",
        )
    }

    @Test
    fun completeEuGroupedPaste_appendedToPlainValue_keepsGroupedDecimal() {
        assertDecimalEdit(
            initial = "1",
            selection = cursorAtEnd("1"),
            insertedText = "1.234,56",
            expected = "11234.56",
        )
    }

    @Test
    fun groupedPrefill_endAppendStraySeparator_dropsOnlySeparator() {
        assertDecimalEdit(
            initial = "1,234.56",
            selection = cursorAtEnd("1,234.56"),
            insertedText = ",",
            expected = "1234.56",
        )
    }

    @Test
    fun usGroupedPrefill_midGroupInsert_preservesDecimalPoint() {
        assertDecimalReplacement(
            initial = "1,234.56",
            replacement = "1,2349.56",
            expected = "12349.56",
        )
    }

    @Test
    fun euGroupedPrefill_midGroupInsert_preservesDecimalPoint() {
        assertDecimalReplacement(
            initial = "1.234,56",
            replacement = "1.2349,56",
            expected = "12349.56",
        )
    }

    @Test
    fun usGroupedPrefill_midGroupDeletion_preservesDecimalPoint() {
        assertDecimalReplacement(
            initial = "1,234.56",
            replacement = "1,24.56",
            expected = "124.56",
        )
    }

    @Test
    fun usGroupedPrefill_decimalSeparatorReplaced_preservesValue() {
        assertDecimalReplacement(
            initial = "1,234.56",
            replacement = "1,234,56",
            expected = "1234.56",
        )
    }

    @Test
    fun euGroupedPrefill_decimalSeparatorReplaced_preservesValue() {
        assertDecimalReplacement(
            initial = "1.234,56",
            replacement = "1.234.56",
            expected = "1234.56",
        )
    }

    @Test
    fun usGroupedPrefill_decimalSeparatorDeleted_preservesValue() {
        assertDecimalReplacement(
            initial = "1,234.56",
            replacement = "1,23456",
            expected = "1234.56",
        )
    }

    @Test
    fun usGroupedPrefill_decimalSeparatorDeletedWithMultipleGroups_preservesValue() {
        assertDecimalReplacement(
            initial = "1,234,567.89",
            replacement = "1,234,56789",
            expected = "1234567.89",
        )
    }

    @Test
    fun euGroupedPrefill_decimalSeparatorDeleted_preservesValue() {
        assertDecimalReplacement(
            initial = "1.234,56",
            replacement = "1.23456",
            expected = "1234.56",
        )
    }

    @Test
    fun usGroupedPrefill_groupingSeparatorChangedToDot_keepsDecimalPoint() {
        assertDecimalReplacement(
            initial = "1,234.56",
            replacement = "1.234.56",
            expected = "1234.56",
        )
    }

    @Test
    fun usGroupedPrefill_extraTrailingDecimal_dropsOnlyExtraSeparator() {
        assertDecimalReplacement(
            initial = "1,234.56",
            replacement = "1,234.56.",
            expected = "1234.56",
        )
    }

    @Test
    fun usGroupedPaste_trailingDecimalSeparator_preservesValue() {
        assertDecimalEdit(
            initial = "",
            selection = cursorAtEnd(""),
            insertedText = "1,234.",
            expected = "1234.",
        )
    }

    @Test
    fun euGroupedPaste_trailingDecimalSeparator_preservesValue() {
        assertDecimalEdit(
            initial = "",
            selection = cursorAtEnd(""),
            insertedText = "1.234,",
            expected = "1234.",
        )
    }

    @Test
    fun repeatedDecimalSeparatorAppend_deletesOnlyTheExtraSeparator() {
        assertDecimalEdit(
            initial = "1.",
            selection = cursorAtEnd("1."),
            insertedText = ".2",
            expected = "1.2",
        )
    }

    @Test
    fun usGrouped_decimalSeparatorReplacedByDigit_preservesDecimalOffset() {
        // "1,234.56" with the '.' (index 5) replaced by '9' -> "1,234956".
        // The digit-count change must not reclassify ',' as the decimal.
        assertDecimalEdit(
            initial = "1,234.56",
            selection = TextRange(5, 6),
            insertedText = "9",
            expected = "1234.956",
        )
    }

    @Test
    fun euGrouped_decimalSeparatorReplacedByDigit_preservesDecimalOffset() {
        assertDecimalEdit(
            initial = "1.234,56",
            selection = TextRange(5, 6),
            insertedText = "9",
            expected = "1234.956",
        )
    }

    @Test
    fun usGrouped_decimalAndFractionReplacedByDigit_preservesDecimalOffset() {
        // Selecting ".56" and typing '9' -> "1,2349" -> decimal stays after
        // the four integer digits: "1234.9".
        assertDecimalEdit(
            initial = "1,234.56",
            selection = TextRange(5, 8),
            insertedText = "9",
            expected = "1234.9",
        )
    }

    @Test
    fun identicalProposedText_endAppendKeepsTypingSemantics() {
        // The proposed string is exactly the same as in
        // usGroupedPaste_sharedPrefixSelectAllReplacement_normalises. Only the
        // original selection/change ranges differ, so a prefix heuristic cannot
        // implement both contracts.
        assertDecimalEdit(
            initial = "1",
            selection = cursorAtEnd("1"),
            insertedText = ",234.56",
            expected = "1.23456",
        )
    }
}
