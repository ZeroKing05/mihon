package mihon.feature.sync

import eu.kanade.tachiyomi.extension.model.Extension
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
data class SyncedExtension(
    @ProtoNumber(1) val pkgName: String,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val signatures: List<String>,
    @ProtoNumber(4) val storeIndexUrl: String?,
)

fun Extension.Installed.toSynced() = SyncedExtension(
    pkgName = pkgName,
    name = name,
    signatures = signatures,
    storeIndexUrl = store?.indexUrl,
)

data class MissingExtensions(
    val installable: List<Extension.Available>,
    val unavailable: List<SyncedExtension>,
)

/**
 * Splits the extensions of another device that aren't installed here into those that can be installed
 * from [available] and those that can't. A listing only counts if its store's signing key is one the
 * remote apk is signed with, so what gets installed is the same extension.
 */
fun findMissingExtensions(
    remote: List<SyncedExtension>,
    installedPkgs: Set<String>,
    available: List<Extension.Available>,
): MissingExtensions {
    val installable = mutableListOf<Extension.Available>()
    val unavailable = mutableListOf<SyncedExtension>()

    for (extension in remote.filter { it.pkgName !in installedPkgs }) {
        val listing = available
            .filter { it.pkgName == extension.pkgName && it.store.signingKey in extension.signatures }
            .maxWithOrNull(
                compareBy<Extension.Available> { it.store.indexUrl == extension.storeIndexUrl }
                    .thenBy { it.versionCode },
            )
        if (listing != null) installable += listing else unavailable += extension
    }

    return MissingExtensions(installable, unavailable)
}
