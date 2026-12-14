package mihon.feature.sync

import android.os.Build
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import java.util.UUID

/** This device's identity and pairings. App-state keys, so pairing secrets never go into a backup. */
@Inject
@SingleIn(AppScope::class)
class SyncPreferences(preferenceStore: PreferenceStore) {

    private val deviceId: Preference<String> = preferenceStore.getString(Preference.appStateKey("sync_device_id"), "")

    val deviceName: Preference<String> = preferenceStore.getString(
        Preference.appStateKey("sync_device_name"),
        Build.MODEL,
    )

    val pairedDevices: Preference<String> = preferenceStore.getString(
        Preference.appStateKey("sync_paired_devices"),
        "",
    )

    /** A random ID made on first use. */
    fun ownId(): String {
        val stored = deviceId.get()
        if (stored.isNotEmpty()) return stored
        val created = UUID.randomUUID().toString()
        deviceId.set(created)
        return created
    }

    fun paired(): List<PairedDevice> = decodePairedDevices(pairedDevices.get())

    /** Adds [device], replacing an earlier pairing with the same device. */
    fun savePaired(device: PairedDevice) {
        val others = paired().filterNot { it.id == device.id }
        pairedDevices.set(encodePairedDevices(others + device))
    }

    fun removePaired(id: String) {
        pairedDevices.set(encodePairedDevices(paired().filterNot { it.id == id }))
    }

    fun markSynced(id: String, at: Long) {
        val updated = paired().map { if (it.id == id) it.copy(lastSyncedAt = at) else it }
        pairedDevices.set(encodePairedDevices(updated))
    }
}

private val json = Json { ignoreUnknownKeys = true }
private val pairedListSerializer = ListSerializer(PairedDevice.serializer())

internal fun encodePairedDevices(devices: List<PairedDevice>): String {
    return json.encodeToString(pairedListSerializer, devices)
}

internal fun decodePairedDevices(raw: String): List<PairedDevice> {
    if (raw.isBlank()) return emptyList()
    return runCatching { json.decodeFromString(pairedListSerializer, raw) }.getOrDefault(emptyList())
}
