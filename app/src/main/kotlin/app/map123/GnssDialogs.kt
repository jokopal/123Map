package app.map123

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.map123.gnss.ntrip.NtripConfig
import app.map123.gnss.ntrip.NtripVersion
import app.map123.gnss.ntrip.SourcetableEntry
import app.map123.gnss.transport.PairedDevice
import app.map123.gnss.transport.USB_BAUD_RATES
import app.map123.gnss.transport.UsbReceiver
import app.map123.gnss.transport.parseHostPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun BluetoothPickerDialog(
    devices: List<PairedDevice>,
    selected: String?,
    onPick: (PairedDevice) -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.bt_pick_title)) },
        text = {
            if (devices.isEmpty()) {
                Text(stringResource(R.string.bt_none_paired))
            } else {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    devices.forEach { d ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(d) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = d.address == selected, onClick = null)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(d.name, style = MaterialTheme.typography.bodyLarge)
                                Text(d.address, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.bt_open_settings)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun UsbReceiverDialog(
    receivers: List<UsbReceiver>,
    selected: UsbReceiver?,
    baud: Int,
    onPick: (UsbReceiver, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var chosen by remember { mutableStateOf(receivers.firstOrNull { it.key == selected?.key } ?: receivers.singleOrNull()) }
    var rate by remember { mutableStateOf(baud) }
    var rateMenu by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.usb_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (receivers.isEmpty()) Text(stringResource(R.string.usb_none))
                receivers.forEach { r ->
                    Row(
                        Modifier.fillMaxWidth().clickable { chosen = r }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = chosen?.key == r.key, onClick = null)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(r.label, style = MaterialTheme.typography.bodyLarge)
                            Text(r.key, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Box {
                    TextButton(onClick = { rateMenu = true }, modifier = Modifier.testTag("usb_baud")) {
                        Text(stringResource(R.string.usb_baud, rate))
                    }
                    DropdownMenu(expanded = rateMenu, onDismissRequest = { rateMenu = false }) {
                        USB_BAUD_RATES.forEach { b ->
                            DropdownMenuItem(text = { Text(b.toString()) }, onClick = { rate = b; rateMenu = false })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = chosen != null, onClick = { chosen?.let { onPick(it, rate) } }) { Text(stringResource(R.string.ntrip_connect)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun TcpReceiverDialog(initial: String?, onConnect: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial ?: "192.168.4.1:8080") }
    val valid = parseHostPort(text) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tcp_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.tcp_hint), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth().testTag("tcp_host_port"),
                    label = { Text(stringResource(R.string.tcp_host_port)) }, singleLine = true, isError = !valid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { onConnect(text.trim()) }) { Text(stringResource(R.string.ntrip_connect)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Port 1..65535, non-blank host and mountpoint; null otherwise. */
internal fun ntripConfigOrNull(host: String, port: String, mount: String, user: String, pass: String, version: NtripVersion): NtripConfig? {
    val p = port.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
    if (host.isBlank() || mount.isBlank()) return null
    return NtripConfig(host.trim(), p, mount.trim(), user.trim(), pass, version)
}

@Composable
fun NtripDialog(
    initial: NtripConfig?,
    connected: Boolean,
    onConnect: (NtripConfig) -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
    fetchMountpoints: suspend (NtripConfig) -> List<SourcetableEntry>,
) {
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var port by remember { mutableStateOf((initial?.port ?: 2101).toString()) }
    var mount by remember { mutableStateOf(initial?.mountpoint ?: "") }
    var user by remember { mutableStateOf(initial?.username ?: "") }
    var pass by remember { mutableStateOf(initial?.password ?: "") }
    var version by remember { mutableStateOf(initial?.version ?: NtripVersion.V2) }
    var mounts by remember { mutableStateOf<List<SourcetableEntry>>(emptyList()) }
    var mountMenu by remember { mutableStateOf(false) }
    var listError by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val config = ntripConfigOrNull(host, port, mount, user, pass, version)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ntrip_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(host, { host = it }, Modifier.fillMaxWidth().testTag("ntrip_host"),
                    label = { Text(stringResource(R.string.ntrip_host)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, Modifier.fillMaxWidth().testTag("ntrip_port"),
                    label = { Text(stringResource(R.string.ntrip_port)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Box {
                    OutlinedTextField(mount, { mount = it }, Modifier.fillMaxWidth().testTag("ntrip_mount"),
                        label = { Text(stringResource(R.string.ntrip_mountpoint)) }, singleLine = true)
                    DropdownMenu(expanded = mountMenu, onDismissRequest = { mountMenu = false }) {
                        mounts.forEach { m ->
                            DropdownMenuItem(
                                text = { Text("${m.mountpoint}  ·  ${m.identifier}  ·  ${m.format}") },
                                onClick = { mount = m.mountpoint; mountMenu = false },
                            )
                        }
                    }
                }
                TextButton(
                    enabled = !loading && host.isNotBlank() && port.toIntOrNull() != null,
                    onClick = {
                        loading = true
                        listError = false
                        scope.launch {
                            try {
                                // Sourcetable needs no mountpoint; a placeholder keeps the config valid.
                                mounts = fetchMountpoints(NtripConfig(host.trim(), port.toInt(), "-", user.trim(), pass, version))
                                mountMenu = mounts.isNotEmpty()
                                listError = mounts.isEmpty()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                listError = true
                            } finally {
                                loading = false
                            }
                        }
                    },
                ) { Text(stringResource(if (loading) R.string.ntrip_loading else R.string.ntrip_fetch_mounts)) }
                if (listError) Text(stringResource(R.string.ntrip_fetch_failed), color = MaterialTheme.colorScheme.error)
                OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth().testTag("ntrip_user"),
                    label = { Text(stringResource(R.string.ntrip_username)) }, singleLine = true)
                OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth().testTag("ntrip_pass"),
                    label = { Text(stringResource(R.string.ntrip_password)) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NtripVersion.entries.forEach { v ->
                        Row(Modifier.clickable { version = v }.padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = version == v, onClick = null)
                            Text(stringResource(if (v == NtripVersion.V2) R.string.ntrip_v2 else R.string.ntrip_v1), Modifier.padding(start = 6.dp))
                        }
                    }
                }
                if (connected) {
                    TextButton(onClick = onDisconnect) { Text(stringResource(R.string.ntrip_disconnect)) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = config != null, onClick = { config?.let(onConnect) }) {
                Text(stringResource(R.string.ntrip_connect))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
