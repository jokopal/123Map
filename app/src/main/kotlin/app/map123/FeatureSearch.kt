package app.map123

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.material.icons.outlined.PinDrop
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.map123.core.model.LatLon
import app.map123.core.model.Layer
import app.map123.feature.collect.CollectState
import app.map123.feature.collect.FeatureRef

/** A feature in the list; [found] is the remark or attribute that matched when the name did not. */
internal data class FoundFeature(val ref: FeatureRef, val layer: Layer, val name: String, val found: String?, val updatedAt: Long, val points: List<LatLon>)

internal enum class FeatureSort { NAME, NEWEST }

/** Every word of [query] must appear in the name, the remarks or an attribute value. */
internal fun searchFeatures(state: CollectState, query: String, layerUuid: String?, sort: FeatureSort): List<FoundFeature> {
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val found = ArrayList<FoundFeature>()
    for (layer in state.layers) {
        if (layerUuid != null && layer.meta.uuid != layerUuid) continue
        val names = state.fields[layer.meta.uuid].orEmpty().filter { !it.type.isMedia }.associate { it.meta.uuid to it.name }
        for (f in state.features[layer.meta.uuid].orEmpty()) {
            val texts = listOf(f.name, f.remarks) + f.attributes.filter { it.fieldUuid in names }.map { it.value }
            if (!words.all { w -> texts.any { w in it.lowercase() } }) continue
            val why = words.firstOrNull { it !in f.name.lowercase() }?.let { w ->
                f.attributes.firstOrNull { it.fieldUuid in names && w in it.value.lowercase() }?.let { "${names[it.fieldUuid]}: ${it.value}" } ?: f.remarks
            }
            found += FoundFeature(FeatureRef(layer.meta.uuid, f.meta.uuid), layer, f.name, why, f.meta.updatedAt, f.orderedVertices().map { it.toLatLon() })
        }
    }
    return when (sort) {
        FeatureSort.NAME -> found.map { NaturalOrder.key(it.name) to it }.sortedWith { a, b -> NaturalOrder.compareKeys(a.first, b.first) }.map { it.second }
        FeatureSort.NEWEST -> found.sortedByDescending { it.updatedAt }
    }
}

/** "P2" before "P10". */
internal object NaturalOrder : Comparator<String> {
    private val parts = Regex("\\d+|\\D+")

    /** Split once per name, not once per comparison. */
    fun key(s: String): List<String> = parts.findAll(s.lowercase()).map { it.value }.toList()

    override fun compare(a: String, b: String): Int = compareKeys(key(a), key(b))

    fun compareKeys(x: List<String>, y: List<String>): Int {
        for (i in 0 until minOf(x.size, y.size)) {
            val c = if (x[i][0] in '0'..'9' && y[i][0] in '0'..'9') x[i].toBigInteger().compareTo(y[i].toBigInteger()) else x[i].compareTo(y[i])
            if (c != 0) return c
        }
        return x.size - y.size
    }
}

/** "lat, lon" in decimal degrees typed into the search box; null for anything else. */
internal fun parseLatLon(text: String): LatLon? {
    val m = Regex("""\s*(-?\d{1,2}(?:\.\d+)?)\s*[,; ]\s*(-?\d{1,3}(?:\.\d+)?)\s*""").matchEntire(text) ?: return null
    val lat = m.groupValues[1].toDouble()
    val lon = m.groupValues[2].toDouble()
    return if (lat in -90.0..90.0 && lon in -180.0..180.0) LatLon(lat, lon) else null
}

/** Feature list of the project (S07): search, filter by layer, sort, zoom to, open. */
@Composable
internal fun FeatureSearchScreen(state: CollectState, onOpen: (FeatureRef) -> Unit, onGoTo: (List<LatLon>) -> Unit, onClose: () -> Unit, onStakeout: (StakeTarget) -> Unit = {}) {
    val prefs = LocalPrefs.current
    var query by rememberSaveable { mutableStateOf("") }
    var layer by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf(FeatureSort.NAME) }
    val found = remember(state.layers, state.features, state.fields, query, layer, sort) { searchFeatures(state, query, layer, sort) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("search_screen"), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().imePadding()) {
                FormBar(stringResource(R.string.search_title), onClose)
                OutlinedTextField(
                    query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("search_query"),
                    placeholder = { Text(stringResource(R.string.search_hint)) }, leadingIcon = { Icon(Icons.Outlined.Search, null) }, singleLine = true,
                )
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        sort == FeatureSort.NEWEST, { sort = if (sort == FeatureSort.NAME) FeatureSort.NEWEST else FeatureSort.NAME },
                        { Text(stringResource(R.string.search_newest)) }, Modifier.testTag("search_newest"),
                    )
                    state.layers.forEach { l ->
                        val id = l.meta.uuid
                        FilterChip(layer == id, { layer = if (layer == id) null else id }, { Text(l.name, maxLines = 1) }, Modifier.testTag("search_layer_${l.name}"))
                    }
                }
                parsePosition(query, prefs)?.let { at ->
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.search_go_to, query.trim())) },
                        leadingContent = { Icon(Icons.Outlined.PinDrop, null) },
                        trailingContent = {
                            IconButton({ onStakeout(StakeTarget(query.trim(), at.lat, at.lon)) }, Modifier.testTag("search_stake")) { Icon(Icons.Outlined.Navigation, stringResource(R.string.stakeout)) }
                        },
                        modifier = Modifier.clickable { onGoTo(listOf(at)) }.testTag("search_go_to"),
                    )
                }
                Text(
                    pluralStringResource(R.plurals.search_count, found.size, found.size), Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("search_count"),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyColumn(Modifier.weight(1f).navigationBarsPadding()) {
                    items(found, key = { it.ref.layer + "/" + it.ref.feature }) { f ->
                        ListItem(
                            headlineContent = { Text(f.name.ifEmpty { stringResource(R.string.search_unnamed) }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(f.layer.name + (f.found?.let { " · $it" } ?: ""), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailingContent = {
                                IconButton({ onGoTo(f.points) }, enabled = f.points.isNotEmpty(), modifier = Modifier.testTag("search_zoom_${f.name}")) {
                                    Icon(Icons.Outlined.CenterFocusStrong, stringResource(R.string.search_zoom))
                                }
                            },
                            modifier = Modifier.clickable { onOpen(f.ref) }.testTag("search_item_${f.name}"),
                        )
                    }
                }
            }
        }
    }
}
