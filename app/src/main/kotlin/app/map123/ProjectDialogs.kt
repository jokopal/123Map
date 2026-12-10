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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.map123.core.designsystem.HairlineBorder
import app.map123.core.geo.Crs
import app.map123.core.io.ExportFormat
import app.map123.core.io.ExportOptions
import app.map123.core.model.AttributeField
import app.map123.core.model.AttributeType
import app.map123.core.model.FixQuality
import app.map123.core.model.GeometryType
import app.map123.core.model.Layer
import app.map123.core.storage.ProjectSummary
import app.map123.core.storage.TemplateSummary
import app.map123.feature.collect.CollectSettings
import app.map123.feature.collect.CollectState
import app.map123.feature.collect.FieldEdits
import app.map123.feature.collect.NewField
import app.map123.feature.collect.NewLayer
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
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
    more: ProjectActions = ProjectActions(),
) {
    var duplicating by remember { mutableStateOf<ProjectSummary?>(null) }
    var templating by remember { mutableStateOf<ProjectSummary?>(null) }
    var backingUp by remember { mutableStateOf<ProjectSummary?>(null) }
    var templates by remember { mutableStateOf(false) }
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
                                Text(
                                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(p.updatedAt)) + " · " + stringResource(R.string.project_counts, p.featureCount, p.trackCount),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Box {
                                var menu by remember { mutableStateOf(false) }
                                IconButton({ menu = true }, Modifier.testTag("project_menu_${p.name}")) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.action_more)) }
                                DropdownMenu(menu, { menu = false }) {
                                    @Composable
                                    fun item(label: Int, tag: String, run: () -> Unit) =
                                        DropdownMenuItem({ Text(stringResource(label)) }, { menu = false; run() }, Modifier.testTag(tag))
                                    if (p.uuid == openUuid) {
                                        item(R.string.action_rename, "project_rename") { renaming = p }
                                        item(R.string.project_attributes, "project_attributes") { more.onAttributes() }
                                    }
                                    item(R.string.project_duplicate, "project_duplicate") { duplicating = p }
                                    item(R.string.project_backup, "project_backup") { backingUp = p }
                                    item(R.string.project_to_template, "project_to_template") { templating = p }
                                    item(R.string.action_remove, "project_delete") { deleting = p }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()
                OutlinedButton(onClick = { creating = true }, Modifier.fillMaxWidth().padding(start = 16.dp, top = 16.dp, end = 16.dp).testTag("project_new")) {
                    Icon(Icons.Outlined.Add, null)
                    Text(stringResource(R.string.project_new), Modifier.padding(start = 8.dp))
                }
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(more.onRestore, Modifier.testTag("project_restore")) { Text(stringResource(R.string.project_restore)) }
                    TextButton({ templates = true }, Modifier.testTag("project_templates")) { Text(stringResource(R.string.templates_title)) }
                }
            }
        }
    }
    if (creating) {
        NewProjectDialog(
            more.templates,
            onCreate = { n, start -> creating = false; if (start is Start.From) more.onCreateFrom(start.id, n) else onCreate(n, start == Start.Layers) },
            onDismiss = { creating = false },
        )
    }
    duplicating?.let { p ->
        NameDialog(stringResource(R.string.project_duplicate), stringResource(R.string.project_copy_name, p.name), { duplicating = null; more.onDuplicate(p.uuid, it) }, { duplicating = null })
    }
    templating?.let { p -> NameDialog(stringResource(R.string.project_to_template), p.name, { templating = null; more.onSaveTemplate(p.uuid, it) }, { templating = null }) }
    backingUp?.let { p ->
        AlertDialog(
            onDismissRequest = { backingUp = null },
            title = { Text(stringResource(R.string.project_backup)) },
            text = { Text(stringResource(R.string.project_backup_note, p.name)) },
            confirmButton = {
                TextButton({ backingUp = null; more.onBackup(p.uuid, true) }, Modifier.testTag("backup_folder")) { Text(stringResource(R.string.export_folder)) }
                TextButton({ backingUp = null; more.onBackup(p.uuid, false) }, Modifier.testTag("backup_share")) { Text(stringResource(R.string.export_share)) }
            },
            dismissButton = { TextButton({ backingUp = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (templates) TemplatesDialog(more, onClose = { templates = false })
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

/** The less used actions of the projects screen. */
class ProjectActions(
    val templates: List<TemplateSummary> = emptyList(),
    val onAttributes: () -> Unit = {},
    val onDuplicate: (uuid: String, name: String) -> Unit = { _, _ -> },
    val onBackup: (uuid: String, toFolder: Boolean) -> Unit = { _, _ -> },
    val onRestore: () -> Unit = {},
    val onSaveTemplate: (uuid: String, name: String) -> Unit = { _, _ -> },
    val onCreateFrom: (templateId: String, name: String) -> Unit = { _, _ -> },
    val onImportTemplate: () -> Unit = {},
    val onShareTemplate: (String) -> Unit = {},
    val onDeleteTemplate: (String) -> Unit = {},
)

/** What a new project starts with. */
private sealed interface Start {
    data object Layers : Start

    data object Empty : Start

    data class From(val id: String) : Start
}

@Composable
private fun TemplatesDialog(actions: ProjectActions, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.templates_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("templates")) {
                if (actions.templates.isEmpty()) Text(stringResource(R.string.templates_empty))
                actions.templates.forEach { t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(R.string.template_counts, t.layerCount, t.attributeCount), style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton({ actions.onShareTemplate(t.id) }, Modifier.testTag("template_share_${t.name}")) { Icon(Icons.Outlined.Share, stringResource(R.string.export_share)) }
                        IconButton({ actions.onDeleteTemplate(t.id) }, Modifier.testTag("template_delete_${t.name}")) { Icon(Icons.Outlined.Delete, stringResource(R.string.action_remove)) }
                    }
                }
                TextButton(actions.onImportTemplate, Modifier.testTag("template_import")) { Text(stringResource(R.string.template_import)) }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.action_close)) } },
    )
}

@Composable
private fun NewProjectDialog(templates: List<TemplateSummary>, onCreate: (String, Start) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var start by remember { mutableStateOf<Start>(Start.Layers) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.project_new)) },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.form_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("project_name"))
                val starts = listOf(Start.Layers to stringResource(R.string.project_default_layers), Start.Empty to stringResource(R.string.project_start_empty)) +
                    templates.map { Start.From(it.id) to stringResource(R.string.project_start_template, it.name) }
                Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                    starts.forEach { (s, label) ->
                        Row(Modifier.fillMaxWidth().clickable { start = s }.testTag("start_$label"), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(start == s, onClick = null, modifier = Modifier.padding(8.dp))
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onCreate(name.trim(), start) }, enabled = name.isNotBlank(), modifier = Modifier.testTag("project_create")) { Text(stringResource(R.string.action_create)) } },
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
                        geometryName(l.geometryType) + " · " + state.features[l.meta.uuid].orEmpty().size.let { pluralStringResource(R.plurals.layer_feature_count, it, it) },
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
    onUpdate: (Layer, FieldEdits) -> Unit,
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
    val kept = remember { mutableStateListOf<AttributeField>().apply { addAll(fields) } }
    var editingField by remember { mutableStateOf<AttributeField?>(null) }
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
                kept.forEachIndexed { i, f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${f.name} · ${attributeTypeName(f.type)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        IconButton({ kept.add(i - 1, kept.removeAt(i)) }, Modifier.size(40.dp).testTag("field_up_${f.name}"), enabled = i > 0) { Icon(Icons.Outlined.ArrowUpward, stringResource(R.string.layer_up)) }
                        IconButton({ editingField = f }, Modifier.size(40.dp).testTag("field_edit_${f.name}")) { Icon(Icons.Outlined.Edit, stringResource(R.string.action_rename)) }
                        IconButton({ kept.removeAt(i) }, Modifier.size(40.dp).testTag("field_delete_${f.name}")) { Icon(Icons.Outlined.Delete, stringResource(R.string.action_remove)) }
                    }
                }
                added.forEach { Text("${it.name} · ${attributeTypeName(it.type)}", style = MaterialTheme.typography.bodyMedium) }
                if (kept.size < fields.size) Text(stringResource(R.string.field_delete_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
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
                    else onUpdate((look ?: layer).let { it.copy(name = name.trim(), color = color, fillColor = (color and 0x00FFFFFF) or (it.fillColor and 0xFF000000.toInt())) }, fieldEdits(fields, kept, added))
                },
                enabled = name.isNotBlank(), modifier = Modifier.testTag("layer_save"),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
    editingField?.let { f ->
        FieldDialog(
            onAdd = { n -> kept.indexOfFirst { it.meta.uuid == f.meta.uuid }.takeIf { it >= 0 }?.let { kept[it] = kept[it].copy(name = n.name, choices = n.choices) }; editingField = null },
            onDismiss = { editingField = null }, initial = f,
        )
    }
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

/** What changed between the stored [fields] and the ones [kept], in their new order. */
internal fun fieldEdits(fields: List<AttributeField>, kept: List<AttributeField>, added: List<NewField>): FieldEdits {
    val before = fields.associateBy { it.meta.uuid }
    val survivors = fields.filter { f -> kept.any { it.meta.uuid == f.meta.uuid } }
    // Renumber only when the order itself changed.
    val ordered = if (kept.map { it.meta.uuid } == survivors.map { it.meta.uuid }) kept else kept.mapIndexed { i, f -> f.copy(order = i) }
    return FieldEdits(added.toList(), ordered.filter { it != before[it.meta.uuid] }, fields.map { it.meta.uuid } - kept.map { it.meta.uuid }.toSet())
}

/** Options are typed separated by commas or new lines. */
internal fun parseChoices(text: String): List<String> = text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FieldDialog(onAdd: (NewField) -> Unit, onDismiss: () -> Unit, initial: AttributeField? = null) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var type by remember { mutableStateOf(initial?.type ?: AttributeType.TEXT) }
    var choices by remember { mutableStateOf(initial?.choices.orEmpty().joinToString("\n")) }
    val needsChoices = type == AttributeType.OPTIONS || type == AttributeType.CHECKLIST
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(initial?.name ?: stringResource(R.string.field_new)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.form_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("field_name"))
                if (initial == null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            ) { Text(stringResource(if (initial == null) R.string.action_add else R.string.action_save)) }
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
fun ExportDialog(
    layers: List<Layer>, hasTracks: Boolean, onExport: (ExportFormat, ExportOptions, toFolder: Boolean) -> Unit, onDismiss: () -> Unit,
    defaultEpsg: Int = 4326, now: () -> Long = System::currentTimeMillis,
) {
    var format by remember { mutableStateOf(ExportFormat.KMZ) }
    val chosen = remember { mutableStateListOf<String>().apply { addAll(layers.map { it.meta.uuid }) } }
    var tracks by remember { mutableStateOf(hasTracks) }
    var media by remember { mutableStateOf(true) }
    var epsg by remember { mutableStateOf(defaultEpsg) }
    var pickingCrs by remember { mutableStateOf(false) }
    var span by remember { mutableStateOf(TimeSpan.ALL) }
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }
    val range = timeRange(span, from, to, now())
    // DXF is drawn in metres: a CRS in degrees is refused before anything is written.
    val needsMetres = format == ExportFormat.DXF && Crs.byEpsg(epsg)?.geographic != false
    val ok = (chosen.isNotEmpty() || tracks) && range != null && !needsMetres
    val projected = format == ExportFormat.SHAPEFILE || format == ExportFormat.GEOPACKAGE || format == ExportFormat.CSV || format == ExportFormat.DXF || format == ExportFormat.PDF
    fun go(folder: Boolean) {
        val (a, b) = range ?: return
        onExport(format, ExportOptions(chosen.toSet(), tracks, media, if (projected) epsg else 4326, a, b), folder)
    }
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
                Text(stringResource(R.string.export_time), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TimeSpan.entries.forEach { s -> FilterChip(span == s, { span = s }, { Text(stringResource(s.label)) }, Modifier.testTag("export_time_${s.name}")) }
                }
                if (span == TimeSpan.CUSTOM) {
                    OutlinedTextField(from, { from = it }, Modifier.fillMaxWidth().testTag("export_from"), label = { Text(stringResource(R.string.export_from)) }, singleLine = true, isError = from.isNotBlank() && parseDay(from) == null)
                    OutlinedTextField(to, { to = it }, Modifier.fillMaxWidth().testTag("export_to"), label = { Text(stringResource(R.string.export_to)) }, singleLine = true, isError = to.isNotBlank() && parseDay(to) == null)
                }
                if (projected) {
                    Text(stringResource(R.string.set_crs), style = MaterialTheme.typography.labelLarge)
                    TextButton({ pickingCrs = true }, Modifier.testTag("export_crs")) { Text(crsLabel(epsg)) }
                    if (Crs.byEpsg(epsg)?.datumAssumed == true) Text(stringResource(R.string.export_datum_note), style = MaterialTheme.typography.bodySmall)
                    if (needsMetres) Text(stringResource(R.string.export_dxf_metres), Modifier.testTag("export_dxf_metres"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                } else {
                    Text(stringResource(R.string.export_crs_note), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { go(true) }, enabled = ok, modifier = Modifier.testTag("export_folder")) { Text(stringResource(R.string.export_folder)) }
            TextButton(onClick = { go(false) }, enabled = ok, modifier = Modifier.testTag("export_share")) { Text(stringResource(R.string.export_share)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
    if (pickingCrs) CrsPickerDialog(epsg, { epsg = it; pickingCrs = false }) { pickingCrs = false }
}

/** Which features and tracks by the time of their first vertex (E-03). */
enum class TimeSpan(val label: Int) { ALL(R.string.time_all), TODAY(R.string.time_today), WEEK(R.string.time_week), CUSTOM(R.string.time_custom) }

/** Local calendar day, "2026-11-29". */
internal fun parseDay(text: String): LocalDate? = runCatching { LocalDate.parse(text.trim()) }.getOrNull()

/** First and last millisecond, null ends are open; null when the typed days make no sense. */
internal fun timeRange(span: TimeSpan, from: String, to: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<Long?, Long?>? {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    fun start(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
    return when (span) {
        TimeSpan.ALL -> null to null
        TimeSpan.TODAY -> start(today) to null
        TimeSpan.WEEK -> start(today.minusDays(6)) to null
        TimeSpan.CUSTOM -> {
            val a = if (from.isBlank()) null else parseDay(from) ?: return null
            val b = if (to.isBlank()) null else parseDay(to) ?: return null
            if (a == null && b == null || a != null && b != null && b < a) null else a?.let(::start) to b?.let { start(it.plusDays(1)) - 1 }
        }
    }
}

private fun formatName(f: ExportFormat): String = when (f) {
    ExportFormat.GEOJSON -> "GeoJSON"
    ExportFormat.SHAPEFILE -> "Shapefile"
    ExportFormat.GEOPACKAGE -> "GeoPackage"
    else -> f.name
}
