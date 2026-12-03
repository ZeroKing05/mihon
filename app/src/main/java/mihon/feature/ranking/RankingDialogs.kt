package mihon.feature.ranking

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.category.visualName
import eu.kanade.presentation.manga.components.MangaCover
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Edit
import mihon.icons.materialsymbols.rounded.KeyboardArrowLeft
import mihon.icons.materialsymbols.rounded.KeyboardArrowRight
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.presentation.core.components.material.padding

/** Shows whichever ranking dialog is open. */
@Composable
fun RankingDialogs(
    state: RankingScreenState.Success,
    regularTabCount: Int,
    viewModel: RankingViewModel,
    onAddedToRanking: (count: Int, tabName: String) -> Unit,
) {
    when (val dialog = state.dialog) {
        null -> {}
        is RankingDialog.Picker -> {
            val tab = state.tab(dialog.tabId) ?: state.tabs.first()
            RankingPickerDialog(
                state = state,
                tab = tab,
                onChangeTab = { viewModel.showDialog(RankingDialog.Picker(it)) },
                onAdd = { viewModel.add(tab.id, it) },
                onAddAll = { viewModel.addAll(tab.id, it) },
                onRemove = { viewModel.remove(tab.id, it) },
                onDismissRequest = viewModel::dismissDialog,
            )
        }
        is RankingDialog.ChooseTab -> {
            ChooseRankingTabDialog(
                tabs = state.tabs.filterNot { it.hidden },
                onChoose = { tab ->
                    val added = viewModel.addAll(tab.id, dialog.mangas)
                    viewModel.dismissDialog()
                    onAddedToRanking(added, tab.name)
                },
                onDismissRequest = viewModel::dismissDialog,
            )
        }
        RankingDialog.Create -> {
            TabNameDialog(
                title = "New ranking tab",
                initialName = "",
                confirmText = "Create",
                existingNames = state.tabs.map { it.name },
                onConfirm = viewModel::createTab,
                onDismissRequest = viewModel::dismissDialog,
            )
        }
        is RankingDialog.Rename -> {
            TabNameDialog(
                title = "Rename ranking tab",
                initialName = dialog.tab.name,
                confirmText = "Rename",
                existingNames = state.tabs.filterNot { it.id == dialog.tab.id }.map { it.name },
                onConfirm = { viewModel.renameTab(dialog.tab.id, it) },
                onDismissRequest = { viewModel.showDialog(RankingDialog.Manage) },
            )
        }
        RankingDialog.Manage -> {
            ManageRankingTabsDialog(
                state = state,
                regularTabCount = regularTabCount,
                onMove = { tab, direction -> viewModel.moveTab(tab.id, direction, regularTabCount) },
                onRename = { viewModel.showDialog(RankingDialog.Rename(it)) },
                onDelete = { viewModel.deleteTab(it.id) },
                onCreate = { viewModel.showDialog(RankingDialog.Create) },
                onDismissRequest = viewModel::dismissDialog,
            )
        }
    }
}

/**
 * Pick library entries to rank, filtered by category ("tag").
 * Ticked = in the ranking; unticking removes it.
 */
@Composable
private fun RankingPickerDialog(
    state: RankingScreenState.Success,
    tab: RankingTab,
    onChangeTab: (Long) -> Unit,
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
    val unrankedShown = filtered.filterNot { it.manga.id in tab.rankedIds }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = "Add to ${tab.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                val tabOptions = state.tabs.filter { !it.hidden || it.id == tab.id }
                if (tabOptions.size > 1) {
                    Text(text = "Ranking tab", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                    ) {
                        tabOptions.forEach { option ->
                            FilterChip(
                                selected = option.id == tab.id,
                                onClick = { onChangeTab(option.id) },
                                label = { Text(text = option.name) },
                            )
                        }
                    }
                    Text(text = "From", style = MaterialTheme.typography.labelMedium)
                }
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
                    LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                        items(
                            items = filtered,
                            key = { "pick-${it.manga.id}" },
                        ) { entry ->
                            val ranked = entry.manga.id in tab.rankedIds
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

@Composable
private fun ChooseRankingTabDialog(
    tabs: List<RankingTab>,
    onChoose: (RankingTab) -> Unit,
    onDismissRequest: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = "Add to which ranking?") },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                items(tabs, key = { "choose-${it.id}" }) { tab ->
                    Text(
                        text = tab.name,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onChoose(tab) }
                            .padding(vertical = MaterialTheme.padding.medium),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = "Cancel")
            }
        },
    )
}

@Composable
private fun TabNameDialog(
    title: String,
    initialName: String,
    confirmText: String,
    existingNames: List<String>,
    onConfirm: (String) -> Unit,
    onDismissRequest: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    val trimmed = name.trim()
    val taken = existingNames.any { it.equals(trimmed, ignoreCase = true) }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40) },
                label = { Text(text = "Name") },
                singleLine = true,
                isError = taken,
                supportingText = if (taken) {
                    { Text(text = "You already have a tab with that name") }
                } else {
                    null
                },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                enabled = trimmed.isNotEmpty() && !taken,
                onClick = { onConfirm(trimmed) },
            ) {
                Text(text = confirmText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = "Cancel")
            }
        },
    )
}

@Composable
private fun ManageRankingTabsDialog(
    state: RankingScreenState.Success,
    regularTabCount: Int,
    onMove: (RankingTab, Int) -> Unit,
    onRename: (RankingTab) -> Unit,
    onDelete: (RankingTab) -> Unit,
    onCreate: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf<RankingTab?>(null) }

    // Show ranking tabs in the order they appear in the library, with where they sit
    val pages = buildPageOrder(state.tabs.map { it.id to it.position }, regularTabCount)
    val ordered = pages.mapNotNull { page -> (page as? PageRef.Ranking)?.let { state.tab(it.id) } }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = "Ranking tabs") },
        text = {
            Column {
                Text(
                    text = "Use the arrows to move a tab left or right past your other tabs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = MaterialTheme.padding.small),
                )
                LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                    items(ordered, key = { "manage-${it.id}" }) { tab ->
                        val index = pages.indexOfFirst { it is PageRef.Ranking && it.id == tab.id }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tab.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "Tab ${index + 1} of ${pages.size}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                enabled = index > 0,
                                onClick = { onMove(tab, -1) },
                            ) {
                                Icon(MaterialSymbols.Rounded.KeyboardArrowLeft, contentDescription = "Move left")
                            }
                            IconButton(
                                enabled = index < pages.lastIndex,
                                onClick = { onMove(tab, 1) },
                            ) {
                                Icon(MaterialSymbols.Rounded.KeyboardArrowRight, contentDescription = "Move right")
                            }
                            if (!tab.isStandard) {
                                IconButton(onClick = { onRename(tab) }) {
                                    Icon(MaterialSymbols.Rounded.Edit, contentDescription = "Rename")
                                }
                                IconButton(onClick = { confirmDelete = tab }) {
                                    Icon(MaterialSymbols.Rounded.Delete, contentDescription = "Delete")
                                }
                            }
                        }
                        HorizontalDivider()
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
            TextButton(onClick = onCreate) {
                Text(text = "New tab")
            }
        },
    )

    confirmDelete?.let { tab ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(text = "Delete \"${tab.name}\"?") },
            text = { Text(text = "Only the ranking is deleted. The manhwa stay in your library.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(tab)
                        confirmDelete = null
                    },
                ) {
                    Text(text = "Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) {
                    Text(text = "Cancel")
                }
            },
        )
    }
}
