package eu.kanade.presentation.library.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import eu.kanade.core.preference.PreferenceMutableState
import eu.kanade.tachiyomi.ui.library.LibraryItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mihon.feature.ranking.PageRef
import mihon.feature.ranking.RankingLibraryPage
import mihon.feature.ranking.RankingTab
import mihon.feature.ranking.buildPageOrder
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.screens.EmptyScreen
import kotlin.time.Duration.Companion.seconds

@Composable
fun LibraryContent(
    categories: List<Category>,
    searchQuery: String?,
    selection: Set<Long>,
    contentPadding: PaddingValues,
    currentPage: Int,
    hasActiveFilters: Boolean,
    showPageTabs: Boolean,
    onChangeCurrentPage: (Int) -> Unit,
    onClickManga: (Long) -> Unit,
    onContinueReadingClicked: ((LibraryManga) -> Unit)?,
    onToggleSelection: (Category, LibraryManga) -> Unit,
    onToggleRangeSelection: (Category, LibraryManga) -> Unit,
    onRefresh: suspend () -> Boolean,
    onGlobalSearchClicked: () -> Unit,
    getItemCountForCategory: (Category) -> Int?,
    getDisplayMode: (Int) -> PreferenceMutableState<LibraryDisplayMode>,
    getColumnsForOrientation: (Boolean) -> PreferenceMutableState<Int>,
    getItemsForCategory: (Category) -> List<LibraryItem>,
    rankingTabs: List<RankingTab>,
    hiddenCategoryIds: Set<Long>,
    getLibraryItem: (Long) -> LibraryItem?,
    onChangeRankingTab: (Long?) -> Unit,
) {
    Column(
        modifier = Modifier.padding(
            top = contentPadding.calculateTopPadding(),
            start = contentPadding.calculateStartPadding(LocalLayoutDirection.current),
            end = contentPadding.calculateEndPadding(LocalLayoutDirection.current),
        ),
    ) {
        // Regular (category) tabs and ranking tabs, in the order they're shown, minus hidden ones
        val visibleRankingTabs = rankingTabs.filterNot { it.hidden }
        val pages = remember(categories, visibleRankingTabs, hiddenCategoryIds) {
            buildPageOrder(rankingTabs.map { it.id to it.position }, categories.size)
                .filter { page ->
                    when (page) {
                        is PageRef.Regular -> categories[page.index].id !in hiddenCategoryIds
                        is PageRef.Ranking -> visibleRankingTabs.any { it.id == page.id }
                    }
                }
        }
        if (pages.isEmpty()) {
            EmptyScreen(message = "All library tabs are hidden. You can show them again in Settings → Library.")
            return@Column
        }
        val pagerState = rememberPagerState(
            pages.indexOf(PageRef.Regular(currentPage)).coerceAtLeast(0),
        ) { pages.size }

        val scope = rememberCoroutineScope()
        var rankingDragging by remember { mutableStateOf(false) }
        var isRefreshing by remember(pagerState.currentPage) { mutableStateOf(false) }

        if (showPageTabs) {
            LaunchedEffect(pages.size) {
                if (pages.isNotEmpty() && pages.size <= pagerState.currentPage) {
                    pagerState.scrollToPage(pages.size - 1)
                }
            }
            LibraryTabs(
                pages = pages,
                categories = categories,
                rankingTabs = visibleRankingTabs,
                pagerState = pagerState,
                getItemCountForCategory = getItemCountForCategory,
                onTabItemClick = {
                    scope.launch {
                        pagerState.animateScrollToPage(it)
                    }
                },
            )
        }

        PullRefresh(
            refreshing = isRefreshing,
            enabled = selection.isEmpty() && !rankingDragging,
            onRefresh = {
                scope.launch {
                    if (!onRefresh()) return@launch
                    // Fake refresh status but hide it after a second as it's a long running task
                    isRefreshing = true
                    delay(1.seconds)
                    isRefreshing = false
                }
            },
        ) {
            LibraryPager(
                state = pagerState,
                contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
                hasActiveFilters = hasActiveFilters,
                selection = selection,
                searchQuery = searchQuery,
                onGlobalSearchClicked = onGlobalSearchClicked,
                getPage = { page -> pages.getOrNull(page) },
                rankingDragging = rankingDragging,
                rankingContent = { tabId, padding, columns, displayMode ->
                    RankingLibraryPage(
                        tabId = tabId,
                        searchQuery = searchQuery,
                        contentPadding = padding,
                        columns = columns,
                        displayMode = displayMode,
                        getLibraryItem = getLibraryItem,
                        onClickManga = onClickManga,
                        onDraggingChange = { rankingDragging = it },
                    )
                },
                getCategoryForPage = { index -> categories[index] },
                getDisplayMode = getDisplayMode,
                getColumnsForOrientation = getColumnsForOrientation,
                getItemsForCategory = getItemsForCategory,
                onClickManga = { category, manga ->
                    if (selection.isNotEmpty()) {
                        onToggleSelection(category, manga)
                    } else {
                        onClickManga(manga.manga.id)
                    }
                },
                onLongClickManga = onToggleRangeSelection,
                onClickContinueReading = onContinueReadingClicked,
            )
        }

        LaunchedEffect(pagerState.currentPage, pages) {
            when (val page = pages.getOrNull(pagerState.currentPage)) {
                is PageRef.Regular -> {
                    onChangeRankingTab(null)
                    onChangeCurrentPage(page.index)
                }
                is PageRef.Ranking -> {
                    onChangeRankingTab(page.id)
                    // Keep the nearest regular tab to the left as the "current category"
                    val nearestRegular = pages
                        .take(pagerState.currentPage)
                        .filterIsInstance<PageRef.Regular>()
                        .lastOrNull()
                    onChangeCurrentPage(nearestRegular?.index ?: 0)
                }
                null -> {}
            }
        }
    }
}
