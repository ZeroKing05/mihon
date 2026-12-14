package mihon.feature.sync

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.zacsweers.metro.Inject
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.backup.BackupNotifier
import eu.kanade.tachiyomi.data.backup.restore.BackupRestoreWorker
import eu.kanade.tachiyomi.data.backup.restore.BackupRestorer
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.isReleaseBuildType
import eu.kanade.tachiyomi.util.system.notify
import eu.kanade.tachiyomi.util.system.setForegroundSafely
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.protobuf.ProtoBuf
import logcat.LogPriority
import mihon.app.di.AppGraph
import mihon.core.metro.metroGraph
import mihon.feature.ranking.FIRST_RANDOM_ID
import mihon.feature.ranking.decodeRankingTabs
import mihon.feature.ranking.encodeRankingTabs
import mihon.feature.ranking.mergeRankingTabs
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.library.service.LibraryPreferences
import java.io.File
import kotlin.random.Random

/** Applies a bundle received from another device: library, ranking tabs, then the missing-extensions notification. */
class ApplySyncWorker(private val context: Context, workerParams: WorkerParameters) :
    CoroutineWorker(context, workerParams) {

    private val graph: AppGraph = context.metroGraph()

    @Inject private lateinit var backupRestorerFactory: BackupRestorer.Factory

    @Inject private lateinit var notifier: BackupNotifier

    @Inject private lateinit var libraryPreferences: LibraryPreferences

    @Inject private lateinit var extensionManager: ExtensionManager

    @Inject private lateinit var basePreferences: BasePreferences

    override suspend fun doWork(): Result {
        graph.inject(this)
        val bundleFile = inputData.getString(BUNDLE_PATH_KEY)?.let(::File) ?: return Result.failure()
        val backupFile = File(context.cacheDir, "${bundleFile.name}.tachibk")

        if (BackupRestoreWorker.isRunning(WorkManager.getInstance(context))) {
            bundleFile.delete()
            showError("A restore is in progress. Sync again once it's done.")
            return Result.failure()
        }

        setForegroundSafely()
        return try {
            withContext(Dispatchers.IO) {
                val bundle = ProtoBuf.decodeFromByteArray(SyncBundle.serializer(), bundleFile.readBytes())
                restoreLibrary(bundle, backupFile)
                mergeRankings(bundle)
                offerMissingExtensions(bundle)
            }
            Result.success()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logcat(LogPriority.ERROR, e)
            showError(e.message)
            Result.failure()
        } finally {
            bundleFile.delete()
            backupFile.delete()
            context.cancelNotification(Notifications.ID_RESTORE_PROGRESS)
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        return ForegroundInfo(
            Notifications.ID_RESTORE_PROGRESS,
            notifier.showRestoreProgress(sync = true).build(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
    }

    private suspend fun restoreLibrary(bundle: SyncBundle, backupFile: File) {
        // A device with an empty library sends no backup
        if (bundle.backup.isEmpty()) return
        backupFile.writeBytes(bundle.backup)
        backupRestorerFactory.create(notifier = notifier, isSync = true)
            .restore(Uri.fromFile(backupFile), SYNC_RESTORE_OPTIONS)
    }

    private fun mergeRankings(bundle: SyncBundle) {
        val local = decodeRankingTabs(libraryPreferences.rankingTabs.get(), libraryPreferences.rankingList.get())
        val incoming = decodeRankingTabs(bundle.rankingTabs, "")
        val merged = mergeRankingTabs(local, incoming) { Random.nextLong(FIRST_RANDOM_ID, Long.MAX_VALUE) }
        libraryPreferences.rankingTabs.set(encodeRankingTabs(merged))
    }

    private suspend fun offerMissingExtensions(bundle: SyncBundle) {
        // The restore may have added repos, so their listings are fetched again first
        extensionManager.findAvailableExtensions()
        val installed = extensionManager.getLoadedExtensions() + extensionManager.getNotLoadedExtensions()
        val missing = findMissingExtensions(
            remote = bundle.extensions.distinctBy { it.pkgName },
            installedPkgs = installed.map { it.pkgName }.toSet(),
            available = extensionManager.availableExtensionsFlow.value,
        )
        val count = missing.installable.size + missing.unavailable.size
        if (count == 0) return

        val names = missing.installable.map { it.name } + missing.unavailable.map { it.name }
        val details = buildList {
            add(names.joinToString())
            if (missing.unavailable.isNotEmpty()) {
                add("Not available from your repos: ${missing.unavailable.joinToString { it.name }}")
            }
            val privateInstallerSelectable = !isReleaseBuildType
            val usesPrivateInstaller =
                basePreferences.extensionInstaller.get() == BasePreferences.ExtensionInstaller.PRIVATE
            if (missing.installable.isNotEmpty() && privateInstallerSelectable && !usesPrivateInstaller) {
                add(PRIVATE_INSTALLER_TIP)
            }
        }

        context.notify(Notifications.ID_SYNC_EXTENSIONS, Notifications.CHANNEL_BACKUP_RESTORE_COMPLETE) {
            setSmallIcon(R.drawable.ic_mihon)
            setContentTitle("$count extensions from ${bundle.deviceName} aren't installed here")
            setContentText(names.joinToString())
            setStyle(NotificationCompat.BigTextStyle().bigText(details.joinToString("\n\n")))
            setAutoCancel(true)
            if (missing.installable.isNotEmpty()) {
                val listings = missing.installable.map {
                    InstallSyncedExtensionsWorker.Listing(it.pkgName, it.store.indexUrl)
                }
                addAction(
                    R.drawable.ic_mihon,
                    "Install all",
                    NotificationReceiver.installSyncedExtensionsPendingBroadcast(context, listings),
                )
            }
        }
    }

    private fun showError(message: String?) {
        context.notify(Notifications.ID_SYNC_ERROR, Notifications.CHANNEL_BACKUP_RESTORE_COMPLETE) {
            setSmallIcon(R.drawable.ic_mihon)
            setContentTitle("Sync failed")
            setContentText(message)
        }
    }

    companion object {
        private const val BUNDLE_PATH_KEY = "bundle_path"

        private const val PRIVATE_INSTALLER_TIP = "Android will ask you to confirm each one. To skip that, set the " +
            "extension installer to Private in Settings → Advanced."

        private val SYNC_RESTORE_OPTIONS = RestoreOptions(appSettings = false, sourceSettings = false)

        /** Saves [bundle] and applies it in the background, after any sync still being applied. */
        fun start(context: Context, bundle: SyncBundle) {
            val bundleFile = File(context.cacheDir, "sync_in_${System.currentTimeMillis()}.bin")
            bundleFile.writeBytes(ProtoBuf.encodeToByteArray(SyncBundle.serializer(), bundle))
            val request = OneTimeWorkRequestBuilder<ApplySyncWorker>()
                .setInputData(workDataOf(BUNDLE_PATH_KEY to bundleFile.path))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(TAG, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }

        private const val TAG = "ApplySync"
    }
}
