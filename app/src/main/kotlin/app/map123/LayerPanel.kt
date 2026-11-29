package app.map123

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.map123.core.designsystem.HairlineBorder
import app.map123.core.designsystem.Tokens
import app.map123.feature.map.Bounds
import app.map123.feature.map.DownloadState
import app.map123.feature.map.DownloadStatus
import app.map123.feature.map.MapLayers
import app.map123.feature.map.MapSource
import app.map123.feature.map.SourceKind
import java.text.NumberFormat
import kotlin.math.roundToInt

/** Everything the panel can ask for; MainActivity wires these to the repository and the map. */
data class LayerPanelActions(
    val onClose: () -> Unit = {},
    val onSelectBasemap: (String) -> Unit = {},
    val onRemoveSource: (String) -> Unit = {},
    val onDownload: (MapSource) -> Unit = {},
    val onZoomTo: (Bounds) -> Unit = {},
    val onOverlayVisible: (String, Boolean) -> Unit = { _, _ -> },
    val onOverlayOpacity: (String, Float, Boolean) -> Unit = { _, _, _ -> },
    val onOverlayColor: (String, Int) -> Unit = { _, _ -> },
    val onMoveOverlay: (String, Int) -> Unit = { _, _ -> },
    val onRemoveOverlay: (String) -> Unit = {},
    val onImport: () -> Unit = {},
    val onAddOnline: () -> Unit = {},
    val onCancelDownload: () -> Unit = {},
    val onResumeDownload: () -> Unit = {},
    val onDismissDownload: () -> Unit = {},
)

@Composable
fun LayerPanel(layers: MapLayers, download: DownloadState?, actions: LayerPanelActions, dataSection: @Composable () -> Unit = {}) {
    Dialog(onDismissRequest = actions.onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("layer_panel"), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().background(Color(Tokens.topBar)).statusBarsPadding().height(56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = actions.onClose) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back), tint = Color(Tokens.onTopBar))
                    }
                    Text(stringResource(R.string.layers_title), color = Color(Tokens.onTopBar), style = MaterialTheme.typography.titleLarge)
                }
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(vertical = 8.dp),
                ) {
                    download?.let { DownloadCard(it, actions) }
                    dataSection()
                    SectionTitle(stringResource(R.string.layers_overlays))
                    if (layers.overlays.isEmpty() && layers.vectors.isEmpty()) {
                        Text(
                            stringResource(R.string.layers_no_overlays),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    // Top of the list = drawn on top, like every GIS layer panel. Vectors lie above all rasters.
                    layers.vectors.asReversed().forEachIndexed { i, v ->
                        OverlayRow(
                            v.id, v.name, v.visible, v.opacity, v.bounds, canMoveUp = i > 0, canMoveDown = i < layers.vectors.lastIndex, actions,
                            color = v.color,
                        )
                    }
                    layers.overlays.asReversed().forEachIndexed { i, o ->
                        OverlayRow(
                            o.source.id, o.source.name, o.visible, o.opacity, o.source.bounds,
                            canMoveUp = i > 0, canMoveDown = i < layers.overlays.lastIndex, actions,
                        )
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    SectionTitle(stringResource(R.string.layers_basemap))
                    layers.sources.forEach { s -> BasemapRow(s, selected = s.id == layers.basemap.id, actions) }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = actions.onImport, modifier = Modifier.fillMaxWidth().testTag("layers_import")) {
                            Icon(Icons.Outlined.UploadFile, null)
                            Text(stringResource(R.string.action_import_file), Modifier.padding(start = 8.dp))
                        }
                        OutlinedButton(onClick = actions.onAddOnline, modifier = Modifier.fillMaxWidth().testTag("layers_add_online")) {
                            Icon(Icons.Outlined.Public, null)
                            Text(stringResource(R.string.action_add_online), Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun BasemapRow(s: MapSource, selected: Boolean, actions: LayerPanelActions) {
    Row(
        Modifier.fillMaxWidth().clickable { actions.onSelectBasemap(s.id) }.padding(start = 4.dp, end = 4.dp).testTag("basemap_${s.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (s.kind == SourceKind.NONE) stringResource(R.string.basemap_none) else s.name,
                style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val note = when {
                s.kind == SourceKind.OSM -> stringResource(R.string.basemap_osm_note)
                s.kind.isFile -> stringResource(R.string.source_kind_offline) + " · ${s.kind.name}"
                s.kind.isOnline -> stringResource(R.string.source_kind_online) + " · ${s.kind.name}"
                else -> null
            }
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (s.kind.canDownload) {
            IconButton(onClick = { actions.onDownload(s) }, Modifier.testTag("download_${s.id}")) {
                Icon(Icons.Outlined.Download, stringResource(R.string.action_download_area))
            }
        }
        s.bounds?.let { b ->
            IconButton(onClick = { actions.onZoomTo(b) }) { Icon(Icons.Outlined.ZoomOutMap, stringResource(R.string.action_zoom_to_layer)) }
        }
        if (s.id != MapLayers.OSM_ID && s.id != MapLayers.NONE_ID) {
            IconButton(onClick = { actions.onRemoveSource(s.id) }, Modifier.testTag("remove_${s.id}")) {
                Icon(Icons.Outlined.Delete, stringResource(R.string.action_remove))
            }
        }
    }
}

@Composable
private fun OverlayRow(
    id: String,
    name: String,
    visible: Boolean,
    opacity: Float,
    bounds: Bounds?,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    actions: LayerPanelActions,
    color: Int? = null,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp).testTag("overlay_$id")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = visible,
                onCheckedChange = { actions.onOverlayVisible(id, it) },
                modifier = Modifier.testTag("overlay_visible_$id"),
            )
            if (color != null) ColorPick(id, color) { actions.onOverlayColor(id, it) }
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(onClick = { actions.onMoveOverlay(id, +1) }, enabled = canMoveUp, modifier = Modifier.testTag("overlay_up_$id")) {
                Icon(Icons.Outlined.ArrowUpward, stringResource(R.string.action_move_up))
            }
            IconButton(onClick = { actions.onMoveOverlay(id, -1) }, enabled = canMoveDown, modifier = Modifier.testTag("overlay_down_$id")) {
                Icon(Icons.Outlined.ArrowDownward, stringResource(R.string.action_move_down))
            }
            if (bounds != null) {
                IconButton(onClick = { actions.onZoomTo(bounds) }, modifier = Modifier.testTag("overlay_zoom_$id")) { Icon(Icons.Outlined.ZoomOutMap, stringResource(R.string.action_zoom_to_layer)) }
            }
            IconButton(onClick = { actions.onRemoveOverlay(id) }, modifier = Modifier.testTag("overlay_remove_$id")) {
                Icon(Icons.Outlined.Delete, stringResource(R.string.action_remove))
            }
        }
        // Local value while dragging: the map follows live, the file is written once on release.
        var value by remember(id, opacity) { mutableFloatStateOf(opacity) }
        Row(Modifier.padding(start = 16.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.opacity_label, (value * 100).roundToInt()),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(end = 12.dp),
            )
            Slider(
                value = value,
                onValueChange = { value = it; actions.onOverlayOpacity(id, it, false) },
                onValueChangeFinished = { actions.onOverlayOpacity(id, value, true) },
                modifier = Modifier.weight(1f).testTag("overlay_opacity_$id"),
            )
        }
    }
}

/** Colour of a vector overlay, from the project layer palette. */
@Composable
private fun ColorPick(id: String, color: Int, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.action_layer_color)
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag("overlay_color_$id").semantics { contentDescription = label }) {
            Box(Modifier.size(18.dp).background(Color(color), CircleShape).border(HairlineBorder, CircleShape))
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            Row(Modifier.padding(horizontal = 8.dp)) {
                LAYER_COLORS.forEachIndexed { i, c ->
                    Box(
                        Modifier.size(36.dp).padding(4.dp).background(Color(c), CircleShape).border(HairlineBorder, CircleShape)
                            .clickable { open = false; onPick(c) }.testTag("overlay_color_${id}_$i"),
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadCard(d: DownloadState, actions: LayerPanelActions) {
    val n = NumberFormat.getIntegerInstance()
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("download_card")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                when (d.status) {
                    DownloadStatus.RUNNING -> stringResource(R.string.download_running, d.request.name)
                    DownloadStatus.DONE -> stringResource(R.string.download_done, d.request.name)
                    DownloadStatus.CANCELLED -> stringResource(R.string.download_cancelled)
                    DownloadStatus.FAILED -> stringResource(R.string.download_failed)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            LinearProgressIndicator(progress = { d.progress.fraction }, modifier = Modifier.fillMaxWidth())
            Text(
                stringResource(R.string.download_progress, n.format(d.progress.done), n.format(d.progress.total)) +
                    if (d.progress.failed > 0) " · " + stringResource(R.string.download_failed_tiles, n.format(d.progress.failed)) else "",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                when (d.status) {
                    DownloadStatus.RUNNING -> TextButton(onClick = actions.onCancelDownload) { Text(stringResource(R.string.action_cancel)) }
                    DownloadStatus.DONE -> TextButton(onClick = actions.onDismissDownload) { Text(stringResource(R.string.action_close)) }
                    DownloadStatus.CANCELLED, DownloadStatus.FAILED -> {
                        TextButton(onClick = actions.onDismissDownload) { Text(stringResource(R.string.action_remove)) }
                        TextButton(onClick = actions.onResumeDownload) { Text(stringResource(R.string.action_resume)) }
                    }
                }
            }
        }
    }
}
