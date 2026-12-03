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
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Duration.Companion.seconds

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class RankingViewModel(
    getLibraryManga: GetLibraryManga,
    getCategories: GetCategories,
    private val libraryPreferences: LibraryPreferences,
) : ViewModel() {

    private val showAddDialog = MutableStateFlow(false)

    val state: StateFlow<RankingScreenState> = combine(
        getLibraryManga.subscribe(),
        getCategories.subscribe(),
        libraryPreferences.rankingList.changes(),
        showAddDialog,
    ) { library, categories, raw, showAddDialog ->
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
        val ranked = decode(raw).mapNotNull { byKey[it]?.manga }
        RankingScreenState.Success(
            ranked = ranked,
            rankedIds = ranked.mapTo(HashSet()) { it.id },
            entries = entries,
            categories = categories.filter { category ->
                // Only show Default if something is actually in it
                !category.isSystemCategory || entries.any { Category.UNCATEGORIZED_ID in it.categoryIds }
            },
            showAddDialog = showAddDialog,
        )
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5.seconds), RankingScreenState.Loading)

    fun showAddDialog() {
        showAddDialog.value = true
    }

    fun dismissAddDialog() {
        showAddDialog.value = false
    }

    fun add(manga: Manga) {
        addAll(listOf(manga))
    }

    /** Adds entries to the bottom of the ranking, skipping ones already ranked. Returns how many were added. */
    fun addAll(mangas: List<Manga>): Int {
        val keys = decode(libraryPreferences.rankingList.get())
        val existing = keys.toSet()
        val new = mangas.map { it.rankingKey }.distinct().filterNot { it in existing }
        if (new.isNotEmpty()) save(keys + new)
        return new.size
    }

    fun remove(manga: Manga) {
        save(decode(libraryPreferences.rankingList.get()) - manga.rankingKey)
    }

    /** Saves the order of the visible list. Hidden entries (not in library right now) are kept at the end. */
    fun saveOrder(visible: List<Manga>) {
        val visibleKeys = visible.map { it.rankingKey }
        val visibleSet = visibleKeys.toSet()
        val hidden = decode(libraryPreferences.rankingList.get()).filterNot { it in visibleSet }
        save(visibleKeys + hidden)
    }

    private fun save(keys: List<String>) {
        libraryPreferences.rankingList.set(keys.distinct().joinToString(SEPARATOR))
    }

    private fun decode(raw: String): List<String> {
        return raw.split(SEPARATOR).filter { it.isNotBlank() }
    }

    companion object {
        private const val SEPARATOR = "\n"
    }
}

private val Manga.rankingKey: String
    get() = "$source|$url"

@Immutable
data class RankingEntry(
    val manga: Manga,
    val categoryIds: Set<Long>,
)

sealed interface RankingScreenState {

    @Immutable
    data object Loading : RankingScreenState

    @Immutable
    data class Success(
        val ranked: List<Manga>,
        val rankedIds: Set<Long>,
        val entries: List<RankingEntry>,
        val categories: List<Category>,
        val showAddDialog: Boolean,
    ) : RankingScreenState
}
