package mihon.feature.sync

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.more.settings.widget.PreferenceGroupHeader
import eu.kanade.presentation.more.settings.widget.SwitchPreferenceWidget
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.presentation.util.Screen
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Sync
import tachiyomi.presentation.core.components.material.Scaffold

class DeviceSyncScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val viewModel = metroViewModel<DeviceSyncViewModel>()
        val state by viewModel.state.collectAsState()
        val snackbarHostState = remember { SnackbarHostState() }

        LaunchedEffect(viewModel) {
            viewModel.events.collect { snackbarHostState.showSnackbar(it) }
        }

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(title = TITLE, navigateUp = navigator::pop, scrollBehavior = scrollBehavior)
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { paddingValues ->
            LazyColumn(contentPadding = paddingValues) {
                item { PreferenceGroupHeader("This device") }
                item {
                    SwitchPreferenceWidget(
                        title = "Visible to other devices",
                        subtitle = "${state.ownName} · while this screen is open",
                        checked = state.visible,
                        onCheckedChanged = viewModel::setVisible,
                    )
                }

                item { PreferenceGroupHeader("Paired devices") }
                if (state.paired.isEmpty()) {
                    item { TextPreferenceWidget(subtitle = "None yet. Pair a device below.") }
                }
                items(state.paired, key = { "paired-${it.device.id}" }) { row ->
                    PairedDeviceItem(
                        row = row,
                        isBusy = state.busyWith == row.device.name,
                        onSync = { row.found?.let(viewModel::sync) },
                        onRemove = { viewModel.showDialog(DeviceSyncDialog.Remove(row.device)) },
                    )
                }

                item { PreferenceGroupHeader("Pair a new device") }
                if (state.unpaired.isEmpty()) {
                    item {
                        TextPreferenceWidget(
                            subtitle = "Open this screen on the other device. Both need to be on the same Wi-Fi.",
                        )
                    }
                }
                items(state.unpaired, key = { "found-${it.id}" }) { device ->
                    TextPreferenceWidget(
                        title = device.name,
                        subtitle = if (state.busyWith == device.name) "Pairing…" else "Tap to pair",
                        onPreferenceClick = { viewModel.pair(device) },
                    )
                }
            }
        }

        when (val dialog = state.dialog) {
            is DeviceSyncDialog.ConfirmCode -> ConfirmCodeDialog(
                code = dialog.code,
                onAnswer = viewModel::answerCode,
                onDismiss = viewModel::dismissDialog,
            )
            is DeviceSyncDialog.Remove -> AlertDialog(
                onDismissRequest = viewModel::dismissDialog,
                title = { Text("Remove ${dialog.device.name}?") },
                text = { Text("You'll need to pair again to sync with it.") },
                confirmButton = {
                    TextButton(onClick = { viewModel.remove(dialog.device) }) { Text("Remove") }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissDialog) { Text("Cancel") }
                },
            )
            null -> {}
        }
    }

    private companion object {
        const val TITLE = "Sync with another device"
    }
}

@Composable
private fun PairedDeviceItem(row: PairedRow, isBusy: Boolean, onSync: () -> Unit, onRemove: () -> Unit) {
    val lastSynced = row.device.lastSyncedAt
        ?.let { "Last synced ${DateUtils.getRelativeTimeSpanString(it)}" }
        ?: "Never synced"
    val subtitle = when {
        isBusy -> "Syncing with ${row.device.name}…"
        row.found == null -> "$lastSynced · Not found on this network"
        else -> lastSynced
    }
    TextPreferenceWidget(
        title = row.device.name,
        subtitle = subtitle,
        widget = {
            Row {
                if (isBusy) {
                    CircularProgressIndicator()
                } else {
                    IconButton(onClick = onSync, enabled = row.found != null) {
                        Icon(MaterialSymbols.Rounded.Sync, contentDescription = "Sync now")
                    }
                }
                IconButton(onClick = onRemove) {
                    Icon(
                        MaterialSymbols.Rounded.Delete,
                        contentDescription = "Remove",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    )
}

@Composable
private fun ConfirmCodeDialog(code: String, onAnswer: (Boolean) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pair devices?") },
        text = {
            Text(
                "Check the other device shows the same code, then tap Pair on both.\n\n" +
                    code.chunked(3).joinToString(" "),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        confirmButton = {
            TextButton(onClick = { onAnswer(true) }) { Text("Pair") }
        },
        dismissButton = {
            TextButton(onClick = { onAnswer(false) }) { Text("Codes don't match") }
        },
    )
}
