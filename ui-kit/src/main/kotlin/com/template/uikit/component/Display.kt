package com.template.uikit.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Icons
import com.template.uikit.theme.Theme
import kotlin.math.roundToInt

/** Upper bound on eagerly composed [RatingBar] stars (see clamp there). */
private const val MAX_RATING_STARS = 100

/** Upper bound on eagerly composed [AvatarStack] faces (see clamp there). */
private const val MAX_AVATAR_STACK_VISIBLE = 100

/** Colour intent for display tiles (metric/avatar fills). */
enum class DisplayTint { PRIMARY_CONTAINER, SECONDARY_CONTAINER, TERTIARY_CONTAINER, SURFACE_VARIANT }

/**
 * Initials avatar: soft-container disc with the first letters of [name]
 * (up to two). Decorative glyph is folded into the content description
 * when [contentDescription] names the person; otherwise the initials are
 * published as text for screen readers.
 */
@Composable
fun Avatar(
    name: String,
    modifier: Modifier = Modifier,
    tint: DisplayTint = DisplayTint.PRIMARY_CONTAINER,
    size: androidx.compose.ui.unit.Dp = Theme.spacing.tileMd,
    contentDescription: String? = null,
) {
    val initials = name.trim()
        .split(Regex("""\s+"""))
        .filter { it.isNotEmpty() }
        .take(2)
        // First CODE POINT (not UTF-16 unit): an emoji-led name must not
        // leave a lone surrogate half as the initial.
        .joinToString("") { word ->
            String(Character.toChars(Character.toUpperCase(word.codePointAt(0))))
        }
        .ifEmpty { "?" }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(
                when (tint) {
                    DisplayTint.PRIMARY_CONTAINER -> Theme.colors.primaryContainer
                    DisplayTint.SECONDARY_CONTAINER -> Theme.colors.secondaryContainer
                    DisplayTint.TERTIARY_CONTAINER -> Theme.colors.tertiaryContainer
                    DisplayTint.SURFACE_VARIANT -> Theme.colors.surfaceVariant
                },
            )
            .then(
                if (contentDescription != null) {
                    // Name the avatar as the person instead of announcing the
                    // content description AND the decorative initials text.
                    Modifier.clearAndSetSemantics {
                        this.contentDescription = contentDescription
                    }
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials,
            role = TextRole.LABEL_LARGE,
            color = when (tint) {
                DisplayTint.PRIMARY_CONTAINER -> TextColor.ON_PRIMARY_CONTAINER
                DisplayTint.SECONDARY_CONTAINER -> TextColor.ON_SECONDARY_CONTAINER
                DisplayTint.TERTIARY_CONTAINER -> TextColor.ON_TERTIARY_CONTAINER
                DisplayTint.SURFACE_VARIANT -> TextColor.ON_SURFACE_VARIANT
            },
        )
    }
}

/** Overlapping avatar row with a "+N" overflow disc when more than [maxVisible] names exist. */
@Composable
fun AvatarStack(
    names: List<String>,
    modifier: Modifier = Modifier,
    maxVisible: Int = 3,
) {
    // Faces compose eagerly in a Row: an absurd maxVisible (a server
    // attendee total passed by mistake) would hang composition — clamp
    // like the other eager counts; the overflow disc still reports the
    // true remainder.
    val visible = names.take(maxVisible.coerceIn(0, MAX_AVATAR_STACK_VISIBLE))
    val overflow = names.size - visible.size
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
        visible.forEachIndexed { index, name ->
            Avatar(
                name = name,
                tint = when (index % 3) {
                    0 -> DisplayTint.PRIMARY_CONTAINER
                    1 -> DisplayTint.SECONDARY_CONTAINER
                    else -> DisplayTint.TERTIARY_CONTAINER
                },
            )
        }
        if (overflow > 0) {
            Box(
                modifier = Modifier
                    .size(Theme.spacing.tileMd)
                    .clip(CircleShape)
                    .background(Theme.colors.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "+$overflow",
                    role = TextRole.LABEL_LARGE,
                    color = TextColor.ON_SURFACE_VARIANT,
                )
            }
        }
    }
}

/**
 * Star rating display/interaction. Read-only when [onRatingChange] is null;
 * otherwise each star is a radio-button target setting (index+1). Half
 * values round to the nearest star for display. [contentDescription]
 * summarises the rating for screen readers (e.g. "Rated 4 of 5").
 */
@Composable
fun RatingBar(
    rating: Float,
    modifier: Modifier = Modifier,
    maxStars: Int = 5,
    onRatingChange: ((Float) -> Unit)? = null,
    contentDescription: String? = null,
) {
    // NaN passes through coerceIn untouched and roundToInt() throws on
    // it: sanitize first (same degradation as the sliders).
    val safeRating = if (rating.isNaN()) 0f else rating
    // Stars compose eagerly in a Row: an absurd maxStars (caller passing
    // a server total by mistake) would hang/OOM composition — clamp.
    val safeMaxStars = maxStars.coerceIn(0, MAX_RATING_STARS)
    val filled = safeRating.coerceIn(0f, safeMaxStars.toFloat()).roundToInt()
    // Merge descendants ONLY when read-only: merging an interactive bar
    // would collapse the per-star radio semantics/actions into one node
    // and screen readers could no longer adjust each star.
    val merge = onRatingChange == null
    Row(
        modifier = modifier.semantics(mergeDescendants = merge) {
            contentDescription?.let { this.contentDescription = it }
            // (Single-selected radio semantics are published per-star
            // below: exactly the star at the rating boundary is selected.)
        },
        horizontalArrangement = Arrangement.spacedBy(Theme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(safeMaxStars) { index ->
            val isFilled = index < filled
            val starLabel = if (onRatingChange != null) {
                stringResource(
                    com.template.uikit.R.string.uikit_rating_star,
                    index + 1,
                    safeMaxStars,
                )
            } else {
                null
            }
            // 48dp touch target (design-system minimum); the 24dp glyph
            // stays optically centred inside it.
            val starModifier = Modifier
                .size(Theme.spacing.fieldHeight)
                .testTag("rating_star_$index")
                .then(
                    if (onRatingChange != null) {
                        Modifier
                            .semantics {
                                starLabel?.let { label -> this.contentDescription = label }
                                role = Role.RadioButton
                                selected = index == filled - 1
                            }
                            .clickable(role = Role.RadioButton) { onRatingChange((index + 1).toFloat()) }
                    } else {
                        Modifier
                    },
                )
            Box(modifier = starModifier, contentAlignment = Alignment.Center) {
                Icon(
                    icon = Icons.Star,
                    contentDescription = null,
                    tint = if (isFilled) IconTint.PRIMARY else IconTint.ON_SURFACE_VARIANT,
                    modifier = Modifier.size(Theme.spacing.xl),
                )
            }
        }
    }
}

/**
 * Stat tile for telemetry-style metrics (canopy %, soil moisture…): label,
 * large tabular value, optional supporting line and determinate progress.
 */
@Composable
fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    progress: Float? = null,
) {
    Card(modifier = modifier.widthIn(min = 140.dp)) {
        Column(
            modifier = Modifier.padding(Theme.spacing.md),
            verticalArrangement = Arrangement.spacedBy(Theme.spacing.xs),
        ) {
            Text(text = label, role = TextRole.LABEL_MEDIUM, color = TextColor.ON_SURFACE_VARIANT)
            Text(text = value, role = TextRole.TITLE_LARGE, tabularNums = true)
            if (progress != null) {
                LinearProgressIndicator(
                    progress = progress.coerceIn(0f, 1f),
                    modifier = Modifier.padding(top = Theme.spacing.xs),
                )
            }
            if (supportingText != null) {
                Text(text = supportingText, role = TextRole.BODY_SMALL, color = TextColor.ON_SURFACE_VARIANT)
            }
        }
    }
}

/**
 * Horizontal step indicator: numbered discs joined by a track, labels
 * under completed/current steps. Steps before [currentIndex] are done,
 * [currentIndex] is current, the rest are upcoming.
 */
@Composable
fun Stepper(
    steps: List<String>,
    currentIndex: Int,
    modifier: Modifier = Modifier,
) {
    val current = currentIndex.coerceIn(0, (steps.size - 1).coerceAtLeast(0))
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.Top,
    ) {
        steps.forEachIndexed { index, label ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                index < current -> Theme.colors.primary
                                index == current -> Theme.colors.primaryContainer
                                else -> Theme.colors.surfaceVariant
                            },
                        )
                        // Not a Tab (no tablist parent, not interactive):
                        // publish position+label once here and silence the
                        // duplicate label Text below.
                        .semantics(mergeDescendants = true) {
                            contentDescription = "${index + 1}. $label"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (index < current) {
                        Icon(
                            icon = Icons.Check,
                            contentDescription = null,
                            tint = IconTint.ON_PRIMARY,
                            modifier = Modifier.size(Theme.spacing.iconSm),
                        )
                    } else {
                        Text(
                            text = "${index + 1}",
                            role = TextRole.LABEL_LARGE,
                            color = when {
                                index == current -> TextColor.ON_PRIMARY_CONTAINER
                                else -> TextColor.ON_SURFACE_VARIANT
                            },
                        )
                    }
                }
                Text(
                    text = label,
                    role = TextRole.LABEL_SMALL,
                    color = if (index == current) TextColor.ON_SURFACE else TextColor.ON_SURFACE_VARIANT,
                    modifier = Modifier
                        .padding(top = Theme.spacing.xs)
                        .clearAndSetSemantics { },
                )
            }
            if (index < steps.lastIndex) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = Theme.spacing.lg)
                        .size(height = 2.dp, width = 0.dp)
                        .background(
                            if (index < current) Theme.colors.primary else Theme.colors.outlineVariant,
                        ),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun DisplayPreview() {
    Theme {
        Column(
            modifier = Modifier.padding(Theme.spacing.md),
            verticalArrangement = Arrangement.spacedBy(Theme.spacing.md),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(Theme.spacing.md)) {
                Avatar(name = "Elena Vance")
                AvatarStack(names = listOf("Ana A", "Ben B", "Cid C", "Dee D", "Eli E"))
            }
            RatingBar(rating = 4f, contentDescription = "Rated 4 of 5")
            MetricTile(label = "Canopy cover", value = "74.5%", supportingText = "Sector 4 average", progress = 0.745f)
            Stepper(steps = listOf("Capture", "Review", "Sync"), currentIndex = 1)
        }
    }
}
