package mihon.feature.sync

import android.content.Context
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/** What happened on a connection another device opened to this one. */
sealed interface IncomingResult {
    data class Paired(val device: PairedDevice) : IncomingResult
    data class Synced(val peerName: String) : IncomingResult
    data class Failed(val failure: SyncFailure) : IncomingResult
}

/** Opens and accepts the connections behind pairing and syncing. */
@Inject
class SyncConnection(
    private val context: Context,
    private val syncPreferences: SyncPreferences,
    private val bundleBuilder: SyncBundleBuilder,
) {

    /**
     * Accepts connections, one at a time, until [scope] ends. Returns the port it listens on.
     * [confirmCode] asks the user whether the pairing code shown matches the other device's.
     */
    fun startServer(
        scope: CoroutineScope,
        confirmCode: suspend (String) -> Boolean,
        onResult: (IncomingResult) -> Unit,
    ): Int {
        val server = ServerSocket(0)
        scope.coroutineContext.job.invokeOnCompletion { server.close() }
        scope.launch(Dispatchers.IO) {
            server.use {
                while (isActive) {
                    val socket = try {
                        runInterruptible { server.accept() }
                    } catch (e: IOException) {
                        // Closed when the scope ends
                        break
                    }
                    onResult(handleIncoming(socket, confirmCode))
                }
            }
        }
        return server.localPort
    }

    suspend fun pair(device: FoundDevice, confirmCode: suspend (String) -> Boolean): PairedDevice {
        return connect(device, INTENT_PAIR, PAIRING_TIMEOUT_MS) { socket ->
            val paired = protocol().pairAsInitiator(socket.inputStream, socket.outputStream, confirmCode)
            syncPreferences.savePaired(paired)
            paired
        }
    }

    /** Syncs with [device] and returns its name. */
    suspend fun sync(device: FoundDevice): String {
        return connect(device, INTENT_SYNC, SYNC_TIMEOUT_MS) { socket ->
            val received = protocol().syncAsInitiator(
                socket.inputStream,
                socket.outputStream,
                ::findPaired,
                bundleBuilder.build(),
            )
            applyReceived(device.id, received)
            received.deviceName
        }
    }

    private suspend fun handleIncoming(socket: Socket, confirmCode: suspend (String) -> Boolean): IncomingResult {
        return try {
            socket.use {
                when (it.inputStream.read()) {
                    INTENT_PAIR -> {
                        it.soTimeout = PAIRING_TIMEOUT_MS
                        val paired = protocol().pairAsResponder(it.inputStream, it.outputStream, confirmCode)
                        syncPreferences.savePaired(paired)
                        IncomingResult.Paired(paired)
                    }
                    INTENT_SYNC -> {
                        it.soTimeout = SYNC_TIMEOUT_MS
                        var peerId: String? = null
                        val received = protocol().syncAsResponder(
                            it.inputStream,
                            it.outputStream,
                            { id -> findPaired(id).also { peerId = id } },
                            bundleBuilder.build(),
                        )
                        applyReceived(peerId!!, received)
                        IncomingResult.Synced(received.deviceName)
                    }
                    else -> IncomingResult.Failed(SyncFailure.Rejected())
                }
            }
        } catch (e: SyncFailure) {
            IncomingResult.Failed(e)
        } catch (e: IOException) {
            IncomingResult.Failed(SyncFailure.Interrupted())
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logcat(LogPriority.ERROR, e)
            IncomingResult.Failed(SyncFailure.Rejected())
        }
    }

    private suspend fun <T> connect(
        device: FoundDevice,
        intent: Int,
        readTimeout: Int,
        block: suspend (Socket) -> T,
    ): T {
        return withContext(Dispatchers.IO) {
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(device.host, device.port), CONNECT_TIMEOUT_MS)
                    socket.soTimeout = readTimeout
                    socket.outputStream.write(intent)
                    block(socket)
                }
            } catch (e: IOException) {
                throw SyncFailure.Interrupted().initCause(e)
            }
        }
    }

    private fun applyReceived(peerId: String, bundle: SyncBundle) {
        ApplySyncWorker.start(context, bundle)
        syncPreferences.markSynced(peerId, System.currentTimeMillis())
    }

    private fun findPaired(id: String): PairedDevice? = syncPreferences.paired().firstOrNull { it.id == id }

    private fun protocol() = SyncProtocol(syncPreferences.ownId(), syncPreferences.deviceName.get())

    private companion object {
        const val INTENT_PAIR = 'P'.code
        const val INTENT_SYNC = 'S'.code
        const val CONNECT_TIMEOUT_MS = 5_000
        const val SYNC_TIMEOUT_MS = 60_000

        /** Long enough for someone to compare the codes and tap on both devices. */
        const val PAIRING_TIMEOUT_MS = 120_000
    }
}
