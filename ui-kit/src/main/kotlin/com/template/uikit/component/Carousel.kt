package com.template.uikit.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager as FoundationHorizontalPager
import androidx.compose.foundation.pager.PagerState as FoundationPagerState
import androidx.compose.foundation.pager.rememberPagerState as FoundationRememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.carousel.CarouselItemScope
import androidx.compose.material3.carousel.HorizontalMultiBrowseCarousel as MaterialHorizontalMultiBrowseCarousel
import androidx.compose.material3.carousel.HorizontalUncontainedCarousel as MaterialHorizontalUncontainedCarousel
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Theme

/**
 * Multi-browse horizontal carousel (large hero item + peeking next items).
 *
 * The [content] receiver (`CarouselItemScope`) is the one deliberate
 * Material-type exposure in this library — like `LazyListScope`, items
 * need the scope's `carouselItem` modifier to size correctly, and there
 * is no token-only way to express it. Everything else (state, sizing,
 * spacing) is owned here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HorizontalMultiBrowseCarousel(
    itemCount: Int,
    modifier: Modifier = Modifier,
    preferredItemWidth: Dp = 180.dp,
    contentPadding: PaddingValues? = null,
    content: @Composable CarouselItemScope.(index: Int) -> Unit,
) {
    val state = rememberCarouselState(itemCount = { itemCount })
    MaterialHorizontalMultiBrowseCarousel(
        state = state,
        modifier = modifier,
        preferredItemWidth = preferredItemWidth,
        contentPadding = contentPadding ?: PaddingValues(horizontal = Theme.spacing.md),
    ) { index ->
        content(index)
    }
}

/** Uncontained horizontal carousel (items size to [itemWidth], edge-to-edge bleed). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HorizontalUncontainedCarousel(
    itemCount: Int,
    modifier: Modifier = Modifier,
    itemWidth: Dp = 160.dp,
    itemSpacing: Dp? = null,
    contentPadding: PaddingValues? = null,
    content: @Composable CarouselItemScope.(index: Int) -> Unit,
) {
    val state = rememberCarouselState(itemCount = { itemCount })
    MaterialHorizontalUncontainedCarousel(
        state = state,
        itemWidth = itemWidth,
        modifier = modifier,
        itemSpacing = itemSpacing ?: Theme.spacing.sm,
        contentPadding = contentPadding ?: PaddingValues(horizontal = Theme.spacing.md),
    ) { index ->
        content(index)
    }
}

/**
 * Ui-kit-owned pager state (wraps the foundation `PagerState`) so features
 * read [currentPage] without importing foundation pager types.
 */
class PagerState internal constructor(
    internal val delegate: FoundationPagerState,
) {
    val currentPage: Int get() = delegate.currentPage
    val pageCount: Int get() = delegate.pageCount
}

@Composable
fun rememberPagerState(pageCount: () -> Int): PagerState {
    val delegate = FoundationRememberPagerState(pageCount = pageCount)
    return remember(delegate) { PagerState(delegate) }
}

/** Full-bleed horizontal pager (the stitch Submission Detail hero gallery). */
@Composable
fun HorizontalPager(
    pageCount: Int,
    modifier: Modifier = Modifier,
    state: PagerState? = null,
    content: @Composable (page: Int) -> Unit,
) {
    val internalState = rememberPagerState(pageCount = { pageCount })
    val effective = state ?: internalState
    FoundationHorizontalPager(
        state = effective.delegate,
        modifier = modifier,
    ) { page ->
        content(page)
    }
}

/**
 * Page-indicator pill: inverse-black scrim (50% alpha) carrying 6dp dots,
 * active dot fully opaque white, inactive dots at 45% (detail hero spec).
 */
@Composable
fun CarouselDots(
    pageCount: Int,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(Theme.colors.inverseSurface.copy(alpha = 0.5f)),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            repeat(pageCount) { index ->
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(
                            Color.White.copy(alpha = if (index == selectedIndex) 1f else 0.45f),
                        ),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Preview(showBackground = true)
@Composable
private fun CarouselPreview() {
    Theme {
        HorizontalUncontainedCarousel(
            itemCount = 5,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = Theme.spacing.md),
        ) { index ->
            Card(modifier = Modifier.height(120.dp)) {
                Text(
                    text = "Item $index",
                    modifier = Modifier.padding(Theme.spacing.md),
                    role = TextRole.TITLE_MEDIUM,
                )
            }
        }
    }
}
