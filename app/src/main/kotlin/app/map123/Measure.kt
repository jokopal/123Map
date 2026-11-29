package app.map123

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.GpsFixed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.map123.core.designsystem.HairlineBorder
import app.map123.core.designsystem.NumberType
import app.map123.core.designsystem.Tokens
import app.map123.core.geo.Geodesy
import app.map123.core.model.Feature
import app.map123.core.model.GeometryType
import app.map123.core.model.LatLon
import java.util.Locale

enum class Units { METRIC, IMPERIAL }

private const val FOOT = 0.3048 // international
private const val MILE = 5280 * FOOT
private const val ACRE = 43_560 * FOOT * FOOT

private fun num(v: Double, digits: Int, unit: String) = String.format(Locale.ROOT, "%.${digits}f %s", v, unit)

internal fun formatLength(m: Double, units: Units = Units.METRIC): String = when (units) {
    Units.METRIC -> if (m < 1000) num(m, 2, "m") else num(m / 1000, 3, "km")
    Units.IMPERIAL -> if (m < MILE) num(m / FOOT, 2, "ft") else num(m / MILE, 3, "mi")
}

internal fun formatArea(m2: Double, units: Units = Units.METRIC): String = when (units) {
    Units.METRIC -> if (m2 < 10_000) num(m2, 2, "m²") else num(m2 / 10_000, 4, "ha")
    Units.IMPERIAL -> if (m2 < ACRE) num(m2 / (FOOT * FOOT), 1, "ft²") else num(m2 / ACRE, 4, "ac")
}

/** Length of a line; area and perimeter of a polygon. */
internal fun measure(f: Feature, units: Units = Units.METRIC): String? = when (f.geometryType) {
    GeometryType.POINT -> null
    else -> measure(f.orderedVertices().map { it.toLatLon() }, f.geometryType == GeometryType.POLYGON, units)
}

private fun measure(p: List<LatLon>, area: Boolean, units: Units): String? = when {
    p.size < 2 -> null
    !area || p.size == 2 -> formatLength(Geodesy.length(p), units)
    else -> formatArea(Geodesy.area(p), units) + " · " + formatLength(Geodesy.length(p, closed = true), units)
}

/** Points tapped with the distance or area tool (C-11); nothing is stored in the project. */
internal data class MeasureState(val area: Boolean, val points: List<LatLon> = emptyList()) {
    fun summary(units: Units): String? = measure(points, area, units)

    /** The last leg: length and azimuth. */
    fun lastLeg(units: Units): String? {
        if (points.size < 2) return null
        val (a, b) = points.takeLast(2)
        return formatLength(Geodesy.distance(a, b), units) + String.format(Locale.ROOT, " · %.2f°", Geodesy.azimuth(a, b))
    }

    fun encode(): String = "$area;" + points.joinToString(";") { "${it.lat},${it.lon}" }

    companion object {
        fun decode(s: String): MeasureState? = if (s.isEmpty()) null else s.split(';').let { parts ->
            MeasureState(parts[0].toBoolean(), parts.drop(1).filter { it.isNotEmpty() }.map { p -> p.split(',').let { LatLon(it[0].toDouble(), it[1].toDouble()) } })
        }
    }
}

/** Docked below the map while measuring; taps on the map add points. */
@Composable
internal fun MeasurePanel(state: MeasureState, onChange: (MeasureState) -> Unit, onHere: () -> Unit, onClose: () -> Unit) {
    val units = LocalPrefs.current.units
    Surface(Modifier.fillMaxWidth().testTag("measure_panel"), color = Color(Tokens.surface), border = HairlineBorder) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(if (state.area) R.string.cd_measure_area else R.string.cd_measure_distance), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    state.summary(units) ?: stringResource(R.string.measure_hint), Modifier.testTag("measure_value"),
                    style = if (state.points.size < 2) MaterialTheme.typography.bodyMedium else NumberType.coordMedium,
                )
                state.lastLeg(units)?.let {
                    Text(stringResource(R.string.measure_last_leg, it), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("measure_leg"))
                }
            }
            IconButton(onHere, Modifier.testTag("measure_here")) { Icon(Icons.Outlined.GpsFixed, stringResource(R.string.measure_here)) }
            IconButton({ onChange(state.copy(points = state.points.dropLast(1))) }, Modifier.testTag("measure_undo"), enabled = state.points.isNotEmpty()) {
                Icon(Icons.AutoMirrored.Outlined.Undo, stringResource(R.string.action_undo))
            }
            IconButton({ onChange(state.copy(points = emptyList())) }, Modifier.testTag("measure_clear"), enabled = state.points.isNotEmpty()) {
                Icon(Icons.Outlined.DeleteOutline, stringResource(R.string.measure_clear))
            }
            IconButton(onClose, Modifier.testTag("measure_close")) { Icon(Icons.Outlined.Close, stringResource(R.string.action_close)) }
        }
    }
}
