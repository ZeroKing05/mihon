package mihon.feature.ranking

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.category.visualName
import eu.kanade.presentation.library.components.DownloadsBadge
import eu.kanade.presentation.library.components.LanguageBadge
import eu.kanade.presentation.library.components.UnreadBadge
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.tachiyomi.ui.library.LibraryItem
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.presentation.core.components.BadgeGroup
import tachiyomi.presentation.core.components.FastScrollLazyVerticalGrid
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.plus

/**
 * The "Ranking" page shown as the first tab in the library.
 * Ranked entries are laid out like the library grid (#1 top left, then left to right).
 * Long-press an entry and drag it to move it.
 */
@Composable
fun RankingLibraryPage(
    tabId: Long,
    searchQuery: String?,
    contentPadding: PaddingValues,
    columns: Int,
    displayMode: LibraryDisplayMode,
    getLibraryItem: (Long) -> LibraryItem?,
    onClickManga: (Long) -> Unit,
    onDraggingChange: (Boolean) -> Unit,
) {
    val viewModel = metroViewModel<RankingViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()

    val successState = state as? RankingScreenState.Success
    if (successState == null) {
        LoadingScreen(Modifier.padding(contentPadding))
        return
    }
    val tab = successState.tab(tabId) ?: return

    if (tab.ranked.isEmpty()) {
        EmptyScreen(
            message = "Nothing ranked yet. Long-press manhwa in your library and tap Rank, " +
                "or use ⋮ → Add to ranking.",
            modifier = Modifier.padding(contentPadding),
        )
        return
    }

    key(tabId) {
        RankingGrid(
            ranked = tab.ranked,
            searchQuery = searchQuery,
            columns = columns,
            displayMode = displayMode,
            contentPadding = contentPadding,
            getLibraryItem = getLibraryItem,
            onClickManga = { onClickManga(it.id) },
            onOrderChanged = { viewModel.saveOrder(tabId, it) },
            onDraggingChange = onDraggingChange,
        )
    }
}

@Composable
private fun RankingGrid(
    ranked: List<Manga>,
    searchQuery: String?,
    columns: Int,
    displayMode: LibraryDisplayMode,
    contentPadding: PaddingValues,
    getLibraryItem: (Long) -> LibraryItem?,
    onClickManga: (Manga) -> Unit,
    onOrderChanged: (List<Manga>) -> Unit,
    onDraggingChange: (Boolean) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val currentOnDraggingChange by rememberUpdatedState(onDraggingChange)

    // Local copy that follows the finger; only saved when the item is dropped
    val items = remember { ranked.toMutableStateList() }
    var dragging by remember { mutableStateOf(false) }

    val gridState = rememberLazyGridState()
    val reorderableState = rememberReorderableLazyGridState(gridState) { from, to ->
        val fromIndex = items.indexOfFirst { "ranked-${it.id}" == from.key }
        val toIndex = items.indexOfFirst { "ranked-${it.id}" == to.key }
        if (fromIndex == -1 || toIndex == -1) return@rememberReorderableLazyGridState
        items.add(toIndex, items.removeAt(fromIndex))
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    LaunchedEffect(ranked) {
        if (!dragging) {
            items.clear()
            items.addAll(ranked)
        }
    }

    DisposableEffect(Unit) {
        onDispose { currentOnDraggingChange(false) }
    }

    // Searching shows only matches, each with its real place in the full ranking.
    // Rearranging is turned off while searching.
    val query = searchQuery?.trim().orEmpty()
    val searching = query.isNotEmpty()
    val shown = if (searching) items.filter { it.matchesRankingSearch(query) } else items

    // Jump back to the top once a search is cleared
    var wasSearching by rememberSaveable { mutableStateOf(searching) }
    LaunchedEffect(searching) {
        if (wasSearching && !searching) gridState.scrollToItem(0)
        wasSearching = searching
    }

    if (searching && shown.isEmpty()) {
        EmptyScreen(
            message = "No matches in this ranking",
            modifier = Modifier.padding(contentPadding),
        )
        return
    }

    FastScrollLazyVerticalGrid(
        columns = if (columns <= 0) GridCells.Adaptive(128.dp) else GridCells.Fixed(columns),
        state = gridState,
        thumbAllowed = { !dragging },
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding + PaddingValues(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(
            items = shown,
            key = { "ranked-${it.id}" },
        ) { manga ->
            ReorderableItem(reorderableState, key = "ranked-${manga.id}") { isDragging ->
                val rank = items.indexOfFirst { it.id == manga.id } + 1
                RankingGridItem(
                    manga = manga,
                    libraryItem = getLibraryItem(manga.id),
                    rank = rank,
                    displayMode = displayMode,
                    isDragging = isDragging,
                    modifier = Modifier
                        .longPressDraggableHandle(
                            enabled = !searching,
                            onDragStarted = {
                                dragging = true
                                currentOnDraggingChange(true)
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            },
                            onDragStopped = {
                                dragging = false
                                currentOnDraggingChange(false)
                                onOrderChanged(items.toList())
                            },
                        )
                        .clickable { onClickManga(manga) },
                )
            }
        }
    }
}

@Composable
private fun RankingGridItem(
    manga: Manga,
    libraryItem: LibraryItem?,
    rank: Int,
    displayMode: LibraryDisplayMode,
    isDragging: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(4.dp)
    Column(
        modifier = Modifier
            .graphicsLayer {
                val scale = if (isDragging) 1.06f else 1f
                scaleX = scale
                scaleY = scale
            }
            .then(if (isDragging) Modifier.shadow(8.dp, shape) else Modifier)
            .clip(shape)
            .background(if (isDragging) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
            .then(modifier)
            .padding(4.dp),
    ) {
        Box {
            MangaCover.Book(
                data = manga.asMangaCover(),
                modifier = Modifier.fillMaxWidth(),
            )
            if (libraryItem != null) {
                BadgeGroup(
                    modifier = Modifier
                        .padding(4.dp)
                        .align(Alignment.TopStart),
                ) {
                    DownloadsBadge(count = libraryItem.badges.downloadCount)
                    UnreadBadge(count = libraryItem.badges.unreadCount)
                }
                BadgeGroup(
                    modifier = Modifier
                        .padding(4.dp)
                        .align(Alignment.TopEnd),
                ) {
                    LanguageBadge(
                        isLocal = libraryItem.badges.isLocal,
                        sourceLanguage = libraryItem.badges.sourceLanguage,
                    )
                }
            }
            when (displayMode) {
                LibraryDisplayMode.CompactGrid -> {
                    CompactOverlay(title = manga.title, rank = rank)
                }
                else -> {
                    RankBadge(
                        rank = rank,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(6.dp),
                    )
                }
            }
        }
        if (displayMode == LibraryDisplayMode.ComfortableGrid || displayMode == LibraryDisplayMode.List) {
            Text(
                text = manga.title,
                style = MaterialTheme.typography.titleSmall,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(4.dp),
            )
        }
    }
}

/** Title over the bottom of the cover, like the library's compact grid, with the rank underneath it. */
@Composable
private fun BoxScope.CompactOverlay(title: String, rank: Int) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(bottomStart = 4.dp, bottomEnd = 4.dp))
            .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color(0xAA000000)))
            .fillMaxHeight(0.45f)
            .fillMaxWidth()
            .align(Alignment.BottomCenter),
    )
    Column(
        modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(6.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(
                color = Color.White,
                shadow = Shadow(color = Color.Black, blurRadius = 4f),
            ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        RankBadge(rank = rank)
    }
}

@Composable
private fun RankBadge(rank: Int, modifier: Modifier = Modifier) {
    val (background, foreground) = when (rank) {
        1 -> Color(0xFFD4A017) to Color.Black
        2 -> Color(0xFFB0B8C0) to Color.Black
        3 -> Color(0xFFB87333) to Color.Black
        else -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.onPrimary
    }
    Text(
        text = "#$rank",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = foreground,
        modifier = modifier
            .background(background, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

private fun Manga.matchesRankingSearch(query: String): Boolean {
    return title.contains(query, ignoreCase = true) ||
        author?.contains(query, ignoreCase = true) == true ||
        artist?.contains(query, ignoreCase = true) == true
}
