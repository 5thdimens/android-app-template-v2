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
import androidx.compose.foundation.pager.VerticalPager as FoundationVerticalPager
import androidx.compose.foundation.pager.PagerState as FoundationPagerState
import androidx.compose.foundation.pager.rememberPagerState as FoundationRememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.carousel.CarouselItemScope
import androidx.compose.material3.carousel.CarouselState as MaterialCarouselState
import androidx.compose.material3.carousel.HorizontalMultiBrowseCarousel as MaterialHorizontalMultiBrowseCarousel
import androidx.compose.material3.carousel.HorizontalUncontainedCarousel as MaterialHorizontalUncontainedCarousel
import androidx.compose.material3.carousel.rememberCarouselState as MaterialRememberCarouselState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Theme

/** Upper bound on eagerly composed [CarouselDots] (see clamp there). */
private const val MAX_CAROUSEL_DOTS = 100

/**
 * Ui-kit-owned carousel state (wraps Material `CarouselState`) so callers
 * can read/control scroll position without importing Material3 types.
 */
@OptIn(ExperimentalMaterial3Api::class)
class CarouselState internal constructor(
    internal val delegate: MaterialCarouselState,
    private val scope: CoroutineScope,
) {
    val currentItem: Int get() = delegate.currentItem
    val canScrollForward: Boolean get() = delegate.canScrollForward
    val canScrollBackward: Boolean get() = delegate.canScrollBackward
    val isScrollInProgress: Boolean get() = delegate.isScrollInProgress

    suspend fun scrollToItem(index: Int) = delegate.scrollToItem(index)

    suspend fun animateScrollToItem(index: Int) = delegate.animateScrollToItem(index)

    /** Fire-and-forget animated scroll for click handlers (no caller coroutine). */
    fun animateScrollToItemAsync(index: Int) {
        scope.launch { delegate.animateScrollToItem(index) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberCarouselState(itemCount: () -> Int): CarouselState {
    val scope = rememberCoroutineScope()
    // Foundation pager/lazy-layout counts must be >= 0 (probed:
    // IllegalArgumentException "size should be >=0" at measure).
    val delegate = MaterialRememberCarouselState(itemCount = { itemCount().coerceAtLeast(0) })
    return remember(delegate, scope) { CarouselState(delegate, scope) }
}

/**
 * Multi-browse horizontal carousel (large hero item + peeking next items).
 * When [state] is supplied, ITS item-count lambda governs the carousel
 * and [itemCount] is ignored (the count lives with the remembered state)
 * — pass the same count to both or omit [state].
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
    state: CarouselState? = null,
    preferredItemWidth: Dp = 180.dp,
    contentPadding: PaddingValues? = null,
    content: @Composable CarouselItemScope.(index: Int) -> Unit,
) {
    val internalState = rememberCarouselState(itemCount = { itemCount })
    MaterialHorizontalMultiBrowseCarousel(
        state = (state ?: internalState).delegate,
        modifier = modifier,
        preferredItemWidth = preferredItemWidth,
        contentPadding = contentPadding ?: PaddingValues(horizontal = Theme.spacing.md),
    ) { index ->
        content(index)
    }
}

/**
 * Uncontained horizontal carousel (items size to [itemWidth], edge-to-edge bleed).
 * When [state] is supplied, its item-count lambda governs and [itemCount]
 * is ignored (see [HorizontalMultiBrowseCarousel]). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HorizontalUncontainedCarousel(
    itemCount: Int,
    modifier: Modifier = Modifier,
    state: CarouselState? = null,
    itemWidth: Dp = 160.dp,
    itemSpacing: Dp? = null,
    contentPadding: PaddingValues? = null,
    content: @Composable CarouselItemScope.(index: Int) -> Unit,
) {
    val internalState = rememberCarouselState(itemCount = { itemCount })
    MaterialHorizontalUncontainedCarousel(
        state = (state ?: internalState).delegate,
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
 * read/control the page without importing foundation pager types.
 * Reading the `val`s in composition subscribes to page changes (dots,
 * counters); the scroll functions are for programmatic page changes.
 */
class PagerState internal constructor(
    internal val delegate: FoundationPagerState,
    private val scope: CoroutineScope,
) {
    val currentPage: Int get() = delegate.currentPage
    val settledPage: Int get() = delegate.settledPage
    val targetPage: Int get() = delegate.targetPage
    val pageCount: Int get() = delegate.pageCount
    val isScrollInProgress: Boolean get() = delegate.isScrollInProgress
    val currentPageOffsetFraction: Float get() = delegate.currentPageOffsetFraction

    suspend fun scrollToPage(page: Int) = delegate.scrollToPage(page)

    suspend fun animateScrollToPage(page: Int) = delegate.animateScrollToPage(page)

    /** Fire-and-forget animated scroll for click handlers (no caller coroutine). */
    fun animateScrollToPageAsync(page: Int) {
        scope.launch { delegate.animateScrollToPage(page) }
    }
}

@Composable
fun rememberPagerState(
    pageCount: () -> Int,
    initialPage: Int = 0,
): PagerState {
    val scope = rememberCoroutineScope()
    val delegate = FoundationRememberPagerState(
        // Foundation throws IndexOutOfBounds on a negative initial page
        // (probed); over-large pages are coerced by the foundation itself.
        initialPage = initialPage.coerceAtLeast(0),
        // Foundation pager crashes on a negative count (interval list
        // size >= 0): clamp at the wrapper seam so a caller-computed
        // count (e.g. items.size - 1 gone wrong) degrades to empty.
        pageCount = { pageCount().coerceAtLeast(0) },
    )
    return remember(delegate, scope) { PagerState(delegate, scope) }
}

/**
 * Full-bleed horizontal pager (the stitch Submission Detail hero gallery).
 * When [state] is supplied, its page-count lambda governs and [pageCount]
 * is ignored. */
@Composable
fun HorizontalPager(
    pageCount: Int,
    modifier: Modifier = Modifier,
    state: PagerState? = null,
    /** False locks page changes to programmatic scrolls only. */
    userScrollEnabled: Boolean = true,
    content: @Composable (page: Int) -> Unit,
) {
    val internalState = rememberPagerState(pageCount = { pageCount })
    val effective = state ?: internalState
    FoundationHorizontalPager(
        state = effective.delegate,
        modifier = modifier,
        userScrollEnabled = userScrollEnabled,
    ) { page ->
        content(page)
    }
}

/**
 * Full-bleed vertical pager (top-to-bottom page flow); same state contract
 * as [HorizontalPager] (a supplied [state]'s count lambda governs). */
@Composable
fun VerticalPager(
    pageCount: Int,
    modifier: Modifier = Modifier,
    state: PagerState? = null,
    userScrollEnabled: Boolean = true,
    content: @Composable (page: Int) -> Unit,
) {
    val internalState = rememberPagerState(pageCount = { pageCount })
    val effective = state ?: internalState
    FoundationVerticalPager(
        state = effective.delegate,
        modifier = modifier,
        userScrollEnabled = userScrollEnabled,
    ) { page ->
        content(page)
    }
}

/**
 * Page-indicator pill: black scrim (50% alpha) carrying 6dp dots,
 * active dot fully opaque white, inactive dots at 45% (detail hero spec).
 * Decorative by design: the pager itself carries the paging accessibility
 * actions and page semantics, so the dots intentionally publish none.
 * The scrim is the always-black `scrim` role (not `inverseSurface`,
 * which flips near-white in dark mode and would strand white dots)
 * and the dots use `onPrimary` — white in both modes.
 */
@Composable
fun CarouselDots(
    pageCount: Int,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
) {
    val spacing = Theme.spacing
    // Zero/negative pages render nothing (no empty pill); an out-of-range
    // selection highlights the nearest real dot instead of none.
    val safeCount = pageCount.coerceIn(0, MAX_CAROUSEL_DOTS)
    if (safeCount == 0) return
    val safeSelected = selectedIndex.coerceIn(0, safeCount - 1)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Theme.colors.scrim.copy(alpha = 0.5f)),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(spacing.gapXs),
            modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xs),
        ) {
            // Dots compose eagerly in a Row: clamp absurd counts (e.g. a
            // server total passed by mistake) so they cannot hang/OOM.
            repeat(safeCount) { index ->
                Box(
                    modifier = Modifier
                        .size(spacing.gapXs)
                        .clip(CircleShape)
                        .background(
                            Theme.colors.onPrimary.copy(
                                alpha = if (index == safeSelected) 1f else 0.45f,
                            ),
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
