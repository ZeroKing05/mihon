package mihon.feature.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.core.content.getSystemService
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.net.InetAddress
import kotlin.coroutines.resume

/** Another device with the sync screen open on this network. */
data class FoundDevice(val id: String, val name: String, val host: InetAddress, val port: Int)

/** Advertises this device and finds others on the local network with Android's network service discovery. */
class DeviceDiscovery(context: Context) {

    private val nsdManager: NsdManager = context.getSystemService()!!

    /** Advertises until the returned handle is closed. The service name is the device ID; the name rides along. */
    fun advertise(deviceId: String, deviceName: String, port: Int): AutoCloseable {
        val info = NsdServiceInfo().apply {
            serviceName = deviceId
            serviceType = SERVICE_TYPE
            this.port = port
            setAttribute(NAME_ATTRIBUTE, deviceName)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                logcat(LogPriority.ERROR) { "Sync advertising failed: $errorCode" }
            }
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        return AutoCloseable { runCatching { nsdManager.unregisterService(listener) } }
    }

    /** The devices currently visible, other than [ownId]. */
    fun discover(ownId: String): Flow<List<FoundDevice>> = callbackFlow {
        val found = linkedMapOf<String, FoundDevice>()
        val toResolve = Channel<NsdServiceInfo>(Channel.UNLIMITED)

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                logcat(LogPriority.ERROR) { "Sync discovery failed: $errorCode" }
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceName != ownId) toResolve.trySend(serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                launch {
                    found.remove(serviceInfo.serviceName)
                    send(found.values.toList())
                }
            }
        }

        // Older Android versions resolve one service at a time
        launch {
            for (info in toResolve) {
                val device = resolve(info) ?: continue
                found[device.id] = device
                send(found.values.toList())
            }
        }

        send(emptyList())
        nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose {
            toResolve.close()
            runCatching { nsdManager.stopServiceDiscovery(listener) }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolve(info: NsdServiceInfo): FoundDevice? = suspendCancellableCoroutine { continuation ->
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                continuation.resume(null)
            }

            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                val name = serviceInfo.attributes[NAME_ATTRIBUTE]?.decodeToString() ?: serviceInfo.serviceName
                val device = FoundDevice(serviceInfo.serviceName, name, serviceInfo.host, serviceInfo.port)
                continuation.resume(device)
            }
        }
        nsdManager.resolveService(info, listener)
    }

    private companion object {
        const val SERVICE_TYPE = "_mihonrsync._tcp"
        const val NAME_ATTRIBUTE = "name"
    }
}
