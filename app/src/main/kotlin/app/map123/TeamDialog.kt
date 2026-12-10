package app.map123

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.util.Locale

/** What the team dialog shows about one member. */
data class TeamRow(val name: String, val detail: String)

/** Offline team (R3): join with a name and a team code, see members, connect by address, send a layer. */
@Composable
fun TeamDialog(
    joined: Boolean,
    initialName: String,
    initialCode: String,
    members: List<TeamRow>,
    /** "address:port" of this phone while joined. */
    addresses: List<String>,
    layers: List<Pair<String, String>>,
    onJoin: (name: String, code: String) -> Unit,
    onLeave: () -> Unit,
    onConnect: (String) -> Unit,
    onSendLayer: (uuid: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var code by rememberSaveable { mutableStateOf(initialCode) }
    var address by rememberSaveable { mutableStateOf("") }
    var pickLayer by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.team_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.team_hint), style = MaterialTheme.typography.bodySmall)
                if (!joined) {
                    OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth().testTag("team_name"), label = { Text(stringResource(R.string.team_name)) }, singleLine = true)
                    OutlinedTextField(code, { code = it.take(40) }, Modifier.fillMaxWidth().testTag("team_code"), label = { Text(stringResource(R.string.team_code)) }, singleLine = true)
                    Button({ onJoin(name, code) }, enabled = name.isNotBlank() && code.isNotBlank(), modifier = Modifier.testTag("team_join")) { Text(stringResource(R.string.team_join)) }
                } else {
                    Text(stringResource(R.string.team_joined_as, name, code), style = MaterialTheme.typography.bodyMedium)
                    addresses.forEach { Text(stringResource(R.string.team_my_address, it), style = MaterialTheme.typography.bodySmall) }
                    HorizontalDivider()
                    Text(stringResource(R.string.team_members, members.size), style = MaterialTheme.typography.titleSmall)
                    if (members.isEmpty()) Text(stringResource(R.string.team_searching), style = MaterialTheme.typography.bodySmall)
                    members.forEach { m ->
                        Column(Modifier.testTag("team_member")) {
                            Text(m.name, style = MaterialTheme.typography.bodyLarge)
                            Text(m.detail, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        OutlinedTextField(
                            address, { address = it.trim() }, Modifier.weight(1f).testTag("team_address"), label = { Text(stringResource(R.string.team_connect_address)) },
                            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        )
                        TextButton({ onConnect(address) }, enabled = address.contains(':')) { Text(stringResource(R.string.ntrip_connect)) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ pickLayer = true }, enabled = members.isNotEmpty() && layers.isNotEmpty(), modifier = Modifier.testTag("team_send")) {
                            Text(stringResource(R.string.team_send_layer))
                        }
                        OutlinedButton(onLeave, Modifier.testTag("team_leave")) { Text(stringResource(R.string.team_leave)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
    if (pickLayer) {
        AlertDialog(
            onDismissRequest = { pickLayer = false },
            title = { Text(stringResource(R.string.team_send_layer)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    layers.forEach { (uuid, layerName) ->
                        Text(layerName, Modifier.fillMaxWidth().clickable { pickLayer = false; onSendLayer(uuid) }.padding(vertical = 12.dp))
                    }
                }
            },
            confirmButton = { TextButton({ pickLayer = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** "RTK_FIX ±0.012 m · 12 s ago · 35 m away" for a member. */
internal fun teamDetail(m: TeamMember, now: Long, myLat: Double?, myLon: Double?, noPosition: String): String {
    if (m.lat == null || m.lon == null) return noPosition
    val parts = mutableListOf(m.fix.replace('_', ' '))
    m.accuracyH?.let { parts += String.format(Locale.ROOT, "±%.2f m", it) }
    parts += "${((now - m.seenAt) / 1000).coerceAtLeast(0)} s"
    if (myLat != null && myLon != null) {
        val d = app.map123.core.geo.Geodesy.distance(app.map123.core.model.LatLon(myLat, myLon), app.map123.core.model.LatLon(m.lat, m.lon))
        parts += if (d < 1000) String.format(Locale.ROOT, "%.0f m", d) else String.format(Locale.ROOT, "%.2f km", d / 1000)
    }
    return parts.joinToString(" · ")
}
