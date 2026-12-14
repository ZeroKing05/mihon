package mihon.feature.sync

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

class SyncProtocolTest {

    private val phone = SyncProtocol(ownId = "phone-id", ownName = "Phone")
    private val tablet = SyncProtocol(ownId = "tablet-id", ownName = "Tablet")

    @Test
    fun `pairing succeeds when codes match`() = withConnection { initiator, responder ->
        var shownOnPhone = ""
        var shownOnTablet = ""
        val tabletSide = async {
            tablet.pairAsResponder(responder.inputStream, responder.outputStream) {
                shownOnTablet = it
                true
            }
        }

        val pairedTablet = phone.pairAsInitiator(initiator.inputStream, initiator.outputStream) {
            shownOnPhone = it
            true
        }
        val pairedPhone = tabletSide.await()

        shownOnPhone shouldBe shownOnTablet
        pairedTablet.id shouldBe "tablet-id"
        pairedTablet.name shouldBe "Tablet"
        pairedPhone.id shouldBe "phone-id"
        pairedPhone.name shouldBe "Phone"
        pairedTablet.secret.toList() shouldBe pairedPhone.secret.toList()
    }

    @Test
    fun `pairing fails when codes differ`() = withConnection { initiator, responder ->
        val tabletSide = async {
            runCatching { tablet.pairAsResponder(responder.inputStream, responder.outputStream) { true } }
        }

        shouldThrow<SyncFailure.WrongCode> {
            phone.pairAsInitiator(initiator.inputStream, initiator.outputStream) { false }
        }
        tabletSide.await().exceptionOrNull()!!::class shouldBe SyncFailure.Rejected::class
    }

    @Test
    fun `sync exchanges bundles both ways`() = withConnection { initiator, responder ->
        val (phonePairing, tabletPairing) = pair(initiator, responder)
        val phoneBundle = bundle("Phone", 1)
        val tabletBundle = bundle("Tablet", 2)

        val tabletSide = async {
            tablet.syncAsResponder(
                responder.inputStream,
                responder.outputStream,
                { phonePairing.takeIf { _ -> it == "phone-id" } },
                tabletBundle,
            )
        }
        val receivedByPhone = phone.syncAsInitiator(
            initiator.inputStream,
            initiator.outputStream,
            { tabletPairing.takeIf { _ -> it == "tablet-id" } },
            phoneBundle,
        )
        val receivedByTablet = tabletSide.await()

        receivedByPhone.deviceName shouldBe "Tablet"
        receivedByPhone.backup.toList() shouldBe tabletBundle.backup.toList()
        receivedByTablet.deviceName shouldBe "Phone"
        receivedByTablet.backup.toList() shouldBe phoneBundle.backup.toList()
        receivedByTablet.rankingTabs shouldBe phoneBundle.rankingTabs
        receivedByTablet.extensions shouldBe phoneBundle.extensions
    }

    @Test
    fun `sync fails with UnknownDevice when peer has no pairing`() = withConnection { initiator, responder ->
        val (_, tabletPairing) = pair(initiator, responder)
        val tabletSide = async {
            runCatching {
                tablet.syncAsResponder(responder.inputStream, responder.outputStream, { null }, bundle("Tablet", 2))
            }
        }

        shouldThrow<SyncFailure.UnknownDevice> {
            phone.syncAsInitiator(initiator.inputStream, initiator.outputStream, { tabletPairing }, bundle("Phone", 1))
        }
        tabletSide.await().exceptionOrNull()!!::class shouldBe SyncFailure.UnknownDevice::class
    }

    @Test
    fun `sync aborts without result when stream ends early`() = withConnection { initiator, responder ->
        val (_, tabletPairing) = pair(initiator, responder)
        val tabletSide = async {
            // Reads the hello, then leaves without answering
            SyncProtocol.readFrame(responder.inputStream)
            responder.close()
        }

        shouldThrow<SyncFailure.Interrupted> {
            phone.syncAsInitiator(initiator.inputStream, initiator.outputStream, { tabletPairing }, bundle("Phone", 1))
        }
        tabletSide.await()
    }

    @Test
    fun `oversized frame is rejected`() = withConnection { initiator, responder ->
        DataOutputStream(initiator.outputStream).apply {
            writeInt(SyncProtocol.MAX_FRAME_BYTES + 1)
            flush()
        }

        shouldThrow<SyncFailure.Rejected> {
            SyncProtocol.readFrame(responder.inputStream)
        }
    }

    @Test
    fun `unpaired peer can't announce a large handshake frame`() = withConnection { initiator, responder ->
        DataOutputStream(initiator.outputStream).apply {
            writeInt(1_000_000)
            flush()
        }
        initiator.shutdownOutput()

        shouldThrow<SyncFailure.Rejected> {
            tablet.syncAsResponder(responder.inputStream, responder.outputStream, { null }, bundle("Tablet", 2))
        }
    }

    @Test
    fun `sync is refused on both sides while the responder is restoring`() = withConnection { initiator, responder ->
        val (phonePairing, tabletPairing) = pair(initiator, responder)
        val tabletSide = async {
            runCatching {
                tablet.syncAsResponder(
                    responder.inputStream,
                    responder.outputStream,
                    { phonePairing },
                    bundle("Tablet", 2),
                    isBusy = true,
                )
            }
        }

        shouldThrow<SyncFailure.Busy> {
            phone.syncAsInitiator(initiator.inputStream, initiator.outputStream, { tabletPairing }, bundle("Phone", 1))
        }
        tabletSide.await().exceptionOrNull()!!::class shouldBe SyncFailure.Busy::class
    }

    private suspend fun pair(initiator: Socket, responder: Socket): Pair<PairedDevice, PairedDevice> {
        return coroutineScope {
            val tabletSide = async { tablet.pairAsResponder(responder.inputStream, responder.outputStream) { true } }
            val pairedTablet = phone.pairAsInitiator(initiator.inputStream, initiator.outputStream) { true }
            tabletSide.await() to pairedTablet
        }
    }

    private fun bundle(name: String, seed: Int) = SyncBundle(
        deviceName = name,
        backup = ByteArray(200_000) { (it * seed).toByte() },
        rankingTabs = """[{"id":0,"name":"Ranking"}]""",
        extensions = listOf(SyncedExtension("pkg.$seed", "Ext $seed", listOf("key$seed"), "https://repo/$seed")),
    )

    /** Runs [block] with a connected pair of loopback sockets: the phone dials in, the tablet accepts. */
    private fun withConnection(
        block: suspend kotlinx.coroutines.CoroutineScope.(initiator: Socket, responder: Socket) -> Unit,
    ) = runBlocking(Dispatchers.IO) {
        withTimeout(30_000) {
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
                Socket(InetAddress.getLoopbackAddress(), server.localPort).use { initiator ->
                    server.accept().use { responder ->
                        block(initiator, responder)
                    }
                }
            }
        }
    }
}
