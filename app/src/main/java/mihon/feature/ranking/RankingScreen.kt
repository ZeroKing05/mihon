package mihon.feature.ranking

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Add
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.DragHandle
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.components.material.topSmallPaddingValues
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.plus
import tachiyomi.presentation.core.util.shouldExpandFAB

class RankingScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val viewModel = metroViewModel<RankingViewModel>()
        val state by viewModel.state.collectAsStateWithLifecycle()

        if (state is RankingScreenState.Loading) {
            LoadingScreen()
            return
        }
        val successState = state as RankingScreenState.Success

        val lazyListState = rememberLazyListState()
        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = "My ranking",
                    subtitle = if (successState.ranked.isEmpty()) null else "${successState.ranked.size} ranked",
                    navigateUp = navigator::pop,
                    scrollBehavior = scrollBehavior,
                )
            },
            floatingActionButton = {
                SmallExtendedFloatingActionButton(
                    text = { Text(text = "Add") },
                    icon = { Icon(imageVector = MaterialSymbols.Rounded.Add, contentDescription = null) },
                    onClick = { viewModel.showDialog(RankingDialog.Add) },
                    expanded = lazyListState.shouldExpandFAB(),
                )
            },
        ) { paddingValues ->
            if (successState.ranked.isEmpty()) {
                EmptyScreen(
                    message = "Nothing ranked yet. Tap Add to pick manhwa from your library.",
                    modifier = Modifier.padding(paddingValues),
                )
            } else {
                RankingContent(
                    ranked = successState.ranked,
                    lazyListState = lazyListState,
                    paddingValues = paddingValues,
                    onClickManga = { navigator.push(MangaScreen(it.id)) },
                    onClickRank = { manga, rank -> viewModel.showDialog(RankingDialog.Move(manga, rank)) },
                    onRemove = viewModel::remove,
                    onOrderChanged = viewModel::saveOrder,
                )
            }
        }

        when (val dialog = successState.dialog) {
            null -> {}
            RankingDialog.Add -> AddToRankingDialog(
                unranked = successState.unranked,
                onAdd = viewModel::add,
                onDismissRequest = viewModel::dismissDialog,
            )
            is RankingDialog.Move -> MoveRankDialog(
                manga = dialog.manga,
                currentRank = dialog.currentRank,
                maxRank = successState.ranked.size,
                onMove = { viewModel.moveTo(dialog.manga, it) },
                onDismissRequest = viewModel::dismissDialog,
            )
        }
    }
}

@Composable
private fun RankingContent(
    ranked: List<Manga>,
    lazyListState: LazyListState,
    paddingValues: PaddingValues,
    onClickManga: (Manga) -> Unit,
    onClickRank: (Manga, Int) -> Unit,
    onRemove: (Manga) -> Unit,
    onOrderChanged: (List<Manga>) -> Unit,
) {
    val items = remember { ranked.toMutableStateList() }
    val reorderableState = rememberReorderableLazyListState(lazyListState, paddingValues) { from, to ->
        val item = items.removeAt(from.index)
        items.add(to.index, item)
        onOrderChanged(items.toList())
    }

    LaunchedEffect(ranked) {
        if (!reorderableState.isAnyItemDragging) {
            items.clear()
            items.addAll(ranked)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = lazyListState,
        contentPadding = paddingValues +
            topSmallPaddingValues +
            PaddingValues(horizontal = MaterialTheme.padding.medium),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        items(
            items = items,
            key = { "ranked-${it.id}" },
        ) { manga ->
            ReorderableItem(reorderableState, "ranked-${manga.id}") {
                val rank = items.indexOfFirst { it.id == manga.id } + 1
                RankingListItem(
                    modifier = Modifier.animateItem(),
                    manga = manga,
                    rank = rank,
                    onClick = { onClickManga(manga) },
                    onClickRank = { onClickRank(manga, rank) },
                    onRemove = { onRemove(manga) },
                )
            }
        }
    }
}

@Composable
private fun ReorderableCollectionItemScope.RankingListItem(
    manga: Manga,
    rank: Int,
    onClick: () -> Unit,
    onClickRank: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ElevatedCard(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = MaterialTheme.padding.small)
                .padding(end = MaterialTheme.padding.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = MaterialSymbols.Rounded.DragHandle,
                contentDescription = "Drag to reorder",
                modifier = Modifier
                    .padding(MaterialTheme.padding.medium)
                    .draggableHandle(),
            )
            Text(
                text = "#$rank",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = rankColor(rank),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .width(52.dp)
                    .clickable(onClick = onClickRank)
                    .padding(vertical = MaterialTheme.padding.small),
            )
            MangaCover.Book(
                data = manga.asMangaCover(),
                modifier = Modifier.height(64.dp),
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
            IconButton(onClick = onRemove) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Close,
                    contentDescription = "Remove from ranking",
                )
            }
        }
    }
}

@Composable
private fun rankColor(rank: Int): Color {
    return when (rank) {
        1 -> Color(0xFFD4A017)
        2 -> Color(0xFF9EA7B0)
        3 -> Color(0xFFB87333)
        else -> MaterialTheme.colorScheme.primary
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

@Composable
private fun MoveRankDialog(
    manga: Manga,
    currentRank: Int,
    maxRank: Int,
    onMove: (Int) -> Unit,
    onDismissRequest: () -> Unit,
) {
    var text by remember { mutableStateOf(currentRank.toString()) }
    val position = text.toIntOrNull()
    val valid = position != null && position in 1..maxRank

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = "Move to rank") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                Text(
                    text = manga.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { new -> text = new.filter { it.isDigit() }.take(5) },
                    label = { Text(text = "Rank (1–$maxRank)") },
                    singleLine = true,
                    isError = text.isNotEmpty() && !valid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = { position?.let(onMove) },
            ) {
                Text(text = "Move")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = "Cancel")
            }
        },
    )
}
