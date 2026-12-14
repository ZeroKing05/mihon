package mihon.feature.sync

import io.kotest.matchers.shouldBe
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.jupiter.api.Test

class SyncBundleTest {

    @Test
    fun `bundle survives protobuf round trip`() {
        val bundle = SyncBundle(
            deviceName = "Phone",
            backup = byteArrayOf(1, 2, 3, 4),
            rankingTabs = """[{"id":0,"name":"Ranking","position":0,"keys":["1|/a"]}]""",
            extensions = listOf(
                SyncedExtension("pkg.one", "One", listOf("keyA"), "https://repo/one"),
                SyncedExtension("pkg.two", "Two", listOf("keyB", "keyC"), null),
            ),
        )

        val decoded = ProtoBuf.decodeFromByteArray(
            SyncBundle.serializer(),
            ProtoBuf.encodeToByteArray(SyncBundle.serializer(), bundle),
        )

        decoded.deviceName shouldBe bundle.deviceName
        decoded.backup.toList() shouldBe bundle.backup.toList()
        decoded.rankingTabs shouldBe bundle.rankingTabs
        decoded.extensions shouldBe bundle.extensions
    }

    @Test
    fun `paired devices survive json round trip`() {
        val devices = listOf(PairedDevice("tablet-id", "Tablet", ByteArray(32) { it.toByte() }, lastSyncedAt = 42))

        val decoded = decodePairedDevices(encodePairedDevices(devices))

        decoded.single().id shouldBe "tablet-id"
        decoded.single().secret.toList() shouldBe devices.single().secret.toList()
        decoded.single().lastSyncedAt shouldBe 42
    }

    @Test
    fun `unreadable paired devices decode as none`() {
        decodePairedDevices("not json") shouldBe emptyList()
        decodePairedDevices("") shouldBe emptyList()
    }
}
