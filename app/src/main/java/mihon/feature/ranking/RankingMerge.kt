package mihon.feature.ranking

/**
 * Merges ranking tabs from another device into the local ones. Nothing is dropped.
 *
 * Tabs match on ID and name (the standard tab on ID alone). The tab changed last decides name, position and entry
 * order, ties going to local; entries only the other side has are appended. An incoming tab whose ID is taken by a
 * different local tab is added under [newId].
 */
internal fun mergeRankingTabs(
    local: List<StoredRankingTab>,
    incoming: List<StoredRankingTab>,
    newId: () -> Long,
): List<StoredRankingTab> {
    val merged = local.toMutableList()
    val localIds = local.map { it.id }.toSet()

    for (tab in incoming) {
        val index = merged.indexOfFirst {
            val isSameTab = it.id == RankingViewModel.STANDARD_TAB_ID || it.name == tab.name
            it.id == tab.id && isSameTab
        }
        when {
            index != -1 -> merged[index] = mergeTab(merged[index], tab)
            tab.id in localIds -> merged += tab.copy(id = newId())
            else -> merged += tab
        }
    }
    return merged
}

private fun mergeTab(local: StoredRankingTab, incoming: StoredRankingTab): StoredRankingTab {
    val (winner, loser) = if (incoming.modifiedAt > local.modifiedAt) incoming to local else local to incoming
    val winnerKeys = winner.keys.toSet()
    return winner.copy(keys = winner.keys + loser.keys.filterNot { it in winnerKeys })
}
