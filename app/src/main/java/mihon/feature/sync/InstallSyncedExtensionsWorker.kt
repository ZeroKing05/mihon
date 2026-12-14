package mihon.feature.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.extension.ExtensionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import logcat.LogPriority
import mihon.app.di.AppGraph
import mihon.core.metro.metroGraph
import tachiyomi.core.common.util.system.logcat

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
                extensionManager.installExtension(available).first { it.isCompleted() }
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
