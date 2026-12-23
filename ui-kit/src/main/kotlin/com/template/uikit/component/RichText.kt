package com.template.uikit.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import com.template.uikit.theme.Theme

/**
 * Long-form text clamped to [collapsedMaxLines] with an expand/collapse
 * affordance (read-more pattern for notes/observations). Expansion state
 * survives config changes. Copy is caller-supplied/localised.
 *
 * [identity] scopes the saved expansion to a record. It defaults to [text];
 * supply a stable record ID when different records can have identical copy.
 * The identity must have stable equality/hash code across recreation.
 */
@Composable
fun ExpandableText(
    text: String,
    expandLabel: String,
    collapseLabel: String,
    modifier: Modifier = Modifier,
    collapsedMaxLines: Int = 2,
    role: TextRole = TextRole.BODY_MEDIUM,
    color: TextColor = TextColor.DEFAULT,
    initiallyExpanded: Boolean = false,
    identity: Any? = null,
) {
    val stateIdentity = identity ?: text
    // rememberSaveable inputs are not validated during restoration. A keyed
    // composition group changes the positional saveable key, so a restored
    // value is consumed only for the same record, while same-record
    // recreation still restores it. This retains positional scoping (unlike
    // rememberSaveable's deprecated custom `key` parameter).
    var expanded by key(stateIdentity, collapsedMaxLines) {
        rememberSaveable { mutableStateOf(initiallyExpanded) }
    }
    // The toggle only makes sense when the collapsed layout actually
    // ellipsizes (or the text is currently expanded): short text that
    // fits showed a no-op "Read more" that merely flipped its label.
    var showToggle by remember(stateIdentity, text, collapsedMaxLines) {
        mutableStateOf(initiallyExpanded)
    }
    Column(modifier = modifier.testTag("expandable_text")) {
        Text(
            text = text,
            role = role,
            color = color,
            maxLines = if (expanded) Int.MAX_VALUE else collapsedMaxLines,
            overflow = if (expanded) {
                androidx.compose.ui.text.style.TextOverflow.Clip
            } else {
                androidx.compose.ui.text.style.TextOverflow.Ellipsis
            },
            onTextLayout = { layout ->
                showToggle = expanded || layout.didOverflowHeight ||
                    layout.lineCount > collapsedMaxLines
            },
        )
        if (showToggle) {
            // The button label itself is the accessible name — no extra
            // semantics node (that read the label twice to screen readers).
            Button(
                text = if (expanded) collapseLabel else expandLabel,
                onClick = { expanded = !expanded },
                variant = ButtonVariant.TEXT,
                modifier = Modifier.padding(top = Theme.spacing.xs),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ExpandableTextPreview() {
    Theme {
        ExpandableText(
            text = "Canopy density reading taken at established sampling point B-4 under " +
                "overcast skies. Specimen shows robust health with no visible signs of " +
                "pathogen stress or drought damage in the lower branches.",
            expandLabel = "Read more",
            collapseLabel = "Show less",
            modifier = Modifier.padding(Theme.spacing.md),
        )
    }
}
