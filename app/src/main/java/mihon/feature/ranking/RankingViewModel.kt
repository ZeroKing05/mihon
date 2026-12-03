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
import kotlinx.coroutines.flow.update
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Duration.Companion.seconds

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class RankingViewModel(
    getLibraryManga: GetLibraryManga,
    private val libraryPreferences: LibraryPreferences,
) : ViewModel() {

    private val dialog = MutableStateFlow<RankingDialog?>(null)

    val state: StateFlow<RankingScreenState> = combine(
        getLibraryManga.subscribe(),
        libraryPreferences.rankingList.changes(),
        dialog,
    ) { library, raw, dialog ->
        val byKey = library
            .map { it.manga }
            .distinctBy { it.id }
            .associateBy { it.rankingKey }
        val ranked = decode(raw).mapNotNull { byKey[it] }
        val rankedIds = ranked.mapTo(HashSet()) { it.id }
        val unranked = byKey.values
            .filterNot { it.id in rankedIds }
            .sortedBy { it.title.lowercase() }
        RankingScreenState.Success(
            ranked = ranked,
            unranked = unranked,
            dialog = dialog,
        )
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5.seconds), RankingScreenState.Loading)

    fun showDialog(value: RankingDialog) {
        dialog.value = value
    }

    fun dismissDialog() {
        dialog.value = null
    }

    fun add(manga: Manga) {
        val keys = decode(libraryPreferences.rankingList.get())
        if (manga.rankingKey in keys) return
        save(keys + manga.rankingKey)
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

    /** Moves [manga] to [position] (1 = top) within the currently visible ranking. */
    fun moveTo(manga: Manga, position: Int) {
        val current = (state.value as? RankingScreenState.Success)?.ranked ?: return
        val list = current.filterNot { it.id == manga.id }.toMutableList()
        list.add((position - 1).coerceIn(0, list.size), manga)
        saveOrder(list)
        dialog.update { null }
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

sealed interface RankingDialog {
    data object Add : RankingDialog
    data class Move(val manga: Manga, val currentRank: Int) : RankingDialog
}

sealed interface RankingScreenState {

    @Immutable
    data object Loading : RankingScreenState

    @Immutable
    data class Success(
        val ranked: List<Manga>,
        val unranked: List<Manga>,
        val dialog: RankingDialog?,
    ) : RankingScreenState
}
