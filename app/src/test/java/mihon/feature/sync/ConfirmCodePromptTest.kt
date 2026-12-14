package mihon.feature.sync

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test

class ConfirmCodePromptTest {

    private val dialog = MutableStateFlow<DeviceSyncDialog?>(null)

    @Test
    fun `a second pairing while one is being confirmed is declined`(): Unit = runBlocking {
        val first = async(start = CoroutineStart.UNDISPATCHED) { dialog.askToConfirmCode("111111") }

        val second = withTimeout(1_000) { dialog.askToConfirmCode("222222") }

        second shouldBe false
        dialog.value.shouldBeInstanceOf<DeviceSyncDialog.ConfirmCode>().code shouldBe "111111"
        first.cancel()
    }

    @Test
    fun `a pairing that ends while asking takes its dialog with it`(): Unit = runBlocking {
        val asking = async(start = CoroutineStart.UNDISPATCHED) { dialog.askToConfirmCode("111111") }

        asking.cancel()
        asking.join()

        dialog.value shouldBe null
    }

    @Test
    fun `a pairing ending leaves another dialog alone`(): Unit = runBlocking {
        val asking = async(start = CoroutineStart.UNDISPATCHED) { dialog.askToConfirmCode("111111") }
        val remove = DeviceSyncDialog.Remove(PairedDevice("id", "Tablet", ByteArray(32)))
        (dialog.value as DeviceSyncDialog.ConfirmCode).answer.complete(true)
        asking.await() shouldBe true
        dialog.value = remove

        dialog.value shouldBe remove
    }
}
