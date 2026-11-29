package app.map123

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.map123.core.designsystem.HairlineBorder
import app.map123.core.io.ExportFormat
import app.map123.core.io.ExportOptions
import app.map123.core.model.AttributeField
import app.map123.core.model.AttributeType
import app.map123.core.model.FixQuality
import app.map123.core.model.GeometryType
import app.map123.core.model.Layer
import app.map123.core.storage.ProjectSummary
import app.map123.feature.collect.CollectSettings
import app.map123.feature.collect.CollectState
import app.map123.feature.collect.NewField
import app.map123.feature.collect.NewLayer
import java.text.DateFormat
import java.util.Date

/** Layer colours: distinct on maps, and none of them is the GNSS fix code by itself. */
internal val LAYER_COLORS = listOf(
    0xFFE53935, 0xFFFB8C00, 0xFFFDD835, 0xFF43A047, 0xFF00897B, 0xFF1E88E5, 0xFF8E24AA, 0xFF37474F,
).map { it.toInt() }

internal fun fillOf(color: Int): Int = (color and 0x00FFFFFF) or 0x40000000

// ---- projects ----

@Composable
fun ProjectsScreen(
    projects: List<ProjectSummary>,
    openUuid: String?,
    onOpen: (String) -> Unit,
    onCreate: (name: String, withLayers: Boolean) -> Unit,
    onRename: (String) -> Unit,
    onDelete: (String) -> Unit,
    onClose: () -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<ProjectSummary?>(null) }
    var deleting by remember { mutableStateOf<ProjectSummary?>(null) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("projects_screen"), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                FormBar(stringResource(R.string.projects_title), onClose)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                    if (projects.isEmpty()) {
                        Text(stringResource(R.string.projects_empty), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                    projects.forEach { p ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpen(p.uuid) }.padding(start = 4.dp, end = 4.dp).testTag("project_${p.name}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(p.uuid == openUuid, onClick = null, modifier = Modifier.padding(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(p.updatedAt)), style = MaterialTheme.typography.bodySmall)
                            }
                            if (p.uuid == openUuid) {
                                IconButton(onClick = { renaming = p }) { Icon(Icons.Outlined.Edit, stringResource(R.string.action_rename)) }
                            }
                            IconButton(onClick = { deleting = p }) { Icon(Icons.Outlined.Delete, stringResource(R.string.action_remove)) }
                        }
                    }
                }
                HorizontalDivider()
                OutlinedButton(onClick = { creating = true }, Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).testTag("project_new")) {
                    Icon(Icons.Outlined.Add, null)
                    Text(stringResource(R.string.project_new), Modifier.padding(start = 8.dp))
                }
            }
        }
    }
    if (creating) NewProjectDialog(onCreate = { n, l -> creating = false; onCreate(n, l) }, onDismiss = { creating = false })
    renaming?.let { p -> NameDialog(stringResource(R.string.action_rename), p.name, onOk = { renaming = null; onRename(it) }, onDismiss = { renaming = null }) }
    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.project_delete_confirm, p.name)) },
            text = { Text(stringResource(R.string.project_delete_note)) },
            confirmButton = {
                TextButton(onClick = { deleting = null; onDelete(p.uuid) }, modifier = Modifier.testTag("project_delete_ok")) { Text(stringResource(R.string.action_remove)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun NewProjectDialog(onCreate: (String, Boolean) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var withLayers by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.project_new)) },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.form_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("project_name"))
                CheckRow(stringResource(R.string.project_default_layers), withLayers) { withLayers = it }
            }
        },
        confirmButton = { TextButton(onClick = { onCreate(name.trim(), withLayers) }, enabled = name.isNotBlank(), modifier = Modifier.testTag("project_create")) { Text(stringResource(R.string.action_create)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun NameDialog(title: String, initial: String, onOk: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.form_name)) }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onOk(name.trim()) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
internal fun CheckRow(text: String, checked: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    Row(modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

// ---- data layers ----

/** Project layers inside the layer panel, topmost first, under their group names. */
@Composable
fun DataLayersSection(
    state: CollectState, onVisible: (Layer, Boolean) -> Unit, onEdit: (Layer) -> Unit, onAdd: () -> Unit,
    onMove: (Layer, up: Boolean) -> Unit = { _, _ -> }, onZoom: (Layer) -> Unit = {},
) {
    if (state.projectUuid == null) return
    Column(Modifier.testTag("data_layers")) {
        Text(
            stringResource(R.string.layers_data), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        val top = state.layers.asReversed()
        top.forEachIndexed { i, l ->
            if (l.group.isNotEmpty() && l.group != top.getOrNull(i - 1)?.group) {
                Text(l.group, Modifier.padding(start = 16.dp, top = 8.dp), style = MaterialTheme.typography.labelLarge)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(l.visible, { onVisible(l, it) }, Modifier.testTag("layer_visible_${l.name}"))
                Box(Modifier.size(14.dp).background(Color(l.color), CircleShape).border(HairlineBorder, CircleShape))
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(l.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        geometryName(l.geometryType) + " · " + stringResource(R.string.layer_feature_count, state.features[l.meta.uuid].orEmpty().size),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton({ onZoom(l) }, Modifier.size(40.dp).testTag("layer_zoom_${l.name}"), enabled = state.features[l.meta.uuid].orEmpty().isNotEmpty()) {
                    Icon(Icons.Outlined.ZoomOutMap, stringResource(R.string.layer_zoom))
                }
                IconButton({ onMove(l, true) }, Modifier.size(40.dp).testTag("layer_up_${l.name}"), enabled = i > 0) { Icon(Icons.Outlined.ArrowUpward, stringResource(R.string.layer_up)) }
                IconButton({ onMove(l, false) }, Modifier.size(40.dp).testTag("layer_down_${l.name}"), enabled = i < top.lastIndex) { Icon(Icons.Outlined.ArrowDownward, stringResource(R.string.layer_down)) }
                IconButton(onClick = { onEdit(l) }, Modifier.testTag("layer_edit_${l.name}")) { Icon(Icons.Outlined.Edit, stringResource(R.string.layer_edit)) }
            }
        }
        OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("layer_add")) {
            Icon(Icons.Outlined.Add, null)
            Text(stringResource(R.string.layer_new), Modifier.padding(start = 8.dp))
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
    }
}

/** Creates a layer ([layer] null) or edits one: name, colour, and new attribute fields. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LayerEditor(
    layer: Layer?,
    fields: List<AttributeField>,
    onCreate: (NewLayer) -> Unit,
    onUpdate: (Layer, List<NewField>) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    /** Lets the user pick an image; the callback gets a stored symbol. */
    onPickSymbol: ((ByteArray) -> Unit) -> Unit = {},
) {
    var name by remember { mutableStateOf(layer?.name ?: "") }
    var type by remember { mutableStateOf(layer?.geometryType ?: GeometryType.POINT) }
    var color by remember { mutableStateOf(layer?.color ?: LAYER_COLORS.first()) }
    var look by remember { mutableStateOf(layer) }
    val added = remember { mutableStateListOf<NewField>() }
    var addingField by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (layer == null) R.string.layer_new else R.string.layer_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.form_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("layer_name"))
                if (layer == null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GeometryType.entries.forEach { t ->
                            FilterChip(type == t, { type = t }, { Text(geometryName(t)) }, Modifier.testTag("layer_type_${t.name}"))
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    // A colour set elsewhere stays selectable.
                    (LAYER_COLORS + color).distinct().forEach { c ->
                        Box(
                            Modifier.size(40.dp).padding(4.dp).background(Color(c), CircleShape).border(HairlineBorder, CircleShape).clickable { color = c },
                            contentAlignment = Alignment.Center,
                        ) { if (c == color) Icon(Icons.Outlined.Check, null, tint = Color.White) }
                    }
                }
                look?.let { l -> LayerLook(l, fields, onPickSymbol) { look = it } }
                Text(stringResource(R.string.layer_fields), style = MaterialTheme.typography.labelLarge)
                (fields.map { it.name to it.type } + added.map { it.name to it.type }).forEach { (n, t) ->
                    Text("• $n · ${attributeTypeName(t)}", style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(onClick = { addingField = true }, modifier = Modifier.testTag("field_add")) { Text(stringResource(R.string.field_new)) }
                if (layer != null) {
                    TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.layer_delete), color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (layer == null) onCreate(NewLayer(name.trim(), type, color, added.toList()))
                    else onUpdate((look ?: layer).let { it.copy(name = name.trim(), color = color, fillColor = (color and 0x00FFFFFF) or (it.fillColor and 0xFF000000.toInt())) }, added.toList())
                },
                enabled = name.isNotBlank(), modifier = Modifier.testTag("layer_save"),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
    if (addingField) FieldDialog(onAdd = { added += it; addingField = false }, onDismiss = { addingField = false })
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.layer_delete)) },
            text = { Text(stringResource(R.string.layer_delete_note)) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text(stringResource(R.string.action_remove)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun attributeTypeName(t: AttributeType): String = stringResource(
    when (t) {
        AttributeType.TEXT -> R.string.field_text
        AttributeType.NUMERIC -> R.string.field_number
        AttributeType.OPTIONS -> R.string.field_options
        AttributeType.CHECKLIST -> R.string.field_checklist
        AttributeType.PHOTO -> R.string.field_photo
        AttributeType.AUDIO -> R.string.field_audio
        AttributeType.VIDEO -> R.string.field_video
    },
)

/** Options are typed separated by commas or new lines. */
internal fun parseChoices(text: String): List<String> = text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FieldDialog(onAdd: (NewField) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(AttributeType.TEXT) }
    var choices by remember { mutableStateOf("") }
    val needsChoices = type == AttributeType.OPTIONS || type == AttributeType.CHECKLIST
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.field_new)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.form_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("field_name"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AttributeType.entries.forEach { t -> FilterChip(type == t, { type = t }, { Text(attributeTypeName(t)) }, Modifier.testTag("field_type_${t.name}")) }
                }
                if (needsChoices) {
                    OutlinedTextField(choices, { choices = it }, label = { Text(stringResource(R.string.field_choices)) }, modifier = Modifier.fillMaxWidth().testTag("field_choices"))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onAdd(NewField(name.trim(), type, if (needsChoices) parseChoices(choices) else emptyList())) },
                enabled = name.isNotBlank() && (!needsChoices || parseChoices(choices).isNotEmpty()), modifier = Modifier.testTag("field_ok"),
            ) { Text(stringResource(R.string.action_add)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

// ---- collection settings ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CollectSettingsDialog(settings: CollectSettings, onSave: (CollectSettings) -> Unit, onDismiss: () -> Unit) {
    var antenna by remember { mutableStateOf(settings.antennaHeight.toString()) }
    var minFix by remember { mutableStateOf(settings.minFix) }
    var epochs by remember { mutableStateOf(settings.averageEpochs.toString()) }
    var distance by remember { mutableStateOf(settings.streamDistanceM?.toString() ?: "") }
    var interval by remember { mutableStateOf(settings.streamIntervalMs?.let { (it / 1000.0).toString() } ?: "") }
    val parsed = parseSettings(antenna, minFix, epochs, distance, interval)
    @Composable
    fun number(label: Int, value: String, tag: String, onChange: (String) -> Unit) = OutlinedTextField(
        value, onChange, label = { Text(stringResource(label)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().testTag(tag),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.collect_settings)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                number(R.string.set_antenna, antenna, "set_antenna") { antenna = it }
                Text(stringResource(R.string.set_min_fix), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        FixQuality.SINGLE to R.string.fix_name_single, FixQuality.DGPS to R.string.fix_name_dgps,
                        FixQuality.RTK_FLOAT to R.string.fix_name_rtk_float, FixQuality.RTK_FIX to R.string.fix_name_rtk_fix,
                    ).forEach { (q, label) -> FilterChip(minFix == q, { minFix = q }, { Text(stringResource(label)) }, Modifier.testTag("set_fix_${q.name}")) }
                }
                number(R.string.set_epochs, epochs, "set_epochs") { epochs = it }
                Text(stringResource(R.string.set_stream_note), style = MaterialTheme.typography.bodySmall)
                number(R.string.set_distance, distance, "set_distance") { distance = it }
                number(R.string.set_interval, interval, "set_interval") { interval = it }
            }
        },
        confirmButton = { TextButton(onClick = { parsed?.let(onSave) }, enabled = parsed != null, modifier = Modifier.testTag("set_save")) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Null when something typed makes no sense; blank distance or interval means "not used", but one of them is needed. */
internal fun parseSettings(antenna: String, minFix: FixQuality, epochs: String, distance: String, interval: String): CollectSettings? {
    fun num(s: String) = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
    val a = num(antenna)?.takeIf { it <= 100 } ?: return null
    val e = epochs.trim().toIntOrNull()?.takeIf { it in 1..CollectSettings.MAX_EPOCHS } ?: return null
    if (distance.isNotBlank() && (num(distance) ?: 0.0) <= 0.0) return null
    if (interval.isNotBlank() && (num(interval) ?: 0.0) <= 0.0) return null
    if (distance.isBlank() && interval.isBlank()) return null
    return CollectSettings(
        a, minFix, e, distance.takeIf { it.isNotBlank() }?.let { num(it) }, interval.takeIf { it.isNotBlank() }?.let { num(it)!!.times(1000).toLong() },
    )
}

// ---- export ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportDialog(layers: List<Layer>, hasTracks: Boolean, onExport: (ExportFormat, ExportOptions, toFolder: Boolean) -> Unit, onDismiss: () -> Unit) {
    var format by remember { mutableStateOf(ExportFormat.KMZ) }
    val chosen = remember { mutableStateListOf<String>().apply { addAll(layers.map { it.meta.uuid }) } }
    var tracks by remember { mutableStateOf(hasTracks) }
    var media by remember { mutableStateOf(true) }
    val ok = chosen.isNotEmpty() || tracks
    fun go(folder: Boolean) = onExport(format, ExportOptions(chosen.toSet(), tracks, media), folder)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.export_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportFormat.entries.forEach { f -> FilterChip(format == f, { format = f }, { Text(formatName(f)) }, Modifier.testTag("export_${f.name}")) }
                }
                layers.forEach { l ->
                    CheckRow(l.name, l.meta.uuid in chosen) { if (it) chosen += l.meta.uuid else chosen -= l.meta.uuid }
                }
                if (hasTracks) CheckRow(stringResource(R.string.export_tracks), tracks) { tracks = it }
                CheckRow(stringResource(R.string.export_media), media) { media = it }
                Text(stringResource(R.string.export_crs_note), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = { go(true) }, enabled = ok, modifier = Modifier.testTag("export_folder")) { Text(stringResource(R.string.export_folder)) }
            TextButton(onClick = { go(false) }, enabled = ok, modifier = Modifier.testTag("export_share")) { Text(stringResource(R.string.export_share)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private fun formatName(f: ExportFormat): String = when (f) {
    ExportFormat.GEOJSON -> "GeoJSON"
    ExportFormat.SHAPEFILE -> "Shapefile"
    ExportFormat.GEOPACKAGE -> "GeoPackage"
    else -> f.name
}
