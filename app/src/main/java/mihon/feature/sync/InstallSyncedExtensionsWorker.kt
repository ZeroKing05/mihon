package mihon.feature.sync

import android.content.Context
import android.content.Intent
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.util.system.cancelNotification
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.app.di.AppGraph
import mihon.core.metro.metroGraph
import tachiyomi.core.common.util.system.logcat
import kotlin.time.Duration.Companion.minutes

/** Installs, one at a time, the extensions a sync found missing. */
class InstallSyncedExtensionsWorker(context: Context, workerParams: WorkerParameters) :
    CoroutineWorker(context, workerParams) {

    private val graph: AppGraph = context.metroGraph()

    @Inject private lateinit var extensionManager: ExtensionManager

    /** A missing extension and the repo whose listing was chosen for it. */
    data class Listing(val pkgName: String, val storeIndexUrl: String)

    override suspend fun doWork(): Result {
        graph.inject(this)
        val pkgNames = inputData.getNullableStringArray(PKG_NAMES_KEY).orEmpty().filterNotNull()
        val storeUrls = inputData.getNullableStringArray(STORE_URLS_KEY).orEmpty().filterNotNull()
        val listings = pkgNames.zip(storeUrls) { pkgName, url -> Listing(pkgName, url) }

        // The app may have restarted since the sync, which leaves the available list empty
        if (extensionManager.availableExtensionsFlow.value.isEmpty()) {
            extensionManager.findAvailableExtensions()
        }
        val installed = (extensionManager.getLoadedExtensions() + extensionManager.getNotLoadedExtensions())
            .map { it.pkgName }
            .toSet()

        for (listing in listings) {
            if (listing.pkgName in installed) continue
            val available = extensionManager.availableExtensionsFlow.value.firstOrNull {
                it.pkgName == listing.pkgName && it.store.indexUrl == listing.storeIndexUrl
            } ?: continue
            try {
                // Bounded, so an install prompt the system never shows can't hold up the rest
                withTimeoutOrNull(INSTALL_TIMEOUT) {
                    extensionManager.installExtension(available).first { it.isCompleted() }
                } ?: logcat(LogPriority.WARN) { "Gave up waiting for ${listing.pkgName} to install" }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e) { "Failed to install ${listing.pkgName}" }
            }
        }
        return Result.success()
    }

    companion object {
        private const val PKG_NAMES_KEY = "pkg_names"
        private const val STORE_URLS_KEY = "store_urls"
        private val INSTALL_TIMEOUT = 5.minutes

        fun putListings(intent: Intent, listings: List<Listing>) {
            intent.putExtra(PKG_NAMES_KEY, listings.map { it.pkgName }.toTypedArray())
            intent.putExtra(STORE_URLS_KEY, listings.map { it.storeIndexUrl }.toTypedArray())
        }

        /** Starts installing the listings [putListings] added to [intent], if any. */
        fun startFrom(context: Context, intent: Intent) {
            val pkgNames = intent.getStringArrayExtra(PKG_NAMES_KEY) ?: return
            context.cancelNotification(Notifications.ID_SYNC_EXTENSIONS)
            val storeUrls = intent.getStringArrayExtra(STORE_URLS_KEY).orEmpty()
            start(context, pkgNames.zip(storeUrls) { pkgName, url -> Listing(pkgName, url) })
        }

        fun start(context: Context, listings: List<Listing>) {
            val inputData = workDataOf(
                PKG_NAMES_KEY to listings.map { it.pkgName }.toTypedArray(),
                STORE_URLS_KEY to listings.map { it.storeIndexUrl }.toTypedArray(),
            )
            val request = OneTimeWorkRequestBuilder<InstallSyncedExtensionsWorker>()
                .setInputData(inputData)
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}
