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
import eu.kanade.presentation.manga.components.MangaCover
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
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
    contentPadding: PaddingValues,
    columns: Int,
    displayMode: LibraryDisplayMode,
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

    if (successState.ranked.isEmpty()) {
        EmptyScreen(
            message = "Nothing ranked yet. Long-press manhwa in your library and tap Rank, " +
                "or use ⋮ → Add to ranking.",
            modifier = Modifier.padding(contentPadding),
        )
        return
    }

    RankingGrid(
        ranked = successState.ranked,
        columns = columns,
        displayMode = displayMode,
        contentPadding = contentPadding,
        onClickManga = { onClickManga(it.id) },
        onOrderChanged = viewModel::saveOrder,
        onDraggingChange = onDraggingChange,
    )
}

@Composable
private fun RankingGrid(
    ranked: List<Manga>,
    columns: Int,
    displayMode: LibraryDisplayMode,
    contentPadding: PaddingValues,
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

    LazyVerticalGrid(
        columns = if (columns <= 0) GridCells.Adaptive(128.dp) else GridCells.Fixed(columns),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding + PaddingValues(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(
            items = items,
            key = { "ranked-${it.id}" },
        ) { manga ->
            ReorderableItem(reorderableState, key = "ranked-${manga.id}") { isDragging ->
                val rank = items.indexOfFirst { it.id == manga.id } + 1
                RankingGridItem(
                    manga = manga,
                    rank = rank,
                    displayMode = displayMode,
                    isDragging = isDragging,
                    modifier = Modifier
                        .longPressDraggableHandle(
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

/**
 * Pick library entries to rank, filtered by category ("tag").
 * Ticked = in the ranking; unticking removes it.
 */
@Composable
fun RankingPickerDialog(
    state: RankingScreenState.Success,
    onAdd: (Manga) -> Unit,
    onAddAll: (List<Manga>) -> Unit,
    onRemove: (Manga) -> Unit,
    onDismissRequest: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedCategoryId by rememberSaveable { mutableStateOf<Long?>(null) }

    val filtered = remember(state.entries, query, selectedCategoryId) {
        state.entries.filter { entry ->
            (selectedCategoryId == null || selectedCategoryId in entry.categoryIds) &&
                (query.isBlank() || entry.manga.title.contains(query.trim(), ignoreCase = true))
        }
    }
    val unrankedShown = filtered.filterNot { it.manga.id in state.rankedIds }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = "Add to ranking") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                ) {
                    FilterChip(
                        selected = selectedCategoryId == null,
                        onClick = { selectedCategoryId = null },
                        label = { Text(text = "All") },
                    )
                    state.categories.forEach { category ->
                        FilterChip(
                            selected = selectedCategoryId == category.id,
                            onClick = { selectedCategoryId = category.id },
                            label = { Text(text = category.visualName) },
                        )
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(text = "Search") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (filtered.isEmpty()) {
                    Text(
                        text = "Nothing here.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = MaterialTheme.padding.medium),
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(
                            items = filtered,
                            key = { "pick-${it.manga.id}" },
                        ) { entry ->
                            val ranked = entry.manga.id in state.rankedIds
                            val toggle = { if (ranked) onRemove(entry.manga) else onAdd(entry.manga) }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(onClick = toggle)
                                    .padding(vertical = MaterialTheme.padding.extraSmall),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MangaCover.Book(
                                    data = entry.manga.asMangaCover(),
                                    modifier = Modifier.height(48.dp),
                                )
                                Text(
                                    text = entry.manga.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(horizontal = MaterialTheme.padding.medium),
                                )
                                Checkbox(
                                    checked = ranked,
                                    onCheckedChange = { toggle() },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = "Done")
            }
        },
        dismissButton = {
            TextButton(
                enabled = unrankedShown.isNotEmpty(),
                onClick = { onAddAll(unrankedShown.map { it.manga }) },
            ) {
                Text(text = "Add all shown")
            }
        },
    )
}
