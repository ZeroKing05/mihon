package mihon.feature.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import kotlinx.serialization.serializer
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom

/** Why pairing or syncing with another device stopped. */
sealed class SyncFailure : Exception() {
    /** One side has no pairing with the other, e.g. it was removed or the app was reinstalled. */
    class UnknownDevice : SyncFailure()

    /** The user said the codes shown on the two devices don't match. */
    class WrongCode : SyncFailure()

    /** The connection ended before both sides had everything. */
    class Interrupted : SyncFailure()

    /** The other device is restoring a backup. */
    class Busy : SyncFailure()

    /** The other side declined, or sent something that didn't verify. */
    class Rejected : SyncFailure()
}

/**
 * Pairing and syncing over a connected pair of streams. Pairing agrees an ECDH secret; the initiator commits to
 * its key first so neither side can steer the 6-digit code both users compare. A sync encrypts everything with a
 * key derived from that secret and fresh nonces from both sides.
 */
class SyncProtocol(private val ownId: String, private val ownName: String) {

    suspend fun pairAsInitiator(
        input: InputStream,
        output: OutputStream,
        confirmCode: suspend (String) -> Boolean,
    ): PairedDevice = guarded {
        val keys = SyncCrypto.newKeyPair()
        val ownKey = keys.public.encoded
        val nonce = randomNonce()
        send(output, PairCommit(ownId, ownName, SyncCrypto.commitment(ownKey, nonce)))

        val peer = receive<PairKey>(input)
        requirePublicKey(peer.publicKey)
        send(output, PairReveal(ownKey, nonce))

        val secret = SyncCrypto.sharedSecret(keys.private, peer.publicKey)
        val code = SyncCrypto.pairingCode(secret, ownKey, peer.publicKey)
        exchangeConfirmations(input, output, secret, code, isInitiator = true, confirmCode)
        PairedDevice(id = peer.id, name = peer.name, secret = secret)
    }

    suspend fun pairAsResponder(
        input: InputStream,
        output: OutputStream,
        confirmCode: suspend (String) -> Boolean,
    ): PairedDevice = guarded {
        val peerCommit = receive<PairCommit>(input)
        val keys = SyncCrypto.newKeyPair()
        val ownKey = keys.public.encoded
        send(output, PairKey(ownId, ownName, ownKey))

        val reveal = receive<PairReveal>(input)
        requirePublicKey(reveal.publicKey)
        requireNonce(reveal.nonce)
        val expectedCommitment = SyncCrypto.commitment(reveal.publicKey, reveal.nonce)
        if (!MessageDigest.isEqual(expectedCommitment, peerCommit.commitment)) throw SyncFailure.Rejected()

        val secret = SyncCrypto.sharedSecret(keys.private, reveal.publicKey)
        val code = SyncCrypto.pairingCode(secret, reveal.publicKey, ownKey)
        exchangeConfirmations(input, output, secret, code, isInitiator = false, confirmCode)
        PairedDevice(id = peerCommit.id, name = peerCommit.name, secret = secret)
    }

    /** Returns the other device's bundle once both sides have received everything. */
    suspend fun syncAsInitiator(
        input: InputStream,
        output: OutputStream,
        pairing: (String) -> PairedDevice?,
        ownBundle: SyncBundle,
    ): SyncBundle = guarded {
        val ownNonce = randomNonce()
        send(output, SyncHello(ownId, ownNonce))
        val reply = receive<SyncHelloReply>(input)
        if (!reply.known) throw SyncFailure.UnknownDevice()
        if (reply.busy) throw SyncFailure.Busy()
        requireNonce(reply.nonce)
        val peer = pairing(reply.id) ?: throw SyncFailure.UnknownDevice()

        val sessionKey = SyncCrypto.sessionKey(peer.secret, ownNonce, reply.nonce)
        val cipher = SyncCrypto.FrameCipher(sessionKey, isInitiator = true)
        sendSealed(output, cipher, encode(ownBundle))
        val peerBundle = decode<SyncBundle>(receiveSealed(input, cipher))
        // Once DONE is sent the other side applies, so this side must still be going to as well
        currentCoroutineContext().ensureActive()
        sendSealed(output, cipher, DONE)
        requireDone(receiveSealed(input, cipher))
        peerBundle
    }

    /** Returns the other device's bundle once both sides have received everything. */
    suspend fun syncAsResponder(
        input: InputStream,
        output: OutputStream,
        pairing: (String) -> PairedDevice?,
        ownBundle: SyncBundle,
        isBusy: Boolean = false,
    ): SyncBundle = guarded {
        val hello = receive<SyncHello>(input)
        requireNonce(hello.nonce)
        val peer = pairing(hello.id)
        val ownNonce = randomNonce()
        send(output, SyncHelloReply(ownId, ownNonce, known = peer != null, busy = isBusy))
        if (peer == null) throw SyncFailure.UnknownDevice()
        if (isBusy) throw SyncFailure.Busy()

        val sessionKey = SyncCrypto.sessionKey(peer.secret, hello.nonce, ownNonce)
        val cipher = SyncCrypto.FrameCipher(sessionKey, isInitiator = false)
        // Strictly one side writing at a time, so a large bundle can't fill both socket buffers at once
        val peerBundle = decode<SyncBundle>(receiveSealed(input, cipher))
        sendSealed(output, cipher, encode(ownBundle))
        requireDone(receiveSealed(input, cipher))
        currentCoroutineContext().ensureActive()
        sendSealed(output, cipher, DONE)
        peerBundle
    }

    private suspend fun exchangeConfirmations(
        input: InputStream,
        output: OutputStream,
        secret: ByteArray,
        code: String,
        isInitiator: Boolean,
        confirmCode: suspend (String) -> Boolean,
    ) {
        val accepted = confirmCode(code)
        send(output, PairConfirm(accepted, SyncCrypto.confirmationMac(secret, fromInitiator = isInitiator)))
        val peerConfirm = receive<PairConfirm>(input)
        if (!accepted) throw SyncFailure.WrongCode()

        val expectedMac = SyncCrypto.confirmationMac(secret, fromInitiator = !isInitiator)
        val peerVerified = peerConfirm.accepted && MessageDigest.isEqual(expectedMac, peerConfirm.mac)
        if (!peerVerified) throw SyncFailure.Rejected()
    }

    private fun sendSealed(output: OutputStream, cipher: SyncCrypto.FrameCipher, plain: ByteArray) {
        writeFrame(output, cipher.seal(plain))
    }

    private fun receiveSealed(input: InputStream, cipher: SyncCrypto.FrameCipher): ByteArray {
        return cipher.open(readFrame(input))
    }

    private fun requireDone(frame: ByteArray) {
        if (!frame.contentEquals(DONE)) throw SyncFailure.Rejected()
    }

    private fun requirePublicKey(key: ByteArray) {
        if (key.size != P256_PUBLIC_KEY_BYTES) throw SyncFailure.Rejected()
    }

    private fun requireNonce(nonce: ByteArray) {
        if (nonce.size != NONCE_BYTES) throw SyncFailure.Rejected()
    }

    private suspend fun <T> guarded(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: SyncFailure) {
            throw e
        } catch (e: GeneralSecurityException) {
            throw SyncFailure.Rejected().initCause(e)
        } catch (e: SerializationException) {
            throw SyncFailure.Rejected().initCause(e)
        } catch (e: IOException) {
            throw SyncFailure.Interrupted().initCause(e)
        }
    }

    private inline fun <reified T> send(output: OutputStream, message: T) = writeFrame(output, encode(message))

    private inline fun <reified T> receive(input: InputStream): T = decode(readFrame(input, MAX_HANDSHAKE_FRAME_BYTES))

    private inline fun <reified T> encode(value: T): ByteArray = ProtoBuf.encodeToByteArray(serializer<T>(), value)

    private inline fun <reified T> decode(bytes: ByteArray): T {
        val deserializer: KSerializer<T> = serializer()
        return ProtoBuf.decodeFromByteArray(deserializer, bytes)
    }

    companion object {
        /** Well above any real library's backup, small enough to refuse a bogus length before allocating it. */
        const val MAX_FRAME_BYTES = 256 * 1024 * 1024

        /** Handshake messages come before either side is authenticated, so they stay small. */
        private const val MAX_HANDSHAKE_FRAME_BYTES = 16 * 1024

        private const val READ_CHUNK_BYTES = 64 * 1024

        private const val NONCE_BYTES = 32

        /** An X.509-encoded P-256 public key. */
        private const val P256_PUBLIC_KEY_BYTES = 91

        private val DONE = byteArrayOf(1)
        private val random = SecureRandom()

        private fun randomNonce() = ByteArray(NONCE_BYTES).also(random::nextBytes)

        fun writeFrame(output: OutputStream, payload: ByteArray) {
            val stream = DataOutputStream(output)
            stream.writeInt(payload.size)
            stream.write(payload)
            stream.flush()
        }

        /**
         * Reads one length-prefixed frame. Memory grows with the bytes that actually arrive, so a peer can't make
         * this allocate a large frame by only announcing one.
         */
        fun readFrame(input: InputStream, maxBytes: Int = MAX_FRAME_BYTES): ByteArray {
            val stream = DataInputStream(input)
            try {
                val size = stream.readInt()
                if (size !in 0..maxBytes) throw SyncFailure.Rejected()
                val frame = ByteArrayOutputStream(minOf(size, READ_CHUNK_BYTES))
                val chunk = ByteArray(minOf(size, READ_CHUNK_BYTES))
                var remaining = size
                while (remaining > 0) {
                    val read = stream.read(chunk, 0, minOf(remaining, chunk.size))
                    if (read == -1) throw EOFException()
                    frame.write(chunk, 0, read)
                    remaining -= read
                }
                return frame.toByteArray()
            } catch (e: EOFException) {
                throw SyncFailure.Interrupted().initCause(e)
            }
        }
    }
}

@Serializable
private class PairCommit(
    @ProtoNumber(1) val id: String,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val commitment: ByteArray,
)

@Serializable
private class PairKey(
    @ProtoNumber(1) val id: String,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val publicKey: ByteArray,
)

@Serializable
private class PairReveal(
    @ProtoNumber(1) val publicKey: ByteArray,
    @ProtoNumber(2) val nonce: ByteArray,
)

@Serializable
private class PairConfirm(
    @ProtoNumber(1) val accepted: Boolean,
    @ProtoNumber(2) val mac: ByteArray,
)

@Serializable
private class SyncHello(
    @ProtoNumber(1) val id: String,
    @ProtoNumber(2) val nonce: ByteArray,
)

@Serializable
private class SyncHelloReply(
    @ProtoNumber(1) val id: String,
    @ProtoNumber(2) val nonce: ByteArray,
    @ProtoNumber(3) val known: Boolean,
    @ProtoNumber(4) val busy: Boolean = false,
)
