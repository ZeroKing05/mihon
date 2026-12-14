package tachiyomi.domain.backup.model

import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.model.Track
import kotlin.time.Instant

data class RestoredManga(
    val manga: Manga,
    val chapters: List<Chapter>,
    val categoryIds: List<Long>,
    val history: List<RestoredHistory>,
    val tracks: List<Track>,
    val excludedScanlators: List<String>,
    /** Adds [categoryIds] to the entry's existing categories instead of replacing them. */
    val mergeCategories: Boolean = false,
)

data class RestoredHistory(
    val chapterUrl: String,
    val readAt: Instant?,
    val readDuration: Long,
)

fun restoredCategoryIds(existing: List<Long>, incoming: List<Long>, merge: Boolean): List<Long> {
    return if (merge) (existing + incoming).distinct() else incoming
}
