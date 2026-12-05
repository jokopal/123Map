package app.map123

import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddLocationAlt
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.map123.core.designsystem.HairlineBorder
import app.map123.core.designsystem.NumberType
import app.map123.core.designsystem.Tokens
import app.map123.core.designsystem.fixColor
import app.map123.core.geo.Geodesy
import app.map123.core.model.LatLon
import app.map123.core.model.Vertex
import app.map123.gnss.nmea.PositionState
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** A place to walk to (C-10). Heights of the ground mark, when known. */
internal data class StakeTarget(val name: String, val lat: Double, val lon: Double, val ortho: Double? = null, val ellipsoid: Double? = null) {
    val place get() = LatLon(lat, lon)

    fun encode(): String = listOf(lat, lon, ortho ?: "", ellipsoid ?: "", name).joinToString(";")

    companion object {
        fun decode(s: String): StakeTarget? = s.split(';', limit = 5).takeIf { it.size == 5 }?.let {
            StakeTarget(it[4], it[0].toDoubleOrNull() ?: return null, it[1].toDoubleOrNull() ?: return null, it[2].toDoubleOrNull(), it[3].toDoubleOrNull())
        }

        fun of(name: String, v: Vertex) = StakeTarget(name, v.lat, v.lon, v.orthoHeight, v.ellipsoidHeight)
    }
}

/** From here to the target, metres; [up] > 0: the target is higher than the pole tip (fill). */
internal data class StakeReading(val distance: Double, val azimuth: Double, val north: Double, val east: Double, val up: Double?)

internal fun stakeReading(t: StakeTarget, p: PositionState, antennaHeight: Double): StakeReading? {
    val lat = p.lat
    val lon = p.lon
    if (!p.hasPosition || lat == null || lon == null) return null
    val here = LatLon(lat, lon)
    val d = Geodesy.distance(here, t.place)
    val az = Geodesy.azimuth(here, t.place)
    val msl = p.altitudeMsl
    val h = p.ellipsoidHeight
    // Only like with like.
    val up = when {
        t.ortho != null && msl != null -> t.ortho - (msl - antennaHeight)
        t.ellipsoid != null && h != null -> t.ellipsoid - (h - antennaHeight)
        else -> null
    }
    return StakeReading(d, az, d * cos(Math.toRadians(az)), d * sin(Math.toRadians(az)), up)
}

/** How near is "there": sound and vibration. */
enum class StakeAlert(val metres: Double, val label: Int) {
    CM_5(0.05, R.string.stake_5cm), CM_20(0.2, R.string.stake_20cm), M_1(1.0, R.string.stake_1m), M_5(5.0, R.string.stake_5m),
}

/** True from the moment the target is within [limit] until it is clearly out of it again, so noise does not ring twice. */
internal fun isThere(was: Boolean, distance: Double, limit: Double) = distance <= if (was) limit * 1.5 else limit

private const val BULLSEYE_M = 3.0

/** Docked below the map while walking to [target]. */
@Composable
internal fun StakeoutPanel(
    target: StakeTarget,
    position: PositionState,
    antennaHeight: Double,
    canRecord: Boolean,
    onRecord: () -> Unit,
    onShow: () -> Unit,
    onClose: () -> Unit,
    compass: Compass? = rememberCompass(),
) {
    val prefs = LocalPrefs.current
    val reading = stakeReading(target, position, antennaHeight)
    val heading = heading(position, compass)
    var there by remember(target) { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(reading, prefs.stakeAlert) { there = reading != null && isThere(there, reading.distance, prefs.stakeAlert.metres) }
    LaunchedEffect(there) {
        if (!there) return@LaunchedEffect
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        // Some phones have no free tone generator.
        runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull()?.let { tone ->
            try {
                tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 250)
                delay(400)
            } finally {
                tone.release()
            }
        }
    }
    Surface(Modifier.fillMaxWidth().testTag("stake_panel"), color = Color(Tokens.surface), border = HairlineBorder) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Pointer(reading, heading, there, fixColor(position.fix))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(target.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (reading == null) {
                    Text(stringResource(R.string.msg_waiting_position), style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(
                        formatStake(reading.distance, prefs.units) + String.format(Locale.ROOT, "  %.1f°", reading.azimuth),
                        Modifier.testTag("stake_distance"), style = NumberType.coordMedium, maxLines = 1,
                    )
                    Text(
                        listOfNotNull(
                            offset(reading.north, R.string.stake_north, R.string.stake_south, prefs.units),
                            offset(reading.east, R.string.stake_east, R.string.stake_west, prefs.units),
                            reading.up?.let { offset(it, R.string.stake_up, R.string.stake_down, prefs.units) },
                        ).joinToString("  "),
                        Modifier.testTag("stake_offsets"), style = MaterialTheme.typography.bodyMedium,
                    )
                    val accuracy = position.accuracyH?.let { "±" + formatStake(it, prefs.units) }
                    val hint = when {
                        heading == null -> stringResource(R.string.stake_north_up)
                        compass?.reliable == false && (position.speedMps ?: 0.0) < 0.8 -> stringResource(R.string.stake_calibrate)
                        else -> null
                    }
                    Text(listOfNotNull(accuracy, hint).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (canRecord) IconButton(onRecord, Modifier.testTag("stake_record")) { Icon(Icons.Outlined.AddLocationAlt, stringResource(R.string.stake_record)) }
            IconButton(onShow, Modifier.testTag("stake_show")) { Icon(Icons.Outlined.CenterFocusStrong, stringResource(R.string.stake_show)) }
            IconButton(onClose, Modifier.testTag("stake_close")) { Icon(Icons.Outlined.Close, stringResource(R.string.action_close)) }
        }
    }
}

/** Millimetres close by, then like any other length. */
private fun formatStake(m: Double, units: Units): String =
    if (units == Units.METRIC && m < 100) String.format(Locale.ROOT, "%.3f m", m) else formatLength(m, units)

@Composable
private fun offset(v: Double, plus: Int, minus: Int, units: Units) = stringResource(if (v >= 0) plus else minus) + " " + formatStake(abs(v), units)

/** Far away a big arrow, close by a bull's eye; both turn with the phone, or stay north-up without a heading. */
@Composable
private fun Pointer(r: StakeReading?, heading: Float?, there: Boolean, fix: Color) {
    val ink = Color(if (there) Tokens.fixRtk else Tokens.primary)
    val faint = Color(Tokens.outline)
    Box(Modifier.size(84.dp)) {
        Canvas(Modifier.size(84.dp)) {
            val c = Offset(size.width / 2, size.height / 2)
            val radius = size.minDimension / 2 - 2.dp.toPx()
            drawCircle(faint, radius, c, style = Stroke(1.dp.toPx()))
            if (r == null) return@Canvas
            val turn = (r.azimuth - (heading ?: 0f)).toFloat()
            if (r.distance <= BULLSEYE_M) {
                for (k in 1..2) drawCircle(faint, radius * k / 3, c, style = Stroke(1.dp.toPx()))
                // The target as seen from the pole in the middle.
                rotate(turn, c) { drawCircle(ink, 7.dp.toPx(), Offset(c.x, c.y - (radius * r.distance / BULLSEYE_M).toFloat())) }
                drawCircle(fix, 4.dp.toPx(), c)
            } else {
                rotate(turn, c) {
                    val arrow = Path().apply {
                        moveTo(c.x, c.y - radius * 0.86f)
                        lineTo(c.x + radius * 0.55f, c.y + radius * 0.6f)
                        lineTo(c.x, c.y + radius * 0.3f)
                        lineTo(c.x - radius * 0.55f, c.y + radius * 0.6f)
                        close()
                    }
                    drawPath(arrow, ink)
                }
            }
        }
    }
}
