package mihon.feature.sync

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import org.junit.jupiter.api.Test
import java.security.GeneralSecurityException

class SyncCryptoTest {

    private val key = ByteArray(32) { it.toByte() }

    @Test
    fun `both sides derive same secret and code`() {
        val pairA = SyncCrypto.newKeyPair()
        val pairB = SyncCrypto.newKeyPair()
        val pubA = pairA.public.encoded
        val pubB = pairB.public.encoded

        val secretA = SyncCrypto.sharedSecret(pairA.private, pubB)
        val secretB = SyncCrypto.sharedSecret(pairB.private, pubA)

        secretA.toList() shouldBe secretB.toList()
        secretA.size shouldBe 32
        SyncCrypto.pairingCode(secretA, pubA, pubB) shouldBe SyncCrypto.pairingCode(secretB, pubA, pubB)
    }

    @Test
    fun `code is six digits`() {
        repeat(50) {
            val pairA = SyncCrypto.newKeyPair()
            val pairB = SyncCrypto.newKeyPair()
            val secret = SyncCrypto.sharedSecret(pairA.private, pairB.public.encoded)

            val code = SyncCrypto.pairingCode(secret, pairA.public.encoded, pairB.public.encoded)

            code shouldMatch Regex("\\d{6}")
        }
    }

    @Test
    fun `seal then open round trips`() {
        val initiator = SyncCrypto.FrameCipher(key, isInitiator = true)
        val responder = SyncCrypto.FrameCipher(key, isInitiator = false)

        val first = responder.open(initiator.seal("hello".toByteArray()))
        val second = responder.open(initiator.seal("again".toByteArray()))
        val reply = initiator.open(responder.seal("back".toByteArray()))

        String(first) shouldBe "hello"
        String(second) shouldBe "again"
        String(reply) shouldBe "back"
    }

    @Test
    fun `open rejects tampered frame`() {
        val initiator = SyncCrypto.FrameCipher(key, isInitiator = true)
        val responder = SyncCrypto.FrameCipher(key, isInitiator = false)
        val sealed = initiator.seal("hello".toByteArray())
        val tampered = sealed.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }

        shouldThrow<GeneralSecurityException> { responder.open(tampered) }
        String(responder.open(sealed)) shouldBe "hello"
    }

    @Test
    fun `open rejects replayed frame`() {
        val initiator = SyncCrypto.FrameCipher(key, isInitiator = true)
        val responder = SyncCrypto.FrameCipher(key, isInitiator = false)
        val sealed = initiator.seal("hello".toByteArray())
        responder.open(sealed)

        shouldThrow<GeneralSecurityException> { responder.open(sealed) }
    }

    @Test
    fun `own direction cannot be opened by self`() {
        val initiator = SyncCrypto.FrameCipher(key, isInitiator = true)
        val sealed = initiator.seal("hello".toByteArray())

        shouldThrow<GeneralSecurityException> { initiator.open(sealed) }
    }

    @Test
    fun `session keys differ for different nonces`() {
        val secret = ByteArray(32) { 7 }
        val nonceA = ByteArray(32) { 1 }
        val nonceB = ByteArray(32) { 2 }

        val derived = SyncCrypto.sessionKey(secret, nonceA, nonceB)
        val swapped = SyncCrypto.sessionKey(secret, nonceB, nonceA)

        derived.size shouldBe 32
        (derived.toList() == swapped.toList()) shouldBe false
    }
}
