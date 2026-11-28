package app.map123

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.map123.feature.map.Bounds
import app.map123.feature.map.DownloadRequest
import app.map123.feature.map.MapSource
import app.map123.feature.map.SourceKind
import app.map123.feature.map.TileDownloader
import app.map123.feature.map.TileMath
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID

/** Why a typed URL cannot work, or null when it looks usable. */
@StringRes
internal fun onlineUrlProblem(kind: SourceKind, url: String): Int? {
    val u = url.trim()
    if (!u.startsWith("http://", true) && !u.startsWith("https://", true)) return R.string.url_bad_scheme
    val l = u.lowercase(Locale.ROOT)
    return when (kind) {
        SourceKind.XYZ -> if ("{z}" in l && "{x}" in l && ("{y}" in l || "{-y}" in l)) null else R.string.url_missing_xyz
        SourceKind.WMS -> if (Regex("[?&]layers=[^&]+").containsMatchIn(l)) null else R.string.url_missing_layers
        SourceKind.WMTS -> if ("{tilematrix}" in l && "{tilerow}" in l && "{tilecol}" in l) null else R.string.url_missing_wmts
        else -> null
    }
}

@Composable
fun OnlineSourceDialog(onAdd: (MapSource, Boolean) -> Unit, onDismiss: () -> Unit) {
    var kind by remember { mutableStateOf(SourceKind.XYZ) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var attribution by remember { mutableStateOf("") }
    var maxZoom by remember { mutableIntStateOf(19) }
    var asOverlay by remember { mutableStateOf(false) }
    val problem = if (url.isBlank()) null else onlineUrlProblem(kind, url)
    val ok = name.isNotBlank() && url.isNotBlank() && problem == null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.online_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(SourceKind.XYZ, SourceKind.WMS, SourceKind.WMTS).forEach { k ->
                        FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.name) }, modifier = Modifier.testTag("kind_${k.name}"))
                    }
                }
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.online_name)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("online_name"))
                OutlinedTextField(
                    url, { url = it.trim() },
                    label = { Text(stringResource(R.string.online_url)) },
                    isError = problem != null,
                    supportingText = {
                        Text(
                            stringResource(
                                problem ?: when (kind) {
                                    SourceKind.WMS -> R.string.online_hint_wms
                                    SourceKind.WMTS -> R.string.online_hint_wmts
                                    else -> R.string.online_hint_xyz
                                },
                            ),
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth().testTag("online_url"),
                )
                OutlinedTextField(attribution, { attribution = it }, label = { Text(stringResource(R.string.online_attribution)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                Stepper(stringResource(R.string.online_max_zoom), maxZoom, 1..22) { maxZoom = it }
                Row(Modifier.fillMaxWidth().clickable { asOverlay = !asOverlay }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(asOverlay, onCheckedChange = null, modifier = Modifier.padding(end = 8.dp))
                    Text(stringResource(R.string.online_as_overlay), style = MaterialTheme.typography.bodyMedium)
                }
                Text(stringResource(R.string.online_license), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(
                enabled = ok,
                onClick = {
                    onAdd(MapSource(UUID.randomUUID().toString(), name.trim(), kind, url.trim(), attribution.trim(), maxZoom = maxZoom), asOverlay)
                },
                modifier = Modifier.testTag("online_add"),
            ) { Text(stringResource(R.string.action_add)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun ImportTargetDialog(fileName: String, onPick: (asOverlay: Boolean) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.import_title, fileName)) },
        text = {
            Column {
                TextButton(onClick = { onPick(false) }, Modifier.fillMaxWidth().testTag("import_basemap")) { Text(stringResource(R.string.import_as_basemap)) }
                TextButton(onClick = { onPick(true) }, Modifier.fillMaxWidth().testTag("import_overlay")) { Text(stringResource(R.string.import_as_overlay)) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.ROOT, "%.1f GB", bytes / 1e9)
    bytes >= 1_000_000 -> String.format(Locale.ROOT, "%.0f MB", bytes / 1e6)
    else -> String.format(Locale.ROOT, "%.0f KB", bytes / 1e3)
}

@Composable
fun DownloadAreaDialog(source: MapSource, area: Bounds, currentZoom: Int, onStart: (DownloadRequest) -> Unit, onDismiss: () -> Unit) {
    val top = source.maxZoom.coerceAtMost(19)
    var minZoom by remember { mutableIntStateOf(currentZoom.coerceIn(source.minZoom, top)) }
    var maxZoom by remember { mutableIntStateOf((currentZoom + 3).coerceIn(minZoom, top)) }
    var name by remember { mutableStateOf(source.name) }
    val count = TileMath.count(TileMath.ranges(area, minZoom, maxZoom))
    val tooMany = count > TileDownloader.MAX_TILES
    val n = NumberFormat.getIntegerInstance()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.download_title, source.name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.download_area_note), style = MaterialTheme.typography.bodyMedium)
                Stepper(stringResource(R.string.download_min_zoom), minZoom, source.minZoom..maxZoom) { minZoom = it }
                Stepper(stringResource(R.string.download_max_zoom), maxZoom, minZoom..top) { maxZoom = it }
                Text(
                    if (tooMany) stringResource(R.string.download_too_many, n.format(TileDownloader.MAX_TILES))
                    else stringResource(R.string.download_estimate, n.format(count), formatBytes(count * TileDownloader.AVG_TILE_BYTES)),
                    color = if (tooMany) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("download_estimate"),
                )
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.download_name)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.online_license), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !tooMany && name.isNotBlank(),
                onClick = { onStart(DownloadRequest(source, area, minZoom, maxZoom, name.trim())) },
                modifier = Modifier.testTag("download_start"),
            ) { Text(stringResource(R.string.action_start_download)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun Stepper(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        IconButton(onClick = { onChange(value - 1) }, enabled = value > range.first, modifier = Modifier.testTag("$label-")) {
            Icon(Icons.Outlined.Remove, "−")
        }
        Text("$value", style = MaterialTheme.typography.titleMedium)
        IconButton(onClick = { onChange(value + 1) }, enabled = value < range.last, modifier = Modifier.testTag("$label+")) {
            Icon(Icons.Outlined.Add, "+")
        }
    }
}
