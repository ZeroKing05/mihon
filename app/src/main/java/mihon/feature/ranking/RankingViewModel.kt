package mihon.feature.ranking

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.model.Manga
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class RankingViewModel(
    getLibraryManga: GetLibraryManga,
    getCategories: GetCategories,
    private val libraryPreferences: LibraryPreferences,
) : ViewModel() {

    private val dialog = MutableStateFlow<RankingDialog?>(null)

    private val storedTabs = combine(
        libraryPreferences.rankingTabs.changes(),
        libraryPreferences.rankingList.changes(),
    ) { json, legacy -> decodeTabs(json, legacy) }

    val state: StateFlow<RankingScreenState> = combine(
        getLibraryManga.subscribe(),
        getCategories.subscribe(),
        storedTabs,
        libraryPreferences.hiddenLibraryTabs.changes(),
        dialog,
    ) { library, categories, tabs, hiddenTabs, dialog ->
        val hiddenCategoryIds = hiddenTabs
            .filter { it.startsWith(HIDDEN_CATEGORY_PREFIX) }
            .mapNotNullTo(HashSet()) { it.removePrefix(HIDDEN_CATEGORY_PREFIX).toLongOrNull() }
        val entries = library
            .distinctBy { it.manga.id }
            .map { libraryManga ->
                RankingEntry(
                    manga = libraryManga.manga,
                    categoryIds = libraryManga.categories
                        .ifEmpty { listOf(Category.UNCATEGORIZED_ID) }
                        .toSet(),
                )
            }
            .sortedBy { it.manga.title.lowercase() }
        val byKey = entries.associateBy { it.manga.rankingKey }
        RankingScreenState.Success(
            tabs = tabs.map { tab ->
                val ranked = tab.keys.mapNotNull { byKey[it]?.manga }
                RankingTab(
                    id = tab.id,
                    name = tab.name,
                    position = tab.position,
                    hidden = hiddenRankingKey(tab.id) in hiddenTabs,
                    ranked = ranked,
                    rankedIds = ranked.mapTo(HashSet()) { it.id },
                )
            },
            // Entries only in hidden tabs aren't offered when adding
            entries = entries.filter { entry -> entry.categoryIds.any { it !in hiddenCategoryIds } },
            categories = categories.filter { category ->
                // Only show Default if something is actually in it
                (!category.isSystemCategory || entries.any { Category.UNCATEGORIZED_ID in it.categoryIds }) &&
                    category.id !in hiddenCategoryIds
            },
            hiddenCategoryIds = hiddenCategoryIds,
            dialog = dialog,
        )
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5.seconds), RankingScreenState.Loading)

    // region Dialogs

    fun showDialog(value: RankingDialog) {
        dialog.value = value
    }

    fun dismissDialog() {
        dialog.value = null
    }

    // endregion

    // region Entries

    fun add(tabId: Long, manga: Manga) {
        addAll(tabId, listOf(manga))
    }

    /** Adds entries to the bottom of a ranking, skipping ones already in it. Returns how many were added. */
    fun addAll(tabId: Long, mangas: List<Manga>): Int {
        var added = 0
        updateTab(tabId) { tab ->
            val existing = tab.keys.toSet()
            val new = mangas.map { it.rankingKey }.distinct().filterNot { it in existing }
            added = new.size
            tab.copy(keys = tab.keys + new)
        }
        return added
    }

    fun remove(tabId: Long, manga: Manga) {
        updateTab(tabId) { it.copy(keys = it.keys - manga.rankingKey) }
    }

    /** Saves the order of the visible list. Hidden entries (not in library right now) are kept at the end. */
    fun saveOrder(tabId: Long, visible: List<Manga>) {
        val visibleKeys = visible.map { it.rankingKey }
        val visibleSet = visibleKeys.toSet()
        updateTab(tabId) { tab -> tab.copy(keys = visibleKeys + tab.keys.filterNot { it in visibleSet }) }
    }

    // endregion

    // region Tabs

    /** New tabs go to the far right. */
    fun createTab(name: String) {
        val tabs = currentTabs()
        val usedIds = tabs.map { it.id }.toSet()
        // Random so two devices creating tabs offline don't hand out the same ID
        var id = Random.nextLong(FIRST_RANDOM_ID, Long.MAX_VALUE)
        while (id in usedIds) id = Random.nextLong(FIRST_RANDOM_ID, Long.MAX_VALUE)
        saveTabs(tabs + StoredRankingTab(id = id, name = name.trim(), position = Int.MAX_VALUE, keys = emptyList()))
        dialog.value = null
    }

    fun renameTab(tabId: Long, name: String) {
        if (tabId == STANDARD_TAB_ID) return
        updateTab(tabId) { it.copy(name = name.trim()) }
        dialog.value = (dialog.value as? RankingDialog.Rename)?.let { RankingDialog.Manage }
    }

    fun deleteTab(tabId: Long) {
        if (tabId == STANDARD_TAB_ID) return
        saveTabs(currentTabs().filterNot { it.id == tabId })
    }

    /**
     * Moves a ranking tab one step left (-1) or right (+1) past the neighbouring tab,
     * whether that's a regular library tab or another ranking tab.
     */
    fun moveTab(tabId: Long, direction: Int, regularTabCount: Int) {
        val tabs = currentTabs().map { it.copy(position = it.position.coerceIn(0, regularTabCount)) }
        val pages = buildPageOrder(tabs.map { it.id to it.position }, regularTabCount)
        val index = pages.indexOfFirst { it is PageRef.Ranking && it.id == tabId }
        val neighbour = pages.getOrNull(index + direction) ?: return
        val tab = tabs.first { it.id == tabId }
        val others = tabs.filterNot { it.id == tabId }
        val newTabs = when (neighbour) {
            is PageRef.Regular -> {
                val moved = tab.copy(position = tab.position + direction)
                // Moving left: becomes the last ranking tab before that regular tab.
                // Moving right: becomes the first ranking tab after it.
                if (direction < 0) others + moved else listOf(moved) + others
            }
            is PageRef.Ranking -> {
                val list = tabs.toMutableList()
                val a = list.indexOfFirst { it.id == tabId }
                val b = list.indexOfFirst { it.id == neighbour.id }
                list[a] = list[b].also { list[b] = list[a] }
                list
            }
        }
        saveTabs(newTabs)
    }

    // endregion

    private fun currentTabs(): List<StoredRankingTab> {
        return decodeTabs(libraryPreferences.rankingTabs.get(), libraryPreferences.rankingList.get())
    }

    private fun updateTab(tabId: Long, block: (StoredRankingTab) -> StoredRankingTab) {
        val tabs = currentTabs().map { tab ->
            if (tab.id != tabId) return@map tab
            val updated = block(tab)
            updated.copy(keys = updated.keys.distinct())
        }
        saveTabs(tabs)
    }

    private fun saveTabs(tabs: List<StoredRankingTab>) {
        val previousById = currentTabs().associateBy { it.id }
        val now = System.currentTimeMillis()
        val stamped = tabs.map { tab ->
            val previous = previousById[tab.id]
            if (previous?.copy(modifiedAt = tab.modifiedAt) == tab) tab else tab.copy(modifiedAt = now)
        }
        libraryPreferences.rankingTabs.set(encodeRankingTabs(stamped))
    }

    private fun decodeTabs(raw: String, legacy: String): List<StoredRankingTab> = decodeRankingTabs(raw, legacy)

    companion object {
        const val STANDARD_TAB_ID = 0L
        const val STANDARD_TAB_NAME = "Ranking"
    }
}

/** Reads the stored ranking tabs; the standard tab falls back to the old single-list setting. */
internal fun decodeRankingTabs(raw: String, legacy: String): List<StoredRankingTab> {
    val tabs = if (raw.isNotBlank()) {
        runCatching { json.decodeFromString(tabListSerializer, raw) }.getOrNull()
    } else {
        null
    }
    if (tabs != null && tabs.any { it.id == RankingViewModel.STANDARD_TAB_ID }) return tabs
    // First run (or older version): the standard tab comes from the old single-list setting
    val standard = StoredRankingTab(
        id = RankingViewModel.STANDARD_TAB_ID,
        name = RankingViewModel.STANDARD_TAB_NAME,
        position = 0,
        keys = legacy.split("\n").filter { it.isNotBlank() },
    )
    return listOf(standard) + tabs.orEmpty()
}

internal fun encodeRankingTabs(tabs: List<StoredRankingTab>): String {
    return json.encodeToString(tabListSerializer, tabs)
}

private val json = Json { ignoreUnknownKeys = true }
private val tabListSerializer = ListSerializer(StoredRankingTab.serializer())

const val HIDDEN_CATEGORY_PREFIX = "c:"
const val HIDDEN_RANKING_PREFIX = "r:"
fun hiddenCategoryKey(categoryId: Long) = "$HIDDEN_CATEGORY_PREFIX$categoryId"
fun hiddenRankingKey(tabId: Long) = "$HIDDEN_RANKING_PREFIX$tabId"

private val Manga.rankingKey: String
    get() = "$source|$url"

@Serializable
internal data class StoredRankingTab(
    val id: Long,
    val name: String,
    /** How many regular library tabs come before this tab. */
    val position: Int,
    /** Entries, best first, as "sourceId|url". */
    val keys: List<String>,
    /** Epoch millis of the last change, used to pick a winner when merging with another device. */
    val modifiedAt: Long = 0,
)

/** One page of the library pager: a regular (category) tab or a ranking tab. */
sealed interface PageRef {
    data class Regular(val index: Int) : PageRef
    data class Ranking(val id: Long) : PageRef
}

/**
 * Lays out pages: ranking tabs with position p go just before regular tab p (in list order),
 * ranking tabs past the end go after the last regular tab.
 */
fun buildPageOrder(rankingTabs: List<Pair<Long, Int>>, regularTabCount: Int): List<PageRef> {
    val pages = mutableListOf<PageRef>()
    for (i in 0..regularTabCount) {
        rankingTabs
            .filter { (_, position) -> position.coerceIn(0, regularTabCount) == i }
            .forEach { (id, _) -> pages += PageRef.Ranking(id) }
        if (i < regularTabCount) pages += PageRef.Regular(i)
    }
    return pages
}

@Immutable
data class RankingEntry(
    val manga: Manga,
    val categoryIds: Set<Long>,
)

@Immutable
data class RankingTab(
    val id: Long,
    val name: String,
    val position: Int,
    val hidden: Boolean,
    val ranked: List<Manga>,
    val rankedIds: Set<Long>,
) {
    val isStandard: Boolean get() = id == RankingViewModel.STANDARD_TAB_ID
}

sealed interface RankingDialog {
    /** Pick library entries to add to a ranking tab. */
    data class Picker(val tabId: Long) : RankingDialog

    /** Choose which ranking tab to add the selected library entries to. */
    data class ChooseTab(val mangas: List<Manga>) : RankingDialog
    data object Create : RankingDialog
    data object Manage : RankingDialog
    data class Rename(val tab: RankingTab) : RankingDialog
}

sealed interface RankingScreenState {

    @Immutable
    data object Loading : RankingScreenState

    @Immutable
    data class Success(
        val tabs: List<RankingTab>,
        val entries: List<RankingEntry>,
        val categories: List<Category>,
        val hiddenCategoryIds: Set<Long>,
        val dialog: RankingDialog?,
    ) : RankingScreenState {
        fun tab(id: Long): RankingTab? = tabs.firstOrNull { it.id == id }
    }
}
