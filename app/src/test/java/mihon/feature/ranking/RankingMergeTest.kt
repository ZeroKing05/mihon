package mihon.feature.ranking

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class RankingMergeTest {

    private fun tab(id: Long, name: String, keys: List<String> = emptyList(), modifiedAt: Long = 0) =
        StoredRankingTab(id = id, name = name, position = 0, keys = keys, modifiedAt = modifiedAt)

    private val standard = tab(0, "Ranking")

    @Test
    fun `tab only on one side is added`() {
        val incoming = tab(5, "Isekai")

        val result = mergeRankingTabs(listOf(standard), listOf(standard, incoming)) { error("no new id needed") }

        result shouldBe listOf(standard, incoming)
    }

    @Test
    fun `later modifiedAt order wins and other side's extra entries go at end`() {
        val local = tab(1, "Top", listOf("a", "b", "c"), modifiedAt = 10)
        val incoming = tab(1, "Top", listOf("c", "a", "d"), modifiedAt = 20)

        val result = mergeRankingTabs(listOf(local), listOf(incoming)) { error("no new id needed") }

        result.single().keys shouldBe listOf("c", "a", "d", "b")
    }

    @Test
    fun `tie keeps local order`() {
        val local = tab(1, "Top", listOf("a", "b", "c"), modifiedAt = 10)
        val incoming = tab(1, "Top", listOf("c", "a", "d"), modifiedAt = 10)

        val result = mergeRankingTabs(listOf(local), listOf(incoming)) { error("no new id needed") }

        result.single().keys shouldBe listOf("a", "b", "c", "d")
    }

    @Test
    fun `clashing id with different name is added under new id`() {
        val local = tab(1, "Top")
        val incoming = tab(1, "Isekai")

        val result = mergeRankingTabs(listOf(local), listOf(incoming)) { 99 }

        result shouldBe listOf(tab(1, "Top"), tab(99, "Isekai"))
    }

    @Test
    fun `standard tab always matches`() {
        val local = tab(0, "Ranking")
        val incoming = tab(0, "Ranking renamed")

        val result = mergeRankingTabs(listOf(local), listOf(incoming)) { error("no new id needed") }

        result.map { it.id } shouldBe listOf(0L)
    }

    @Test
    fun `merged tab keeps the later modifiedAt`() {
        val local = tab(1, "Top", modifiedAt = 30)
        val incoming = tab(1, "Top", modifiedAt = 20)

        val result = mergeRankingTabs(listOf(local), listOf(incoming)) { error("no new id needed") }

        result.single().modifiedAt shouldBe 30
    }

    @Test
    fun `tabs only on local side are kept`() {
        val local = tab(7, "Mine")

        val result = mergeRankingTabs(listOf(standard, local), listOf(standard)) { error("no new id needed") }

        result shouldBe listOf(standard, local)
    }
}
