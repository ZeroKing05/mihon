package tachiyomi.domain.backup.model

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class RestoredCategoryIdsTest {

    @Test
    fun `merge keeps both`() {
        restoredCategoryIds(existing = listOf(1, 2), incoming = listOf(2, 3), merge = true) shouldBe listOf(1L, 2L, 3L)
    }

    @Test
    fun `replace uses incoming`() {
        restoredCategoryIds(existing = listOf(1, 2), incoming = listOf(3), merge = false) shouldBe listOf(3L)
    }

    @Test
    fun `merge with empty incoming keeps existing`() {
        restoredCategoryIds(existing = listOf(1), incoming = emptyList(), merge = true) shouldBe listOf(1L)
    }
}
