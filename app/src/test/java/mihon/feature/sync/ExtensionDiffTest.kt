package mihon.feature.sync

import eu.kanade.tachiyomi.extension.model.Extension
import io.kotest.matchers.shouldBe
import mihon.domain.extension.model.ContentWarning
import mihon.domain.extension.model.ExtensionStore
import org.junit.jupiter.api.Test

class ExtensionDiffTest {

    private fun store(indexUrl: String, signingKey: String) = ExtensionStore(
        indexUrl = indexUrl,
        name = indexUrl,
        badgeLabel = "",
        signingKey = signingKey,
        contact = ExtensionStore.Contact(website = "", discord = null),
        isLegacy = false,
        extensionListUrl = null,
    )

    private fun available(pkgName: String, store: ExtensionStore, versionCode: Long = 1) = Extension.Available(
        name = pkgName,
        pkgName = pkgName,
        versionName = "1.0",
        versionCode = versionCode,
        libVersion = 1.5,
        lang = "en",
        contentWarning = ContentWarning.SAFE,
        sources = emptyList(),
        apkUrl = "",
        iconUrl = "",
        store = store,
    )

    private fun synced(pkgName: String, signatures: List<String> = listOf("key"), storeIndexUrl: String? = null) =
        SyncedExtension(pkgName = pkgName, name = pkgName, signatures = signatures, storeIndexUrl = storeIndexUrl)

    private val storeA = store("https://a/index.json", "key")

    @Test
    fun `installed packages are skipped`() {
        val remote = listOf(synced("one"), synced("two"))

        val result = findMissingExtensions(remote, setOf("one", "two"), listOf(available("one", storeA)))

        result shouldBe MissingExtensions(installable = emptyList(), unavailable = emptyList())
    }

    @Test
    fun `picks listing whose store key is in remote signatures`() {
        val listing = available("one", storeA)

        val result = findMissingExtensions(listOf(synced("one")), emptySet(), listOf(listing))

        result shouldBe MissingExtensions(installable = listOf(listing), unavailable = emptyList())
    }

    @Test
    fun `prefers same store url when several match`() {
        val storeB = store("https://b/index.json", "key")
        val fromA = available("one", storeA, versionCode = 1)
        val fromB = available("one", storeB, versionCode = 5)

        val result = findMissingExtensions(
            remote = listOf(synced("one", storeIndexUrl = storeA.indexUrl)),
            installedPkgs = emptySet(),
            available = listOf(fromB, fromA),
        )

        result.installable shouldBe listOf(fromA)
    }

    @Test
    fun `wrong key goes to unavailable`() {
        val other = available("one", store("https://c/index.json", "other-key"))
        val remote = synced("one")

        val result = findMissingExtensions(listOf(remote), emptySet(), listOf(other))

        result shouldBe MissingExtensions(installable = emptyList(), unavailable = listOf(remote))
    }

    @Test
    fun `not listed goes to unavailable`() {
        val remote = synced("one")

        val result = findMissingExtensions(listOf(remote), emptySet(), listOf(available("two", storeA)))

        result shouldBe MissingExtensions(installable = emptyList(), unavailable = listOf(remote))
    }
}
