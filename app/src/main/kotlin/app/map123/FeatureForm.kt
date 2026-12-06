package app.map123

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.AddLocationAlt
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.map123.core.designsystem.Tokens
import app.map123.core.model.AttributeField
import app.map123.core.model.AttributeType
import app.map123.core.model.CoordinateSource
import app.map123.core.model.Feature
import app.map123.core.model.GeometryType
import app.map123.core.model.Layer
import app.map123.core.model.Vertex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** Checklist values are stored as the ticked options in this separator; options themselves cannot contain a comma. */
internal const val CHECKLIST_SEPARATOR = ", "

data class FeatureFormActions(
    val onSave: (name: String, remarks: String, values: Map<String, String>) -> Unit = { _, _, _ -> },
    val onClose: () -> Unit = {},
    val onDelete: () -> Unit = {},
    val onCapture: (AttributeField) -> Unit = {},
    val onRemoveMedia: (AttributeField) -> Unit = {},
    val onMoveVertex: (Vertex) -> Unit = {},
    val onInsertAfter: (Vertex) -> Unit = {},
    val onDeleteVertex: (Vertex) -> Unit = {},
    val onStakeout: (Vertex) -> Unit = {},
)

internal fun isNumeric(text: String): Boolean = text.isBlank() || text.trim().replace(',', '.').toDoubleOrNull()?.isFinite() == true

private val MapSaver = listSaver<SnapshotStateMap<String, String>, String>(
    save = { m -> m.flatMap { listOf(it.key, it.value) } },
    restore = { l -> mutableStateMapOf<String, String>().apply { l.chunked(2).forEach { put(it[0], it[1]) } } },
)

/** Attribute form of one feature (C-05, C-06). Media values are written at once by the host, the rest on Save. */
@Composable
fun FeatureForm(layer: Layer, fields: List<AttributeField>, feature: Feature, mediaDir: File?, actions: FeatureFormActions) {
    val id = feature.meta.uuid
    val stored = feature.attributes.associate { it.fieldUuid to it.value }
    var name by rememberSaveable(id) { mutableStateOf(feature.name) }
    var remarks by rememberSaveable(id) { mutableStateOf(feature.remarks) }
    val values = rememberSaveable(id, saver = MapSaver) {
        mutableStateMapOf<String, String>().apply { fields.filter { !it.type.isMedia }.forEach { put(it.meta.uuid, stored[it.meta.uuid] ?: "") } }
    }
    var confirmDelete by remember { mutableStateOf(false) }
    var showVertices by rememberSaveable(id) { mutableStateOf(false) }
    val valid = fields.all { it.type != AttributeType.NUMERIC || isNumeric(values[it.meta.uuid] ?: "") }

    Dialog(onDismissRequest = actions.onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("feature_form"), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().imePadding()) {
                FormBar(layer.name, actions.onClose) {
                    IconButton(onClick = { confirmDelete = true }, modifier = Modifier.testTag("form_delete")) {
                        Icon(Icons.Outlined.Delete, stringResource(R.string.form_delete), tint = Color(Tokens.onTopBar))
                    }
                    TextButton(onClick = { actions.onSave(name.trim(), remarks.trim(), values.toMap()) }, enabled = valid, modifier = Modifier.testTag("form_save")) {
                        Text(stringResource(R.string.action_save), color = Color(Tokens.onTopBar).copy(alpha = if (valid) 1f else 0.5f))
                    }
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.form_name)) }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("form_name"))
                    fields.forEach { f ->
                        val key = f.meta.uuid
                        if (f.type.isMedia) MediaField(f, stored[key].orEmpty(), mediaDir, actions)
                        else AttributeInput(f, values[key] ?: "") { values[key] = it }
                    }
                    OutlinedTextField(remarks, { remarks = it }, label = { Text(stringResource(R.string.form_remarks)) },
                        modifier = Modifier.fillMaxWidth().testTag("form_remarks"))
                    HorizontalDivider()
                    GeometrySummary(feature)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showVertices = true }, modifier = Modifier.testTag("form_vertices")) {
                            Text(stringResource(R.string.form_edit_geometry))
                        }
                        val only = feature.orderedVertices().singleOrNull()
                        if (only != null) {
                            OutlinedButton({ actions.onStakeout(only) }, Modifier.testTag("form_stakeout")) { Text(stringResource(R.string.stakeout)) }
                        }
                    }
                }
            }
        }
    }
    if (showVertices) VerticesDialog(feature, actions) { showVertices = false }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.form_delete_confirm)) },
            text = { Text(stringResource(R.string.form_delete_note)) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; actions.onDelete() }, modifier = Modifier.testTag("form_delete_ok")) { Text(stringResource(R.string.action_remove)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
internal fun FormBar(title: String, onClose: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().background(Color(Tokens.topBar)).statusBarsPadding().height(56.dp).padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back), tint = Color(Tokens.onTopBar))
        }
        Text(title, Modifier.weight(1f), color = Color(Tokens.onTopBar), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing()
    }
}

@Composable
private fun AttributeInput(f: AttributeField, value: String, onChange: (String) -> Unit) {
    val tag = "field_${f.name}"
    when (f.type) {
        AttributeType.TEXT -> OutlinedTextField(value, onChange, label = { Text(f.name) }, modifier = Modifier.fillMaxWidth().testTag(tag))
        AttributeType.NUMERIC -> OutlinedTextField(
            value, onChange, label = { Text(f.name) }, singleLine = true, isError = !isNumeric(value),
            supportingText = if (isNumeric(value)) null else ({ Text(stringResource(R.string.form_not_a_number)) }),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().testTag(tag),
        )
        AttributeType.OPTIONS -> Column(Modifier.testTag(tag)) {
            Text(f.name, style = MaterialTheme.typography.labelLarge)
            f.choices.forEach { c ->
                // Tapping the chosen option again clears it.
                Row(Modifier.fillMaxWidth().clickable { onChange(if (value == c) "" else c) }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(value == c, onClick = null, modifier = Modifier.padding(8.dp))
                    Text(c)
                }
            }
        }
        AttributeType.CHECKLIST -> Column(Modifier.testTag(tag)) {
            val ticked = value.split(CHECKLIST_SEPARATOR).filter { it.isNotEmpty() }
            Text(f.name, style = MaterialTheme.typography.labelLarge)
            f.choices.forEach { c ->
                val toggle = { onChange(f.choices.filter { if (it == c) c !in ticked else it in ticked }.joinToString(CHECKLIST_SEPARATOR)) }
                Row(Modifier.fillMaxWidth().clickable(onClick = toggle), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(c in ticked, onCheckedChange = null, modifier = Modifier.padding(8.dp))
                    Text(c)
                }
            }
        }
        else -> Unit
    }
}

@Composable
private fun MediaField(f: AttributeField, path: String, mediaDir: File?, actions: FeatureFormActions) {
    Column(Modifier.testTag("field_${f.name}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(f.name, style = MaterialTheme.typography.labelLarge)
        if (path.isNotEmpty() && mediaDir != null && f.type == AttributeType.PHOTO) {
            val thumb by produceState<Bitmap?>(null, path) { value = withContext(Dispatchers.IO) { thumbnail(File(mediaDir, path)) } }
            thumb?.let { Image(it.asImageBitmap(), f.name, Modifier.size(120.dp)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { actions.onCapture(f) }) {
                val (icon, label) = when (f.type) {
                    AttributeType.PHOTO -> Icons.Outlined.AddAPhoto to R.string.media_take_photo
                    AttributeType.VIDEO -> Icons.Outlined.Videocam to R.string.media_take_video
                    else -> Icons.Outlined.AudioFile to R.string.media_pick_audio
                }
                Icon(icon, null)
                Text(stringResource(label), Modifier.padding(start = 8.dp))
            }
            if (path.isNotEmpty()) {
                Text(path.substringAfterLast('/'), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = { actions.onRemoveMedia(f) }) { Icon(Icons.Outlined.Delete, stringResource(R.string.action_remove)) }
            }
        }
    }
}

internal fun thumbnail(file: File): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 800) sample *= 2
    BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()

internal fun vertexLine(v: Vertex, prefs: AppPrefs = AppPrefs()): String {
    val parts = mutableListOf(formatPosition(v.lat, v.lon, prefs))
    (v.orthoHeight ?: v.ellipsoidHeight)?.let { parts += String.format(Locale.ROOT, "h %.3f m", it) }
    parts += if (v.source == CoordinateSource.MANUAL) "MANUAL" else v.fixQuality.name.replace('_', ' ')
    v.accuracyH?.let { parts += String.format(Locale.ROOT, "±%.3f m", it) }
    v.averagedEpochs?.let { parts += "n=$it" }
    return parts.joinToString(" · ")
}

@Composable
private fun GeometrySummary(f: Feature) {
    val vs = f.orderedVertices()
    val text = if (f.geometryType == GeometryType.POINT) {
        vs.lastOrNull()?.let { vertexLine(it, LocalPrefs.current) } ?: ""
    } else {
        stringResource(R.string.collect_vertices, vs.size) + (measure(f, LocalPrefs.current.units)?.let { " · $it" } ?: "")
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("form_geometry"))
}

@Composable
private fun VerticesDialog(f: Feature, actions: FeatureFormActions, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.form_edit_geometry)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                f.orderedVertices().forEachIndexed { i, v ->
                    Text("${i + 1}. ${vertexLine(v, LocalPrefs.current)}", style = MaterialTheme.typography.bodySmall)
                    Row {
                        IconButton(onClick = { actions.onMoveVertex(v) }, modifier = Modifier.testTag("vertex_move_$i")) {
                            Icon(Icons.Outlined.OpenWith, stringResource(R.string.vertex_move))
                        }
                        IconButton({ actions.onStakeout(v) }, Modifier.testTag("vertex_stake_$i")) { Icon(Icons.Outlined.Navigation, stringResource(R.string.stakeout)) }
                        if (f.geometryType != GeometryType.POINT) {
                            IconButton(onClick = { actions.onInsertAfter(v) }, modifier = Modifier.testTag("vertex_insert_$i")) {
                                Icon(Icons.Outlined.AddLocationAlt, stringResource(R.string.vertex_insert))
                            }
                            IconButton(onClick = { actions.onDeleteVertex(v) }, modifier = Modifier.testTag("vertex_delete_$i")) {
                                Icon(Icons.Outlined.Delete, stringResource(R.string.vertex_delete))
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) } },
    )
}
