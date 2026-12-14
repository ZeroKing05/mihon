package mihon.feature.sync

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Key agreement, pairing-code and frame encryption for device sync. Public keys are X.509 encoded
 * (`publicKey.encoded`).
 */
object SyncCrypto {

    private const val HMAC = "HmacSHA256"
    private const val PAIRING_INFO = "mihon-sync-pair"
    private const val SESSION_LABEL = "mihon-sync-session"
    private const val CONFIRM_INITIATOR_LABEL = "mihon-sync-confirm-initiator"
    private const val CONFIRM_RESPONDER_LABEL = "mihon-sync-confirm-responder"
    private const val CODE_MODULUS = 1_000_000L

    fun newKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        return generator.generateKeyPair()
    }

    /** ECDH with the peer's key, then HKDF-SHA256 (RFC 5869) to a 32-byte pairing secret. */
    fun sharedSecret(own: PrivateKey, peerPublic: ByteArray): ByteArray {
        val peerKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peerPublic))
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(own)
        agreement.doPhase(peerKey, true)
        val ecdhSecret = agreement.generateSecret()

        val zeroSalt = ByteArray(32)
        val pseudoRandomKey = hmac(zeroSalt, ecdhSecret)
        // One expand block yields exactly the 32 bytes needed: T(1) = HMAC(PRK, info || 0x01).
        return hmac(pseudoRandomKey, PAIRING_INFO.toByteArray(), byteArrayOf(1))
    }

    fun commitment(publicKey: ByteArray, nonce: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(publicKey)
        digest.update(nonce)
        return digest.digest()
    }

    /** Six digits both users compare; a man-in-the-middle would have different public keys and so a different code. */
    fun pairingCode(secret: ByteArray, pubA: ByteArray, pubB: ByteArray): String {
        val mac = hmac(secret, pubA, pubB)
        val firstFourBytes = ByteBuffer.wrap(mac).int.toUInt().toLong()
        val code = firstFourBytes % CODE_MODULUS
        return code.toString().padStart(6, '0')
    }

    fun sessionKey(pairingSecret: ByteArray, nonceA: ByteArray, nonceB: ByteArray): ByteArray {
        return hmac(pairingSecret, SESSION_LABEL.toByteArray(), nonceA, nonceB)
    }

    /** Proves to the peer that this side derived the same pairing secret and accepted the code. */
    fun confirmationMac(pairingSecret: ByteArray, fromInitiator: Boolean): ByteArray {
        val label = if (fromInitiator) CONFIRM_INITIATOR_LABEL else CONFIRM_RESPONDER_LABEL
        return hmac(pairingSecret, label.toByteArray())
    }

    private fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC)
        mac.init(SecretKeySpec(key, HMAC))
        parts.forEach(mac::update)
        return mac.doFinal()
    }

    /**
     * AES-256-GCM over one session. The 12-byte nonce is a direction byte, three zero bytes and an 8-byte counter
     * per direction. It isn't sent: [open] uses the next expected counter, so replayed, reordered or reflected
     * frames fail authentication. Not thread-safe.
     */
    class FrameCipher(key: ByteArray, isInitiator: Boolean) {

        private val secretKey = SecretKeySpec(key.copyOf(), "AES")
        private val sendDirection: Byte = if (isInitiator) INITIATOR_DIRECTION else RESPONDER_DIRECTION
        private val receiveDirection: Byte = if (isInitiator) RESPONDER_DIRECTION else INITIATOR_DIRECTION
        private var sendCounter = 0L
        private var receiveCounter = 0L

        init {
            require(key.size == 32) { "Frame key must be 32 bytes" }
        }

        fun seal(plain: ByteArray): ByteArray {
            check(sendCounter != Long.MAX_VALUE) { "Frame counter exhausted" }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, nonce(sendDirection, sendCounter)))
            val sealed = cipher.doFinal(plain)
            sendCounter++
            return sealed
        }

        @Throws(GeneralSecurityException::class)
        fun open(sealed: ByteArray): ByteArray {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(TAG_BITS, nonce(receiveDirection, receiveCounter))
            cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
            val plain = cipher.doFinal(sealed)
            receiveCounter++
            return plain
        }

        private fun nonce(direction: Byte, counter: Long): ByteArray {
            return ByteBuffer.allocate(NONCE_BYTES)
                .put(direction)
                .put(ByteArray(3))
                .putLong(counter)
                .array()
        }

        override fun toString(): String = "FrameCipher"

        private companion object {
            const val TRANSFORMATION = "AES/GCM/NoPadding"
            const val TAG_BITS = 128
            const val NONCE_BYTES = 12
            const val INITIATOR_DIRECTION: Byte = 0x41
            const val RESPONDER_DIRECTION: Byte = 0x42
        }
    }
}
