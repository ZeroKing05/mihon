package mihon.feature.sync

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.protobuf.ProtoNumber
import kotlin.io.encoding.Base64

/** What one device sends the other in a sync. */
@Serializable
class SyncBundle(
    @ProtoNumber(1) val deviceName: String,
    /** A gzipped backup without any settings. */
    @ProtoNumber(2) val backup: ByteArray,
    /** The sender's ranking tabs, as stored by the ranking feature. */
    @ProtoNumber(3) val rankingTabs: String,
    @ProtoNumber(4) val extensions: List<SyncedExtension>,
)

/** A device this one has paired with. [secret] is the key both agreed on at pairing. */
@Serializable
data class PairedDevice(
    val id: String,
    val name: String,
    @Serializable(with = Base64Serializer::class) val secret: ByteArray,
    val lastSyncedAt: Long? = null,
)

private object Base64Serializer : KSerializer<ByteArray> {
    override val descriptor = PrimitiveSerialDescriptor("Base64", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: ByteArray) = encoder.encodeString(Base64.encode(value))
    override fun deserialize(decoder: Decoder): ByteArray = Base64.decode(decoder.decodeString())
}
