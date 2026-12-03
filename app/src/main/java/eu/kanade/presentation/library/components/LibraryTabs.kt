package eu.kanade.presentation.library.components

import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.category.visualName
import tachiyomi.domain.category.model.Category
import tachiyomi.presentation.core.components.material.TabText

@Composable
internal fun LibraryTabs(
    categories: List<Category>,
    rankingPage: Int,
    pagerState: PagerState,
    getItemCountForCategory: (Category) -> Int?,
    onTabItemClick: (Int) -> Unit,
) {
    val pageCount = categories.size + 1
    val currentPageIndex = pagerState.currentPage.coerceAtMost(pageCount - 1)
    PrimaryScrollableTabRow(
        selectedTabIndex = currentPageIndex,
        edgePadding = 0.dp,
    ) {
        for (page in 0 until pageCount) {
            val category = when {
                page < rankingPage -> categories[page]
                page == rankingPage -> null
                else -> categories[page - 1]
            }
            Tab(
                selected = currentPageIndex == page,
                onClick = { onTabItemClick(page) },
                text = {
                    if (category == null) {
                        TabText(text = "Ranking", badgeCount = null)
                    } else {
                        TabText(
                            text = category.visualName,
                            badgeCount = getItemCountForCategory(category),
                        )
                    }
                },
                unselectedContentColor = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
