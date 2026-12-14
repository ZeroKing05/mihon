package mihon.feature.sync

import android.content.Context
import android.net.Uri
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.backup.create.BackupCreator
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.extension.ExtensionManager
import mihon.feature.ranking.decodeRankingTabs
import mihon.feature.ranking.encodeRankingTabs
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetFavorites
import tachiyomi.domain.manga.repository.MangaRepository
import java.io.File

/** Gathers what this device sends in a sync. */
@Inject
class SyncBundleBuilder(
    private val context: Context,
    private val backupCreatorFactory: BackupCreator.Factory,
    private val getFavorites: GetFavorites,
    private val mangaRepository: MangaRepository,
    private val libraryPreferences: LibraryPreferences,
    private val extensionManager: ExtensionManager,
    private val syncPreferences: SyncPreferences,
) {

    suspend fun build(): SyncBundle {
        val rankingTabs = decodeRankingTabs(libraryPreferences.rankingTabs.get(), libraryPreferences.rankingList.get())
        val installed = extensionManager.getLoadedExtensions() + extensionManager.getNotLoadedExtensions()
        return SyncBundle(
            deviceName = syncPreferences.deviceName.get(),
            backup = createBackup(),
            rankingTabs = encodeRankingTabs(rankingTabs),
            extensions = installed.map { it.toSynced() },
        )
    }

    /** Empty when there's nothing to back up: the backup creator refuses an empty library, as on a new device. */
    private suspend fun createBackup(): ByteArray {
        val hasEntries = getFavorites.await().isNotEmpty() || mangaRepository.getReadMangaNotInLibrary().isNotEmpty()
        if (!hasEntries) return ByteArray(0)

        val file = File(context.cacheDir, OUTGOING_BACKUP_FILE)
        file.delete()
        file.createNewFile()
        try {
            backupCreatorFactory.create(isAutoBackup = false).backup(Uri.fromFile(file), SYNC_BACKUP_OPTIONS)
            return file.readBytes()
        } finally {
            file.delete()
        }
    }

    private companion object {
        const val OUTGOING_BACKUP_FILE = "sync_out.tachibk"

        val SYNC_BACKUP_OPTIONS = BackupOptions(appSettings = false, sourceSettings = false, privateSettings = false)
    }
}
