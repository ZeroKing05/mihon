package mihon.feature.sync

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import eu.kanade.tachiyomi.data.backup.restore.BackupRestoreWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class DeviceSyncViewModel(
    private val context: Context,
    private val syncPreferences: SyncPreferences,
    private val connection: SyncConnection,
) : ViewModel() {

    private val discovery = DeviceDiscovery(context)
    private val visible = MutableStateFlow(false)
    private val found = MutableStateFlow(emptyList<FoundDevice>())
    private val dialog = MutableStateFlow<DeviceSyncDialog?>(null)
    private val busyWith = MutableStateFlow<String?>(null)
    private val messages = Channel<String>(Channel.UNLIMITED)

    private var visibility: Job? = null

    val events: Flow<String> = messages.receiveAsFlow()

    val state: StateFlow<DeviceSyncState> = combine(
        combine(visible, syncPreferences.deviceName.changes(), syncPreferences.pairedDevices.changes()) { v, n, _ ->
            Triple(v, n, syncPreferences.paired())
        },
        found,
        dialog,
        busyWith,
    ) { (isVisible, ownName, paired), foundDevices, currentDialog, busy ->
        val pairedIds = paired.map { it.id }.toSet()
        DeviceSyncState(
            ownName = ownName,
            visible = isVisible,
            paired = paired.map { device -> PairedRow(device, foundDevices.firstOrNull { it.id == device.id }) },
            unpaired = foundDevices.filterNot { it.id in pairedIds },
            dialog = currentDialog,
            busyWith = busy,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DeviceSyncState())

    init {
        viewModelScope.launch {
            discovery.discover(syncPreferences.ownId()).collect { found.value = it }
        }
        setVisible(true)
    }

    /** While visible, this device advertises itself and accepts pairing and sync requests. */
    fun setVisible(value: Boolean) {
        visibility?.cancel()
        visibility = null
        visible.value = value
        if (!value) return

        val job = Job(viewModelScope.coroutineContext[Job])
        val scope = CoroutineScope(viewModelScope.coroutineContext + job)
        val port = connection.startServer(scope, ::askToConfirmCode, ::onIncoming)
        val advertisement = discovery.advertise(syncPreferences.ownId(), syncPreferences.deviceName.get(), port)
        job.invokeOnCompletion { advertisement.close() }
        visibility = job
    }

    fun pair(device: FoundDevice) = runBusy(device.name) {
        val paired = connection.pair(device, ::askToConfirmCode)
        messages.send("Paired with ${paired.name}")
    }

    fun sync(device: FoundDevice) = runBusy(device.name) {
        if (BackupRestoreWorker.isRunning(WorkManager.getInstance(context))) {
            messages.send("A restore is in progress. Sync again once it's done.")
            return@runBusy
        }
        val peerName = connection.sync(device)
        messages.send("Synced with $peerName")
    }

    fun remove(device: PairedDevice) {
        syncPreferences.removePaired(device.id)
        dialog.value = null
    }

    fun showDialog(value: DeviceSyncDialog) {
        // A pairing code waiting for an answer stays on top
        dialog.update { if (it is DeviceSyncDialog.ConfirmCode) it else value }
    }

    fun dismissDialog() {
        val current = dialog.value
        if (current is DeviceSyncDialog.ConfirmCode) current.answer.complete(false)
        dialog.value = null
    }

    fun answerCode(matches: Boolean) {
        val current = dialog.value as? DeviceSyncDialog.ConfirmCode ?: return
        current.answer.complete(matches)
        dialog.value = null
    }

    private suspend fun askToConfirmCode(code: String): Boolean = dialog.askToConfirmCode(code)

    private fun onIncoming(result: IncomingResult) {
        val message = when (result) {
            is IncomingResult.Paired -> "Paired with ${result.device.name}"
            is IncomingResult.Synced -> "Synced with ${result.peerName}"
            is IncomingResult.Failed if result.failure is SyncFailure.Busy ->
                "Sync refused: a restore is in progress. Sync again once it's done."
            is IncomingResult.Failed -> failureMessage(result.failure, peerName = "The other device")
        }
        messages.trySend(message)
    }

    private fun runBusy(peerName: String, block: suspend () -> Unit) {
        if (busyWith.value != null) return
        busyWith.value = peerName
        viewModelScope.launch {
            try {
                block()
            } catch (e: SyncFailure) {
                messages.send(failureMessage(e, peerName))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e)
                messages.send("Something went wrong with $peerName. Try again.")
            } finally {
                busyWith.value = null
            }
        }
    }

    private fun failureMessage(failure: SyncFailure, peerName: String): String = when (failure) {
        is SyncFailure.Interrupted ->
            "$peerName isn't reachable. Check both devices are on the same Wi-Fi and have this screen open."
        is SyncFailure.WrongCode -> "The codes didn't match, so the devices weren't paired."
        is SyncFailure.UnknownDevice -> "Pairing no longer valid — remove it and pair again."
        is SyncFailure.Rejected -> "Connection rejected."
        is SyncFailure.Busy -> "$peerName is restoring a backup. Sync again once it's done."
    }

    override fun onCleared() {
        visibility?.cancel()
    }
}

@Immutable
data class DeviceSyncState(
    val ownName: String = "",
    val visible: Boolean = false,
    val paired: List<PairedRow> = emptyList(),
    val unpaired: List<FoundDevice> = emptyList(),
    val dialog: DeviceSyncDialog? = null,
    /** The device a pairing or sync started here is running with. */
    val busyWith: String? = null,
)

/** A paired device and, when it's visible on the network now, where to reach it. */
data class PairedRow(val device: PairedDevice, val found: FoundDevice?)

/** Shows [code] until the user answers or the pairing asking ends. Declines while another code is being shown. */
internal suspend fun MutableStateFlow<DeviceSyncDialog?>.askToConfirmCode(code: String): Boolean {
    val prompt = DeviceSyncDialog.ConfirmCode(code, CompletableDeferred())
    val shown = updateAndGet { if (it is DeviceSyncDialog.ConfirmCode) it else prompt }
    if (shown !== prompt) return false
    try {
        return prompt.answer.await()
    } finally {
        update { if (it === prompt) null else it }
    }
}

sealed interface DeviceSyncDialog {
    data class ConfirmCode(val code: String, val answer: CompletableDeferred<Boolean>) : DeviceSyncDialog
    data class Remove(val device: PairedDevice) : DeviceSyncDialog
}
