package mihon.feature.ranking

/**
 * Merges ranking tabs from another device into the local ones. Nothing is dropped.
 *
 * Tabs match on ID and name (the standard tab, and tabs with random IDs, on ID alone), then on name alone. The tab
 * changed last decides name, position and entry order, ties going to local; entries only the other side has are
 * appended. An incoming tab whose ID is taken by a different local tab is added under [newId].
 */
internal fun mergeRankingTabs(
    local: List<StoredRankingTab>,
    incoming: List<StoredRankingTab>,
    newId: () -> Long,
): List<StoredRankingTab> {
    val merged = local.toMutableList()
    val localIds = local.map { it.id }.toSet()

    for (tab in incoming) {
        val index = merged.indexOfFirst { it.id == tab.id && (isUniqueId(it.id) || it.name == tab.name) }
            .takeIf { it != -1 }
            // After an ID clash each device holds the tab under a different ID; the name still pairs them up
            ?: merged.indexOfFirst { it.name == tab.name && it.id != RankingViewModel.STANDARD_TAB_ID }
        when {
            index != -1 -> merged[index] = mergeTab(merged[index], tab)
            tab.id in localIds -> merged += tab.copy(id = newId())
            else -> merged += tab
        }
    }
    return merged
}

// Tabs made before random IDs were numbered 1, 2, 3… on each device, so only the name tells whether they're the same
private fun isUniqueId(id: Long) = id == RankingViewModel.STANDARD_TAB_ID || id >= FIRST_RANDOM_ID

internal const val FIRST_RANDOM_ID = 1_000_000L

private fun mergeTab(local: StoredRankingTab, incoming: StoredRankingTab): StoredRankingTab {
    val (winner, loser) = if (incoming.modifiedAt > local.modifiedAt) incoming to local else local to incoming
    val winnerKeys = winner.keys.toSet()
    return winner.copy(keys = winner.keys + loser.keys.filterNot { it in winnerKeys })
}
