package mihon.feature.ranking

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.manga.components.MangaCover
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Add
import mihon.icons.materialsymbols.rounded.Close
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.plus

/**
 * The "Ranking" page shown as the first tab in the library.
 * Shows ranked entries as a grid (#1 top left, then left to right).
 * Long-press an entry to start rearranging; then drag entries around and tap Done.
 */
@Composable
fun RankingLibraryPage(
    contentPadding: PaddingValues,
    columns: Int,
    onClickManga: (Long) -> Unit,
) {
    val viewModel = metroViewModel<RankingViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()

    val successState = state as? RankingScreenState.Success
    if (successState == null) {
        LoadingScreen(Modifier.padding(contentPadding))
        return
    }

    var arranging by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(successState.ranked.isEmpty()) {
        if (successState.ranked.isEmpty()) arranging = false
    }
    BackHandler(enabled = arranging) { arranging = false }

    val haptic = LocalHapticFeedback.current

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = MaterialTheme.padding.medium, end = MaterialTheme.padding.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = when {
                    arranging -> "Drag to rearrange · ✕ removes"
                    successState.ranked.isEmpty() -> "Your ranking"
                    else -> "${successState.ranked.size} ranked · long-press to rearrange"
                },
                style = MaterialTheme.typography.labelLarge,
                color = if (arranging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (arranging) {
                TextButton(onClick = { arranging = false }) {
                    Text(text = "Done")
                }
            } else {
                TextButton(onClick = { viewModel.showDialog(RankingDialog.Add) }) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.padding(end = MaterialTheme.padding.extraSmall),
                    )
                    Text(text = "Add")
                }
            }
        }

        Box(modifier = Modifier.weight(1f)) {
            if (successState.ranked.isEmpty()) {
                EmptyScreen(
                    message = "Nothing ranked yet. Long-press manhwa in your library and tap Rank, or tap Add.",
                    modifier = Modifier.padding(contentPadding),
                )
            } else {
                RankingGrid(
                    ranked = successState.ranked,
                    columns = columns,
                    contentPadding = contentPadding,
                    arranging = arranging,
                    onClickManga = { onClickManga(it.id) },
                    onLongClickManga = {
                        if (!arranging) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            arranging = true
                        }
                    },
                    onRemove = viewModel::remove,
                    onOrderChanged = viewModel::saveOrder,
                )
            }
        }
    }

    when (successState.dialog) {
        null -> {}
        RankingDialog.Add -> AddToRankingDialog(
            unranked = successState.unranked,
            onAdd = viewModel::add,
            onDismissRequest = viewModel::dismissDialog,
        )
    }
}

@Composable
private fun RankingGrid(
    ranked: List<Manga>,
    columns: Int,
    contentPadding: PaddingValues,
    arranging: Boolean,
    onClickManga: (Manga) -> Unit,
    onLongClickManga: () -> Unit,
    onRemove: (Manga) -> Unit,
    onOrderChanged: (List<Manga>) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val items = remember { ranked.toMutableStateList() }
    val gridState = rememberLazyGridState()
    val reorderableState = rememberReorderableLazyGridState(gridState) { from, to ->
        val item = items.removeAt(from.index)
        items.add(to.index, item)
        onOrderChanged(items.toList())
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    LaunchedEffect(ranked) {
        if (!reorderableState.isAnyItemDragging) {
            items.clear()
            items.addAll(ranked)
        }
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
                    arranging = arranging,
                    isDragging = isDragging,
                    onClick = { if (!arranging) onClickManga(manga) },
                    onLongClick = onLongClickManga,
                    onRemove = { onRemove(manga) },
                    modifier = Modifier.draggableHandle(enabled = arranging),
                )
            }
        }
    }
}

@Composable
private fun RankingGridItem(
    manga: Manga,
    rank: Int,
    arranging: Boolean,
    isDragging: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .scale(if (isDragging) 1.05f else 1f)
            .alpha(if (arranging && !isDragging) 0.9f else 1f)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(4.dp),
    ) {
        Box {
            MangaCover.Book(
                data = manga.asMangaCover(),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "#$rank",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = rankTextColor(rank),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .background(rankColor(rank), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
            if (arranging) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(28.dp)
                        .background(MaterialTheme.colorScheme.errorContainer, CircleShape)
                        .clickable(onClick = onRemove),
                ) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Close,
                        contentDescription = "Remove from ranking",
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        Text(
            text = manga.title,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun rankColor(rank: Int): Color {
    return when (rank) {
        1 -> Color(0xFFD4A017)
        2 -> Color(0xFFB0B8C0)
        3 -> Color(0xFFB87333)
        else -> MaterialTheme.colorScheme.primary
    }
}

@Composable
private fun rankTextColor(rank: Int): Color {
    return when (rank) {
        1, 2, 3 -> Color.Black
        else -> MaterialTheme.colorScheme.onPrimary
    }
}

@Composable
private fun AddToRankingDialog(
    unranked: List<Manga>,
    onAdd: (Manga) -> Unit,
    onDismissRequest: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(unranked, query) {
        if (query.isBlank()) unranked else unranked.filter { it.title.contains(query.trim(), ignoreCase = true) }
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = "Add to ranking") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(text = "Search your library") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (filtered.isEmpty()) {
                    Text(
                        text = if (unranked.isEmpty()) "Everything in your library is ranked." else "No matches.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = MaterialTheme.padding.medium),
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                        items(
                            items = filtered,
                            key = { "unranked-${it.id}" },
                        ) { manga ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onAdd(manga) }
                                    .padding(vertical = MaterialTheme.padding.extraSmall),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MangaCover.Book(
                                    data = manga.asMangaCover(),
                                    modifier = Modifier.height(48.dp),
                                )
                                Text(
                                    text = manga.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(horizontal = MaterialTheme.padding.medium),
                                )
                                Icon(
                                    imageVector = MaterialSymbols.Rounded.Add,
                                    contentDescription = "Add",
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
    )
}
