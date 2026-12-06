package app.map123

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddLocationAlt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.material.icons.outlined.PinDrop
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.map123.core.designsystem.HairlineBorder
import app.map123.core.designsystem.NumberType
import app.map123.core.designsystem.Tokens
import app.map123.core.model.GeometryType
import app.map123.core.model.LatLon
import app.map123.feature.collect.CollectState
import kotlin.math.hypot

/** How a typed coordinate was read: the reading in decimal degrees and in UTM, or why it could not be read. */
@Composable
private fun Reading(text: String, at: LatLon?, prefs: AppPrefs, modifier: Modifier = Modifier) {
    if (text.isBlank()) return
    Column(modifier.testTag("find_preview")) {
        if (at == null) {
            Text(stringResource(R.string.find_invalid), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        } else {
            Text(stringResource(R.string.find_read_as), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(formatPosition(at.lat, at.lon, prefs.copy(coords = CoordFormat.DECIMAL)), style = NumberType.coordMedium)
            Text(formatPosition(at.lat, at.lon, prefs.copy(coords = CoordFormat.UTM)), style = NumberType.coordMedium)
        }
    }
}

/** Wheel tool "Find coordinate": type it in any format the app reads, see how it was read, go there. */
@Composable
internal fun FindCoordinateDialog(onGo: (LatLon, String) -> Unit, onClose: () -> Unit) {
    val prefs = LocalPrefs.current
    var text by rememberSaveable { mutableStateOf("") }
    val at = remember(text, prefs) { parsePosition(text, prefs) }
    val go = { at?.let { onGo(it, text.trim()) } }
    // Full-window, with the card centred and kept above the keyboard.
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().imePadding().padding(24.dp), contentAlignment = Alignment.Center) {
        Surface(Modifier.widthIn(max = 520.dp).testTag("find_dialog"), shape = RoundedCornerShape(12.dp), color = Color(Tokens.surface), border = HairlineBorder) {
            Column(Modifier.padding(20.dp)) {
                Text(stringResource(R.string.tool_find_coord), style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth().padding(top = 12.dp).testTag("find_query"),
                    placeholder = { Text(stringResource(R.string.find_hint)) }, leadingIcon = { Icon(Icons.Outlined.PinDrop, null) }, singleLine = true,
                    textStyle = NumberType.coordMedium,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { go() }),
                )
                Reading(text, at, prefs, Modifier.padding(top = 10.dp))
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.End) {
                    TextButton(onClose) { Text(stringResource(R.string.action_cancel)) }
                    Button({ go() }, enabled = at != null, modifier = Modifier.testTag("find_go")) { Text(stringResource(R.string.find_go)) }
                }
            }
        }
        }
    }
}

/** Docked below the map on a found coordinate: walk there, see it in AR, keep it as a point, copy it. */
@Composable
internal fun PinCard(
    pin: LatLon, label: String, canSave: Boolean,
    onStakeout: () -> Unit, onAr: () -> Unit, onSave: () -> Unit, onCopy: () -> Unit, onClose: () -> Unit,
) {
    val prefs = LocalPrefs.current
    Surface(Modifier.fillMaxWidth().testTag("pin_card"), color = Color(Tokens.surface), border = HairlineBorder) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.PinDrop, null, tint = Color(Tokens.mapAccent))
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(formatPosition(pin.lat, pin.lon, prefs), style = NumberType.coordMedium, maxLines = 1)
                }
                IconButton(onClose, Modifier.testTag("pin_close")) { Icon(Icons.Outlined.Close, stringResource(R.string.action_close)) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp, end = 12.dp), Arrangement.spacedBy(8.dp)) {
                Button(onStakeout, Modifier.testTag("pin_stake")) { Icon(Icons.Outlined.Navigation, null, Modifier.size(18.dp)); Text(stringResource(R.string.pin_stake), Modifier.padding(start = 6.dp)) }
                OutlinedButton(onAr, Modifier.testTag("pin_ar")) { Icon(Icons.Outlined.ViewInAr, null, Modifier.size(18.dp)); Text(stringResource(R.string.pin_ar), Modifier.padding(start = 6.dp)) }
                OutlinedButton(onSave, Modifier.testTag("pin_save"), enabled = canSave) {
                    Icon(Icons.Outlined.AddLocationAlt, null, Modifier.size(18.dp)); Text(stringResource(R.string.pin_save), Modifier.padding(start = 6.dp))
                }
                OutlinedButton(onCopy, Modifier.testTag("pin_copy")) { Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)); Text(stringResource(R.string.pin_copy), Modifier.padding(start = 6.dp)) }
            }
            if (!canSave) {
                Text(
                    stringResource(R.string.pin_save_hint), Modifier.padding(top = 4.dp, end = 12.dp).testTag("pin_save_hint"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** A project feature as a destination: its vertex nearest to the phone, and how far that is. */
internal data class Destination(val found: FoundFeature, val target: StakeTarget, val distance: Double?, val line: Boolean)

internal fun destinations(state: CollectState, query: String, here: LatLon?): List<Destination> {
    val list = searchFeatures(state, query, null, FeatureSort.NAME).mapNotNull { f ->
        val feature = state.features[f.ref.layer]?.firstOrNull { it.meta.uuid == f.ref.feature } ?: return@mapNotNull null
        val vs = feature.orderedVertices().ifEmpty { return@mapNotNull null }
        val i = nearestVertex(vs.map { LatLon(it.lat, it.lon) }, here)
        val d = here?.let { enu(it, LatLon(vs[i].lat, vs[i].lon)).let { p -> hypot(p.e, p.n) } }
        Destination(f, stakeTarget(f.layer, feature, vs[i]), d, feature.geometryType != GeometryType.POINT && vs.size >= 2)
    }
    return if (here == null) list else list.sortedBy { it.distance }
}

/** Wheel tool "Navigate to": a project feature, a typed coordinate or the map centre, then stakeout or AR. */
@Composable
internal fun NavigateToDialog(
    state: CollectState, here: LatLon?, mapCentre: LatLon?,
    onStakeout: (StakeTarget) -> Unit, onAr: (ArRequest) -> Unit, onClose: () -> Unit,
) {
    val prefs = LocalPrefs.current
    var tab by rememberSaveable { mutableIntStateOf(if (state.features.values.any { it.isNotEmpty() }) 0 else 1) }
    var query by rememberSaveable { mutableStateOf("") }
    var coord by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val list = remember(state, query, here) { destinations(state, query, here) }
    val chosen = list.firstOrNull { it.found.ref.feature == picked }
    val typed = remember(coord, prefs) { parsePosition(coord, prefs) }
    val target: StakeTarget? = when (tab) {
        0 -> chosen?.target
        1 -> typed?.let { StakeTarget(coord.trim(), it.lat, it.lon) }
        else -> mapCentre?.let { StakeTarget(formatPosition(it.lat, it.lon, prefs), it.lat, it.lon) }
    }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("nav_screen"), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().imePadding()) {
                ScreenTopBar(stringResource(R.string.tool_navigate), onClose, "nav_close")
                TabRow(tab) {
                    listOf(R.string.nav_tab_feature to "feature", R.string.nav_tab_coord to "coord", R.string.nav_tab_centre to "centre").forEachIndexed { i, (label, tag) ->
                        Tab(tab == i, { tab = i }, Modifier.testTag("nav_tab_$tag"), text = { Text(stringResource(label), maxLines = 1) })
                    }
                }
                Column(Modifier.weight(1f)) {
                    when (tab) {
                        0 -> {
                            OutlinedTextField(
                                query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("nav_query"),
                                placeholder = { Text(stringResource(R.string.search_hint)) }, leadingIcon = { Icon(Icons.Outlined.Search, null) }, singleLine = true,
                            )
                            if (list.isEmpty()) Text(stringResource(R.string.nav_empty), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            LazyColumn(Modifier.weight(1f)) {
                                items(list, key = { it.found.ref.layer + "/" + it.found.ref.feature }) { d ->
                                    val name = d.found.name.ifEmpty { stringResource(R.string.search_unnamed) }
                                    ListItem(
                                        headlineContent = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        supportingContent = { Text(d.found.layer.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        leadingContent = { Icon(if (d.line) Icons.Outlined.Route else Icons.Outlined.PinDrop, null) },
                                        trailingContent = { d.distance?.let { Text(arDistance(it, prefs.units), style = NumberType.coordMedium) } },
                                        colors = ListItemDefaults.colors(containerColor = if (picked == d.found.ref.feature) Color(Tokens.primaryContainer) else MaterialTheme.colorScheme.background),
                                        modifier = Modifier.clickable { picked = d.found.ref.feature }.testTag("nav_item_$name"),
                                    )
                                }
                            }
                        }
                        1 -> Column(Modifier.padding(16.dp)) {
                            OutlinedTextField(
                                coord, { coord = it }, Modifier.fillMaxWidth().testTag("nav_coord"),
                                placeholder = { Text(stringResource(R.string.find_hint)) }, leadingIcon = { Icon(Icons.Outlined.PinDrop, null) }, singleLine = true,
                                textStyle = NumberType.coordMedium,
                            )
                            Reading(coord, typed, prefs, Modifier.padding(top = 10.dp))
                        }
                        else -> Column(Modifier.padding(16.dp)) {
                            Text(stringResource(R.string.nav_centre_hint), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            mapCentre?.let { Text(formatPosition(it.lat, it.lon, prefs), Modifier.testTag("nav_centre"), style = NumberType.coordMedium) }
                        }
                    }
                }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    if (tab == 0 && chosen?.line == true) {
                        OutlinedButton({ onAr(ArRequest(null, "f:${chosen.found.ref.feature}")) }, Modifier.testTag("nav_follow")) {
                            Icon(Icons.Outlined.Route, null, Modifier.size(18.dp)); Text(stringResource(R.string.ar_follow), Modifier.padding(start = 6.dp))
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    OutlinedButton({ target?.let { onAr(ArRequest(it, null)) } }, enabled = target != null, modifier = Modifier.testTag("nav_ar")) {
                        Icon(Icons.Outlined.ViewInAr, null, Modifier.size(18.dp)); Text(stringResource(R.string.nav_ar), Modifier.padding(start = 6.dp))
                    }
                    Button({ target?.let(onStakeout) }, enabled = target != null, modifier = Modifier.testTag("nav_stake")) {
                        Icon(Icons.Outlined.Navigation, null, Modifier.size(18.dp)); Text(stringResource(R.string.nav_stake), Modifier.padding(start = 6.dp))
                    }
                }
            }
        }
    }
}
