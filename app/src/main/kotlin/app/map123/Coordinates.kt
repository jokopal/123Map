package app.map123

import app.map123.core.designsystem.PositionPlate
import app.map123.core.designsystem.PositionRow
import kotlin.math.abs
import app.map123.gnss.nmea.PositionState
import app.map123.feature.map.GridCrs
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.map123.core.geo.CoordinateFormat
import app.map123.core.geo.Crs
import app.map123.core.model.LatLon
import java.util.Locale

/** How coordinates are printed (K-02, U-02). Storage stays WGS84. */
enum class CoordFormat { DECIMAL, DMS, UTM, CRS }

/** A position as the user wants it; a projection that does not reach it falls back to decimal degrees. */
internal fun formatPosition(lat: Double, lon: Double, prefs: AppPrefs): String {
    val decimal = "${CoordinateFormat.decimal(lat, 8)}, ${CoordinateFormat.decimal(lon, 8)}"
    if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return decimal
    return when (prefs.coords) {
        CoordFormat.DECIMAL -> decimal
        CoordFormat.DMS -> "${CoordinateFormat.dms(lat, true, 4)}  ${CoordinateFormat.dms(lon, false, 4)}"
        CoordFormat.UTM -> {
            val epsg = Crs.utmZoneFor(lat, lon)
            Crs.fromWgs84(epsg, lat, lon)?.let { "${epsg % 100}${if (epsg >= UTM_SOUTH) "S" else "N"}  ${metres(it.x)} E  ${metres(it.y)} N" } ?: decimal
        }
        CoordFormat.CRS -> {
            val def = Crs.byEpsg(prefs.epsg)
            val xy = Crs.fromWgs84(prefs.epsg, lat, lon)
            when {
                def == null || xy == null -> decimal
                def.geographic -> "${CoordinateFormat.decimal(xy.y, 8)}, ${CoordinateFormat.decimal(xy.x, 8)}"
                else -> "${metres(xy.x)} E  ${metres(xy.y)} N"
            }
        }
    }
}

/**
 * The header line under the GNSS readings: the position as the user prints coordinates, then the height above
 * mean sea level, or the ellipsoidal height when no geoid gives one. [msl] and [ellipsoid] take the metres. Null
 * without a position.
 */
internal fun PositionState.liveLine(prefs: AppPrefs, msl: String, ellipsoid: String): String? {
    val lat = lat ?: return null
    val lon = lon ?: return null
    if (!hasPosition) return null
    val height = altitudeMsl?.let { msl.format(metres(it)) } ?: ellipsoidHeight?.let { ellipsoid.format(metres(it)) }
    return listOfNotNull(formatPosition(lat, lon, prefs), height).joinToString("  ·  ")
}

/**
 * The header's position plate: the coordinate system, two axes in the user's format and the height (Z). Geographic
 * values carry their hemisphere as the axis, so no minus sign; null without a position.
 */
internal fun PositionState.plate(prefs: AppPrefs, msl: String, ellipsoid: String): PositionPlate? {
    val lat = lat ?: return null
    val lon = lon ?: return null
    if (!hasPosition || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
    fun degrees(v: Double, isLat: Boolean, dms: Boolean): PositionRow =
        if (dms) CoordinateFormat.dms(v, isLat, 4).let { PositionRow(it.takeLast(1), it.dropLast(2)) }
        else PositionRow(if (isLat) (if (v < 0) "S" else "N") else (if (v < 0) "W" else "E"), CoordinateFormat.decimal(abs(v), 8))
    fun metric(x: Double, y: Double) = listOf(PositionRow("E", metres(x)), PositionRow("N", metres(y)))
    val wgs84 = "WGS84" to listOf(degrees(lat, true, false), degrees(lon, false, false))
    val (system, rows) = when (prefs.coords) {
        CoordFormat.DECIMAL -> wgs84
        CoordFormat.DMS -> "WGS84" to listOf(degrees(lat, true, true), degrees(lon, false, true))
        CoordFormat.UTM -> {
            val epsg = Crs.utmZoneFor(lat, lon)
            Crs.fromWgs84(epsg, lat, lon)?.let { "UTM ${epsg % 100}${if (epsg >= UTM_SOUTH) "S" else "N"}" to metric(it.x, it.y) } ?: wgs84
        }
        CoordFormat.CRS -> {
            val def = Crs.byEpsg(prefs.epsg)
            val xy = Crs.fromWgs84(prefs.epsg, lat, lon)
            when {
                def == null || xy == null -> wgs84
                def.geographic -> "EPSG ${prefs.epsg}" to listOf(degrees(xy.y, true, false), degrees(xy.x, false, false))
                else -> "EPSG ${prefs.epsg}" to metric(xy.x, xy.y)
            }
        }
    }
    val height = altitudeMsl?.let { msl.format(metres(it)) } ?: ellipsoidHeight?.let { ellipsoid.format(metres(it)) }
    return PositionPlate(system, rows + listOfNotNull(height?.let { PositionRow("Z", it) }))
}

private const val UTM_SOUTH = 32700

private fun metres(v: Double) = String.format(Locale.ROOT, "%.3f", v)

private val UTM_TEXT = Regex("""\s*(\d{1,2})\s*([NSns])[\s,]+(\d+(?:\.\d+)?)\s*[Ee]?[\s,]+(\d+(?:\.\d+)?)\s*[Nn]?\s*""")
private val XY_TEXT = Regex("""\s*(-?\d+(?:\.\d+)?)\s*[Ee]?[\s,;]+(-?\d+(?:\.\d+)?)\s*[Nn]?\s*""")
private val DMS_TEXT = Regex("""(\d{1,3})\s*[°\s]\s*(\d{1,2})\s*['′\s]\s*(\d{1,2}(?:\.\d+)?)\s*["″]?\s*([NSEWnsew])""")

/** Reads what [formatPosition] prints: decimal degrees, DMS, "48S x y", or x y in the chosen CRS; null for anything else. */
internal fun parsePosition(text: String, prefs: AppPrefs): LatLon? {
    parseLatLon(text)?.let { return it }
    UTM_TEXT.matchEntire(text)?.let { m ->
        val zone = m.groupValues[1].toInt()
        if (zone !in 1..60) return null
        val epsg = (if (m.groupValues[2].equals("S", true)) UTM_SOUTH else 32600) + zone
        return Crs.toWgs84(epsg, m.groupValues[3].toDouble(), m.groupValues[4].toDouble())
    }
    val dms = DMS_TEXT.findAll(text).toList()
    if (dms.size == 2 && DMS_TEXT.replace(text, "").all { it.isWhitespace() || it == ',' }) {
        val lat = dms.singleOrNull { it.groupValues[4].uppercase() in "NS" }?.let(::degrees)
        val lon = dms.singleOrNull { it.groupValues[4].uppercase() in "EW" }?.let(::degrees)
        return if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) LatLon(lat, lon) else null
    }
    if (prefs.coords == CoordFormat.CRS && Crs.byEpsg(prefs.epsg)?.geographic == false) {
        XY_TEXT.matchEntire(text)?.let { m -> return Crs.toWgs84(prefs.epsg, m.groupValues[1].toDouble(), m.groupValues[2].toDouble()) }
    }
    return null
}

private fun degrees(m: MatchResult): Double? {
    val (d, min, s, hemisphere) = m.destructured
    if (min.toInt() >= 60 || s.toDouble() >= 60) return null
    val v = d.toInt() + min.toInt() / 60.0 + s.toDouble() / 3600
    return if (hemisphere.uppercase() in "SW") -v else v
}

/** The CRSs 123Map can compute, searchable by name and code. */
@Composable
internal fun CrsPickerDialog(selected: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val words = query.lowercase(Locale.ROOT).split(' ').filter { it.isNotBlank() }
    val found = remember(query) { Crs.all.filter { c -> "${c.epsg} ${c.name}".lowercase(Locale.ROOT).let { t -> words.all { it in t } } } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.set_crs)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("crspick_search"), label = { Text(stringResource(R.string.crs_search)) }, singleLine = true)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp).testTag("crspick_list")) {
                    items(found, key = { it.epsg }) { c ->
                        Row(Modifier.fillMaxWidth().clickable { onPick(c.epsg) }.testTag("crspick_${c.epsg}"), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(c.epsg == selected, onClick = null, modifier = Modifier.padding(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text("EPSG:${c.epsg}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

internal fun crsLabel(epsg: Int): String = (Crs.byEpsg(epsg)?.name?.let { "$it · " } ?: "") + "EPSG:$epsg"

/** Degrees on WGS 84 (a DGN95 geographic CRS is drawn the same: its datum is taken as WGS 84). */
internal object GeographicGrid : GridCrs {
    override val geographic = true
    override fun forward(lat: Double, lon: Double) = doubleArrayOf(lon, lat)
    override fun inverse(x: Double, y: Double) = LatLon(y, x)
}

internal class ProjectedGrid(val epsg: Int) : GridCrs {
    override val geographic = false
    override fun forward(lat: Double, lon: Double) = Crs.fromWgs84(epsg, lat, lon)?.let { doubleArrayOf(it.x, it.y) }
    override fun inverse(x: Double, y: Double) = Crs.toWgs84(epsg, x, y)
}

/** The grid in the coordinates the user reads (M-08): UTM in the zone of the view's centre. */
internal fun gridCrsFor(prefs: AppPrefs, lat: Double, lon: Double): GridCrs = when (prefs.coords) {
    CoordFormat.DECIMAL, CoordFormat.DMS -> GeographicGrid
    CoordFormat.UTM -> ProjectedGrid(Crs.utmZoneFor(lat.coerceIn(-80.0, 84.0), lon.coerceIn(-180.0, 179.999)))
    CoordFormat.CRS -> if (Crs.byEpsg(prefs.epsg)?.geographic != false) GeographicGrid else ProjectedGrid(prefs.epsg)
}
