package app.map123

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Functions
import androidx.compose.material.icons.outlined.GpsFixed
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.map123.core.designsystem.HairlineBorder
import app.map123.core.designsystem.MapControlShape
import app.map123.core.designsystem.Tokens
import app.map123.core.geo.Geodesy
import app.map123.core.model.Feature
import app.map123.core.model.GeometryType
import app.map123.feature.collect.CollectState
import java.util.Locale

data class CollectActions(
    val onLayer: (String) -> Unit = {},
    val onGnss: () -> Unit = {},
    val onAverage: () -> Unit = {},
    val onAverageUse: () -> Unit = {},
    val onAverageCancel: () -> Unit = {},
    val onStream: () -> Unit = {},
    val onTapMode: () -> Unit = {},
    val onUndo: () -> Unit = {},
    val onFinish: () -> Unit = {},
    val onDiscard: () -> Unit = {},
    val onSettings: () -> Unit = {},
    val onClose: () -> Unit = {},
)

internal fun formatLength(m: Double): String =
    if (m < 1000) String.format(Locale.ROOT, "%.2f m", m) else String.format(Locale.ROOT, "%.3f km", m / 1000)

internal fun formatArea(m2: Double): String =
    if (m2 < 10_000) String.format(Locale.ROOT, "%.2f m²", m2) else String.format(Locale.ROOT, "%.4f ha", m2 / 10_000)

/** Length of a line; area and perimeter of a polygon. */
internal fun measure(f: Feature): String? {
    val p = f.orderedVertices().map { it.toLatLon() }
    return when (f.geometryType) {
        GeometryType.POINT -> null
        GeometryType.LINE -> if (p.size < 2) null else formatLength(Geodesy.length(p))
        GeometryType.POLYGON -> when {
            p.size < 2 -> null
            p.size == 2 -> formatLength(Geodesy.length(p))
            else -> formatArea(Geodesy.area(p)) + " · " + formatLength(Geodesy.length(p, closed = true))
        }
    }
}

/** Docked recording panel; takes the place of the tool wheel while collecting. */
@Composable
fun CollectPanel(state: CollectState, tapMode: Boolean, actions: CollectActions, modifier: Modifier = Modifier) {
    val layer = state.activeLayer ?: return
    val open = state.open
    Surface(modifier.fillMaxWidth().testTag("collect_panel"), color = Color(Tokens.surface), border = HairlineBorder) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LayerPicker(state, actions.onLayer, Modifier.weight(1f))
                IconButton(onClick = actions.onSettings) { Icon(Icons.Outlined.Tune, stringResource(R.string.collect_settings)) }
                IconButton(onClick = actions.onUndo, enabled = state.canUndo, modifier = Modifier.testTag("collect_undo")) {
                    Icon(Icons.AutoMirrored.Outlined.Undo, stringResource(R.string.action_undo))
                }
                IconButton(onClick = actions.onClose, modifier = Modifier.testTag("collect_close")) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.action_close))
                }
            }
            state.averaging?.let { a ->
                LinearProgressIndicator(progress = { a.fraction }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val sd = a.sdHorizontal?.let { String.format(Locale.ROOT, " · σH %.3f m", it) } ?: ""
                    Text(
                        stringResource(R.string.averaging_progress, a.accepted) + sd +
                            if (a.rejected > 0) " · " + stringResource(R.string.averaging_rejected, a.rejected) else "",
                        Modifier.weight(1f).testTag("averaging_text"), style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = actions.onAverageCancel) { Text(stringResource(R.string.action_cancel)) }
                    TextButton(onClick = actions.onAverageUse, enabled = a.accepted > 0) { Text(stringResource(R.string.averaging_use)) }
                }
            }
            if (open != null) {
                Text(
                    stringResource(R.string.collect_vertices, open.vertices.size) + (measure(open)?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("collect_summary"),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val point = layer.geometryType == GeometryType.POINT
                val averaging = state.averaging != null
                PanelButton(
                    Icons.Outlined.GpsFixed, stringResource(if (point) R.string.collect_gnss_point else R.string.collect_gnss_vertex),
                    "collect_gnss", actions.onGnss, enabled = !averaging, primary = true,
                )
                PanelButton(Icons.Outlined.Functions, stringResource(R.string.collect_average), "collect_average", actions.onAverage, enabled = !averaging && !state.streaming)
                if (!point) {
                    PanelButton(Icons.Outlined.Route, stringResource(R.string.collect_stream), "collect_stream", actions.onStream, selected = state.streaming, enabled = !averaging)
                }
                PanelButton(Icons.Outlined.TouchApp, stringResource(R.string.collect_tap), "collect_tap", actions.onTapMode, selected = tapMode)
                if (open != null) {
                    PanelButton(Icons.Outlined.DeleteOutline, stringResource(R.string.collect_discard), "collect_discard", actions.onDiscard)
                    PanelButton(Icons.Outlined.Check, stringResource(R.string.collect_finish), "collect_finish", actions.onFinish, primary = true, enabled = open.isGeometryComplete())
                }
            }
        }
    }
}

@Composable
private fun LayerPicker(state: CollectState, onLayer: (String) -> Unit, modifier: Modifier) {
    val layer = state.activeLayer ?: return
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.clip(MapControlShape).clickable { expanded = true }.heightIn(min = 48.dp).padding(horizontal = 8.dp).testTag("collect_layer"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(14.dp).background(Color(layer.color), CircleShape).border(HairlineBorder, CircleShape))
            Text(layer.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Outlined.ArrowDropDown, stringResource(R.string.collect_pick_layer))
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            state.layers.forEach { l ->
                DropdownMenuItem(
                    text = { Text(l.name + " · " + geometryName(l.geometryType)) },
                    leadingIcon = { Box(Modifier.size(14.dp).background(Color(l.color), CircleShape)) },
                    onClick = { expanded = false; onLayer(l.meta.uuid) },
                )
            }
        }
    }
}

@Composable
internal fun geometryName(t: GeometryType): String = stringResource(
    when (t) {
        GeometryType.POINT -> R.string.geometry_point
        GeometryType.LINE -> R.string.geometry_line
        GeometryType.POLYGON -> R.string.geometry_polygon
    },
)

@Composable
private fun RowScope.PanelButton(
    icon: ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    primary: Boolean = false,
    enabled: Boolean = true,
) {
    val container = when {
        !enabled -> Color(Tokens.stripSurface)
        primary -> Color(Tokens.primary)
        selected -> Color(Tokens.secondary)
        else -> Color(Tokens.surface)
    }
    val content = when {
        !enabled -> Color(Tokens.outline)
        primary -> Color(Tokens.onPrimary)
        else -> Color(Tokens.onSurface)
    }
    Surface(
        onClick = onClick, enabled = enabled, shape = MapControlShape, color = container, contentColor = content, border = HairlineBorder,
        modifier = Modifier.weight(1f).testTag(tag),
    ) {
        Column(
            Modifier.heightIn(min = 56.dp).padding(horizontal = 2.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, null, Modifier.size(22.dp))
            Text(label, fontSize = 10.sp, lineHeight = 12.sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** One-line prompt while the next map tap has a special meaning (move or insert a vertex). */
@Composable
fun MapPrompt(text: String, onCancel: () -> Unit) {
    Surface(Modifier.fillMaxWidth().testTag("map_prompt"), color = Color(Tokens.primaryContainer), contentColor = Color(Tokens.onPrimaryContainer), border = HairlineBorder) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
        }
    }
}
