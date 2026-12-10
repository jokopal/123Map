package app.map123

import androidx.annotation.StringRes
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.map123.core.designsystem.HairlineBorder
import app.map123.core.designsystem.MapControlShape
import app.map123.core.designsystem.Tokens
import app.map123.core.geo.CoordinateFormat
import app.map123.core.io.imports.CsvColumns
import app.map123.core.io.imports.ImportError
import app.map123.core.io.imports.ImportFormat
import app.map123.core.io.imports.ImportWarning
import app.map123.core.io.imports.ImportWarningKind
import app.map123.core.io.imports.ImportedPoint
import app.map123.core.raster.RasterError
import app.map123.feature.map.OverlayHit
import java.text.NumberFormat
import java.util.Locale

/** Opens the system file picker; provided by the main route so the menu needs no extra parameters. */
internal val LocalImport = staticCompositionLocalOf<() -> Unit> { {} }

@Composable
internal fun ImportMenuItem(onDismiss: () -> Unit) {
    val open = LocalImport.current
    DropdownMenuItem(text = { Text(stringResource(R.string.menu_import)) }, onClick = { onDismiss(); open() })
}

internal data class ImportActions(
    val onOverlay: (Set<Int>) -> Unit = {},
    val onProject: (Set<Int>) -> Unit = {},
    val onRaster: (asOverlay: Boolean) -> Unit = {},
    val onColumns: (CsvColumns) -> Unit = {},
    val onBack: () -> Unit = {},
    val onDismiss: () -> Unit = {},
)

// ---- texts ----

@StringRes
internal fun problemText(p: ImportProblem): Int = when (p) {
    is ImportProblem.Read -> when (p.error) {
        ImportError.UNKNOWN_FORMAT -> R.string.import_err_unknown
        ImportError.CORRUPT -> R.string.import_err_corrupt
        ImportError.EMPTY -> R.string.import_err_empty
        ImportError.TOO_LARGE -> R.string.import_err_too_large
        ImportError.ENCRYPTED -> R.string.import_err_encrypted
        ImportError.CRS_NEEDED -> R.string.import_err_crs_needed
        ImportError.CRS_UNSUPPORTED -> R.string.import_err_crs_unsupported
        ImportError.CSV_COLUMNS_NEEDED -> R.string.import_err_columns
        ImportError.VERSION_UNSUPPORTED -> R.string.import_err_version
    }
    is ImportProblem.GeoRaster -> when (p.error) {
        RasterError.UNKNOWN_FORMAT -> R.string.import_err_unknown
        RasterError.NO_GEOREF -> R.string.import_err_no_georef
        RasterError.CRS_NEEDED -> R.string.import_err_crs_needed
        RasterError.CRS_UNSUPPORTED -> R.string.import_err_crs_unsupported
        RasterError.UNSUPPORTED_COMPRESSION -> R.string.import_err_compression
        RasterError.TOO_LARGE -> R.string.import_err_too_large
        RasterError.ENCRYPTED -> R.string.import_err_encrypted
        RasterError.CORRUPT, RasterError.CANCELLED -> R.string.import_err_corrupt
    }
    ImportProblem.Host.UNREADABLE -> R.string.import_err_unreadable
    ImportProblem.Host.SEVERAL_FILES -> R.string.import_err_several
    ImportProblem.Host.NOT_ARCHIVE -> R.string.msg_import_not_archive
    ImportProblem.Host.VECTOR_TILES -> R.string.msg_import_vector
    ImportProblem.Host.NO_SPACE -> R.string.import_err_no_space
    ImportProblem.Host.SAVE_FAILED -> R.string.import_err_save
}

/** Takes the formatted count. */
@StringRes
internal fun warningText(kind: ImportWarningKind): Int = when (kind) {
    ImportWarningKind.FEATURES_WITHOUT_GEOMETRY -> R.string.import_warn_no_geometry
    ImportWarningKind.COORDINATES_OUT_OF_RANGE -> R.string.import_warn_range
    ImportWarningKind.HOLES_DROPPED -> R.string.import_warn_holes
    ImportWarningKind.PARTS_SPLIT -> R.string.import_warn_parts
    ImportWarningKind.ENCODING_GUESSED -> R.string.import_warn_encoding
    ImportWarningKind.MEDIA_MISSING -> R.string.import_warn_media
    ImportWarningKind.UNSUPPORTED_CONTENT -> R.string.import_warn_unsupported
    ImportWarningKind.DATUM_ASSUMED_WGS84 -> R.string.import_warn_datum
    ImportWarningKind.INCOMPLETE_GEOMETRY -> R.string.import_warn_incomplete
}

private fun formatName(f: ImportFormat): String = when (f) {
    ImportFormat.SHAPEFILE -> "Shapefile"
    ImportFormat.GEOJSON -> "GeoJSON"
    ImportFormat.GEOPACKAGE -> "GeoPackage"
    ImportFormat.SWMAPS -> "SW Maps"
    ImportFormat.FLATGEOBUF -> "FlatGeobuf"
    ImportFormat.MAPINFO -> "MapInfo MIF"
    ImportFormat.KML, ImportFormat.KMZ, ImportFormat.GPX, ImportFormat.CSV, ImportFormat.DXF -> f.name
}

// ---- dialogs ----

/** The dialog of the current step, if it has one (the CRS question is [CrsPanel], next to the map). */
@Composable
internal fun ImportDialogs(state: ImportState, projectName: String?, actions: ImportActions) {
    when (state) {
        is ImportState.Copying -> ProgressDialog(
            state.name,
            if (state.total != null) "${formatBytes(state.done)} / ${formatBytes(state.total)}" else formatBytes(state.done),
            state.total?.let { (state.done.toFloat() / it).coerceIn(0f, 1f) },
            actions.onDismiss,
        )
        is ImportState.Reading -> ProgressDialog(state.name, stringResource(R.string.import_reading), null, actions.onDismiss)
        is ImportState.Converting -> ProgressDialog(state.name, stringResource(R.string.import_converting), state.fraction, actions.onDismiss)
        is ImportState.Saving -> ProgressDialog(state.name, stringResource(R.string.import_saving), null, null)
        is ImportState.NeedColumns -> CsvColumnsDialog(state, actions)
        is ImportState.Review -> ReviewDialog(state, projectName, actions)
        is ImportState.Raster -> ImportTargetDialog(state.name, actions.onRaster, actions.onDismiss)
        is ImportState.Failed -> FailedDialog(state, actions)
        is ImportState.Done -> if (state.warnings.isNotEmpty() || state.notes.isNotEmpty()) DoneDialog(state, actions.onDismiss)
        is ImportState.NeedCrs, ImportState.Idle -> Unit
    }
}

private val KeepOpen = DialogProperties(dismissOnClickOutside = false)

@Composable
private fun Title(name: String) = Text(name.ifEmpty { stringResource(R.string.import_title_plain) }, maxLines = 2, overflow = TextOverflow.Ellipsis)

@Composable
private fun ProgressDialog(name: String, text: String, fraction: Float?, onCancel: (() -> Unit)?) {
    AlertDialog(
        onDismissRequest = { onCancel?.invoke() },
        properties = KeepOpen,
        title = { Title(name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(text)
                if (fraction != null) LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {},
        dismissButton = { if (onCancel != null) TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun Warnings(warnings: List<ImportWarning>) {
    val n = NumberFormat.getIntegerInstance()
    warnings.forEach { w ->
        val text = stringResource(warningText(w.kind), n.format(w.count))
        Text(if (w.detail.isBlank()) text else "$text: ${w.detail}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private const val MANY_FEATURES = 5_000

@Composable
private fun ReviewDialog(state: ImportState.Review, projectName: String?, actions: ImportActions) {
    val result = state.result
    var selected by rememberSaveable(state.name, stateSaver = IntSetSaver) { mutableStateOf(result.layers.indices.toSet()) }
    val n = NumberFormat.getIntegerInstance()
    AlertDialog(
        onDismissRequest = actions.onDismiss,
        properties = KeepOpen,
        title = { Title(state.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(listOf(formatName(result.format), result.crs).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                result.layers.forEachIndexed { i, l ->
                    Row(
                        Modifier.fillMaxWidth().clickable { selected = if (i in selected) selected - i else selected + i }.testTag("import_layer_$i"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(i in selected, onCheckedChange = null, modifier = Modifier.padding(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(l.name.ifBlank { state.name }, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                geometryName(l.geometryType) + " · " + pluralStringResource(R.plurals.import_feature_count, l.features.size, n.format(l.features.size)),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (result.warnings.isNotEmpty()) {
                    HorizontalDivider()
                    Warnings(result.warnings)
                }
                HorizontalDivider()
                OutlinedButton(
                    onClick = { actions.onOverlay(selected) }, enabled = selected.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().testTag("import_review_overlay"),
                ) { Text(stringResource(R.string.import_to_overlay)) }
                OutlinedButton(
                    onClick = { actions.onProject(selected) }, enabled = selected.isNotEmpty() && projectName != null,
                    modifier = Modifier.fillMaxWidth().testTag("import_review_project"),
                ) { Text(projectName?.let { stringResource(R.string.import_to_project, it) } ?: stringResource(R.string.import_to_project_none)) }
                val note = when {
                    projectName == null -> stringResource(R.string.import_needs_project)
                    selected.sumOf { result.layers[it].features.size } > MANY_FEATURES -> stringResource(R.string.import_many)
                    else -> stringResource(R.string.import_project_note)
                }
                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                state.refused?.let {
                    Text(stringResource(collectMessageText(it)), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("import_refused"))
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private val IntSetSaver = listSaver<Set<Int>, Int>(save = { it.toList() }, restore = { it.toSet() })

@Composable
private fun FailedDialog(state: ImportState.Failed, actions: ImportActions) {
    AlertDialog(
        onDismissRequest = actions.onDismiss,
        title = { Title(state.name) },
        text = {
            val text = stringResource(problemText(state.problem))
            Text(if (state.detail.isBlank()) text else "$text\n\n${state.detail.take(MAX_DETAIL)}")
        },
        confirmButton = {
            if (state.canGoBack) TextButton(onClick = actions.onBack, modifier = Modifier.testTag("import_back")) { Text(stringResource(R.string.import_choose_again)) }
        },
        dismissButton = { TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

private const val MAX_DETAIL = 300

@Composable
private fun DoneDialog(state: ImportState.Done, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.msg_imported, state.name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Warnings(state.warnings)
                state.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) } },
    )
}

@Composable
private fun CsvColumnsDialog(state: ImportState.NeedColumns, actions: ImportActions) {
    var x by rememberSaveable { mutableStateOf<Int?>(null) }
    var y by rememberSaveable { mutableStateOf<Int?>(null) }
    var height by rememberSaveable { mutableStateOf<Int?>(null) }
    val chosen = listOfNotNull(x, y, height)
    AlertDialog(
        onDismissRequest = actions.onDismiss,
        properties = KeepOpen,
        title = { Text(stringResource(R.string.csv_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.csv_note), style = MaterialTheme.typography.bodyMedium)
                ColumnPicker(stringResource(R.string.csv_x), "x", state.columns, x, optional = false) { x = it }
                ColumnPicker(stringResource(R.string.csv_y), "y", state.columns, y, optional = false) { y = it }
                ColumnPicker(stringResource(R.string.csv_height), "height", state.columns, height, optional = true) { height = it }
            }
        },
        confirmButton = {
            TextButton(
                enabled = x != null && y != null && chosen.distinct().size == chosen.size,
                onClick = { actions.onColumns(CsvColumns(x!!, y!!, height)) },
                modifier = Modifier.testTag("csv_ok"),
            ) { Text(stringResource(R.string.action_continue)) }
        },
        dismissButton = { TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun columnName(columns: List<String>, i: Int) = columns[i].ifBlank { stringResource(R.string.csv_column, i + 1) }

@Composable
private fun ColumnPicker(label: String, tag: String, columns: List<String>, value: Int?, optional: Boolean, onPick: (Int?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().testTag("csv_$tag")) {
                Text(
                    value?.takeIf { it in columns.indices }?.let { columnName(columns, it) } ?: stringResource(R.string.csv_none),
                    Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Icon(Icons.Outlined.ArrowDropDown, null)
            }
            DropdownMenu(open, onDismissRequest = { open = false }) {
                if (optional) DropdownMenuItem({ Text(stringResource(R.string.csv_none)) }, onClick = { open = false; onPick(null) })
                columns.indices.forEach { i ->
                    DropdownMenuItem({ Text(columnName(columns, i)) }, onClick = { open = false; onPick(i) }, modifier = Modifier.testTag("csv_${tag}_$i"))
                }
            }
        }
    }
}

// ---- CRS ----

/** Docked below the map (which shows the previewed location), so it must stay low. */
@Composable
internal fun CrsPanel(
    state: ImportState.NeedCrs,
    choices: List<CrsChoice>,
    toWgs84: (epsg: Int, x: Double, y: Double) -> ImportedPoint?,
    onPreview: (ImportedPoint?) -> Unit,
    onUse: (epsg: Int) -> Unit,
    onCancel: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var epsg by rememberSaveable { mutableStateOf<Int?>(null) }
    val words = query.lowercase(Locale.ROOT).split(' ').filter { it.isNotBlank() }
    val found = remember(choices, query) { choices.filter { c -> "${c.epsg} ${c.name}".lowercase(Locale.ROOT).let { t -> words.all { it in t } } } }
    val x = state.x
    val y = state.y
    val hasSample = x != null && y != null
    val place = remember(epsg, x, y) { epsg?.let { if (x != null && y != null) toWgs84(it, x, y) else null } }
    LaunchedEffect(place) { onPreview(place) }
    Surface(Modifier.fillMaxWidth().testTag("crs_panel"), color = Color(Tokens.surface), border = HairlineBorder) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.crs_title, state.name), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            OutlinedTextField(
                query, { query = it }, label = { Text(stringResource(R.string.crs_search)) }, singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("crs_search"),
            )
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 176.dp).clip(MapControlShape).border(HairlineBorder, MapControlShape).testTag("crs_list"),
            ) {
                items(found, key = { it.epsg }) { c ->
                    Row(Modifier.fillMaxWidth().clickable { epsg = c.epsg }.testTag("crs_${c.epsg}"), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(c.epsg == epsg, onClick = null, modifier = Modifier.padding(12.dp))
                        Text(c.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text("EPSG:${c.epsg}", Modifier.padding(end = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text(
                when {
                    epsg == null -> stringResource(R.string.crs_pick)
                    !hasSample -> stringResource(R.string.crs_no_sample)
                    place == null -> stringResource(R.string.crs_out_of_range)
                    else -> stringResource(R.string.crs_place, "${CoordinateFormat.decimal(place.lat, 6)}, ${CoordinateFormat.decimal(place.lon, 6)}")
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (epsg != null && hasSample && place == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
                TextButton(
                    enabled = epsg != null && (!hasSample || place != null),
                    onClick = { epsg?.let(onUse) }, modifier = Modifier.testTag("crs_use"),
                ) { Text(stringResource(R.string.action_continue)) }
            }
        }
    }
}

// ---- identify ----

/** Attributes of the overlay features under the finger. */
@Composable
internal fun OverlayInfoDialog(hits: List<OverlayHit>, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.overlay_info_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("overlay_info"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                hits.forEachIndexed { i, hit ->
                    if (i > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Text(hit.overlayName, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    if (hit.attributes.isEmpty()) Text(stringResource(R.string.overlay_info_none), style = MaterialTheme.typography.bodyMedium)
                    hit.attributes.forEach { (key, value) ->
                        Column {
                            Text(key, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(value, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) } },
    )
}
