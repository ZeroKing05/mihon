package eu.kanade.presentation.library.components

import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.category.visualName
import mihon.feature.ranking.PageRef
import mihon.feature.ranking.RankingTab
import tachiyomi.domain.category.model.Category
import tachiyomi.presentation.core.components.material.TabText

@Composable
internal fun LibraryTabs(
    pages: List<PageRef>,
    categories: List<Category>,
    rankingTabs: List<RankingTab>,
    pagerState: PagerState,
    getItemCountForCategory: (Category) -> Int?,
    onTabItemClick: (Int) -> Unit,
) {
    if (pages.isEmpty()) return
    val currentPageIndex = pagerState.currentPage.coerceAtMost(pages.lastIndex)
    PrimaryScrollableTabRow(
        selectedTabIndex = currentPageIndex,
        edgePadding = 0.dp,
    ) {
        pages.forEachIndexed { index, page ->
            Tab(
                selected = currentPageIndex == index,
                onClick = { onTabItemClick(index) },
                text = {
                    when (page) {
                        is PageRef.Regular -> {
                            val category = categories[page.index]
                            TabText(
                                text = category.visualName,
                                badgeCount = getItemCountForCategory(category),
                            )
                        }
                        is PageRef.Ranking -> {
                            TabText(
                                text = rankingTabs.firstOrNull { it.id == page.id }?.name.orEmpty(),
                                badgeCount = null,
                            )
                        }
                    }
                },
                unselectedContentColor = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
