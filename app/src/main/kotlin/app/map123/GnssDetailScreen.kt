package app.map123

import app.map123.gnss.transport.RawLogState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Button
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.map123.core.designsystem.NumberType
import app.map123.core.designsystem.PolygonLoader
import app.map123.core.designsystem.Tokens
import app.map123.core.designsystem.fixColor
import app.map123.core.designsystem.onFixColor
import app.map123.core.geo.CoordinateFormat
import app.map123.core.model.FixQuality
import app.map123.gnss.nmea.Constellation
import app.map123.gnss.nmea.PositionState
import app.map123.gnss.nmea.SatelliteInfo
import app.map123.gnss.ntrip.NtripStatus
import app.map123.gnss.transport.GnssSessionState
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

private const val DASH = "—"

/** Constellation colours chosen away from the reserved fix colours (green / amber / blue / red). */
internal fun constellationColor(c: Constellation): Color = when (c) {
    Constellation.GPS -> Color(0xFF4C5BD4)
    Constellation.GLONASS -> Color(0xFFAE3EC9)
    Constellation.GALILEO -> Color(0xFF0B7285)
    Constellation.BEIDOU -> Color(0xFF8B5E3C)
    Constellation.QZSS -> Color(0xFFD6336C)
    Constellation.NAVIC -> Color(0xFF5F3DC4)
    Constellation.SBAS, Constellation.UNKNOWN -> Color(0xFF6E7781)
}

/** RINEX-style one-letter system code, as receivers print it. */
internal fun constellationCode(c: Constellation): String = when (c) {
    Constellation.GPS -> "G"
    Constellation.GLONASS -> "R"
    Constellation.GALILEO -> "E"
    Constellation.BEIDOU -> "C"
    Constellation.QZSS -> "J"
    Constellation.NAVIC -> "I"
    Constellation.SBAS -> "S"
    Constellation.UNKNOWN -> "?"
}

/** The systems' own spellings, not the enum names. */
private fun constellationName(c: Constellation) = when (c) {
    Constellation.GPS -> "GPS"
    Constellation.GLONASS -> "GLONASS"
    Constellation.GALILEO -> "Galileo"
    Constellation.BEIDOU -> "BeiDou"
    Constellation.QZSS -> "QZSS"
    Constellation.NAVIC -> "NavIC"
    Constellation.SBAS -> "SBAS"
    Constellation.UNKNOWN -> "?"
}

internal fun fmt(v: Double?, digits: Int, unit: String = ""): String =
    if (v == null || !v.isFinite()) DASH else String.format(Locale.ROOT, "%.${digits}f", v) + unit

/** Sky position in a unit circle: centre = zenith, edge = horizon, north up, east right. */
internal fun skyOffset(elevationDeg: Int, azimuthDeg: Int): Pair<Float, Float> {
    val r = (90 - elevationDeg.coerceIn(0, 90)) / 90f
    val a = Math.toRadians(azimuthDeg.toDouble())
    return (r * sin(a)).toFloat() to (-r * cos(a)).toFloat()
}

@Composable
fun GnssDetailScreen(
    session: GnssSessionState,
    sourceLabel: String,
    rawLog: RawLogState? = null,
    onRawLog: (RawLogAction) -> Unit = {},
    onClose: () -> Unit,
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("gnss_detail"), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().background(Color(Tokens.topBar)).statusBarsPadding().height(56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back), tint = Color.White)
                    }
                    Text(stringResource(R.string.gnss_detail_title), color = Color.White, style = MaterialTheme.typography.titleLarge)
                }
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    StatusSection(session, sourceLabel)
                    PositionSection(session.position)
                    SkySection(session.position.satellites)
                    if (rawLog != null) RawLogSection(rawLog, onRawLog)
                }
            }
        }
    }
}

@Composable
private fun StatusSection(session: GnssSessionState, sourceLabel: String) {
    val p = session.position
    Section(stringResource(R.string.gnss_detail_status)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.background(fixColor(p.fix), RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 4.dp)) {
                Text(stringResource(fixNameRes(p.fix)), color = onFixColor(p.fix), style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.width(12.dp))
            Text(sourceLabel, style = MaterialTheme.typography.bodyLarge)
        }
        Field(R.string.gnss_detail_sats, "${p.satellitesUsed ?: DASH} / ${p.satellitesInView ?: DASH}")
        Field(R.string.gnss_detail_dop, "${fmt(p.hdop, 2)} / ${fmt(p.vdop, 2)} / ${fmt(p.pdop, 2)}")
        Field(R.string.gnss_detail_correction_age, fmt(p.correctionAgeS, 0, " s"))
        Field(
            R.string.gnss_detail_ntrip,
            when (val n = session.ntrip) {
                NtripStatus.Idle -> stringResource(R.string.ntrip_state_off)
                NtripStatus.Connecting -> stringResource(R.string.ntrip_state_connecting)
                is NtripStatus.Connected -> stringResource(R.string.ntrip_state_connected, n.bytesReceived / 1024)
                is NtripStatus.Error -> stringResource(R.string.ntrip_state_error, n.retryInS)
            },
        )
    }
}

enum class RawLogAction { START, STOP, SHARE }

/** Records the external receiver's bytes untouched, for post-processing (G-08). */
@Composable
private fun RawLogSection(log: RawLogState, onAction: (RawLogAction) -> Unit) {
    Section(stringResource(R.string.raw_log_title)) {
        Text(stringResource(R.string.raw_log_hint), style = MaterialTheme.typography.bodySmall, color = Color(Tokens.onSurfaceVariant))
        log.file?.let { f -> Field(R.string.raw_log_file, "${f.name}\n${fmt(log.bytes / 1024.0, 1, " KiB")}", mono = true) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (log.recording) {
                Button(onClick = { onAction(RawLogAction.STOP) }, modifier = Modifier.testTag("raw_stop")) { Text(stringResource(R.string.raw_log_stop)) }
            } else {
                Button(onClick = { onAction(RawLogAction.START) }, modifier = Modifier.testTag("raw_start")) { Text(stringResource(R.string.raw_log_start)) }
                if (log.file != null && log.bytes > 0) {
                    OutlinedButton(onClick = { onAction(RawLogAction.SHARE) }, modifier = Modifier.testTag("raw_share")) { Text(stringResource(R.string.raw_log_share)) }
                }
            }
        }
    }
}

@Composable
private fun PositionSection(p: PositionState) {
    Section(stringResource(R.string.gnss_detail_position)) {
        val lat = p.lat
        val lon = p.lon
        Field(R.string.gnss_detail_lat, lat?.let { "${CoordinateFormat.decimal(it, 8)}\n${CoordinateFormat.dms(it, true, 4)}" } ?: DASH, mono = true)
        Field(R.string.gnss_detail_lon, lon?.let { "${CoordinateFormat.decimal(it, 8)}\n${CoordinateFormat.dms(it, false, 4)}" } ?: DASH, mono = true)
        val prefs = LocalPrefs.current
        if (lat != null && lon != null && (prefs.coords == CoordFormat.UTM || prefs.coords == CoordFormat.CRS)) {
            Field(if (prefs.coords == CoordFormat.UTM) R.string.coords_utm else R.string.coords_crs, formatPosition(lat, lon, prefs), mono = true)
        }
        Field(R.string.gnss_detail_h_ell, fmt(p.ellipsoidHeight, 3, " m"), mono = true)
        Field(R.string.gnss_detail_h_msl, fmt(p.altitudeMsl, 3, " m"), mono = true)
        Field(R.string.gnss_detail_geoid, fmt(p.geoidSeparation, 3, " m") + (p.geoidName?.let { "\n$it" } ?: ""), mono = true)
        Field(R.string.gnss_detail_acc, "${fmt(p.accuracyH, 3, " m")} / ${fmt(p.accuracyV, 3, " m")}", mono = true)
        Field(R.string.gnss_detail_speed, "${fmt(p.speedMps?.times(3.6), 1, " km/h")}  ${fmt(p.courseDeg, 0, "°")}")
    }
}

@Composable
private fun SkySection(sats: List<SatelliteInfo>) {
    Section(stringResource(R.string.gnss_detail_sky)) {
        if (sats.isEmpty()) {
            val waiting = stringResource(R.string.gnss_detail_no_sats)
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                PolygonLoader(contentDescription = waiting)
                Text(waiting, color = Color(Tokens.onSurfaceVariant))
            }
            return@Section
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Skyplot(sats, Modifier.widthIn(max = 360.dp).fillMaxWidth().aspectRatio(1f).testTag("skyplot"))
        }
        Legend(sats)
        SignalBars(sats)
    }
}

@Composable
private fun Skyplot(sats: List<SatelliteInfo>, modifier: Modifier) {
    val grid = Color(Tokens.stripDivider)
    val ink = Color(Tokens.onSurface)
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 11.sp, color = ink)
    val satStyle = TextStyle(fontSize = 9.sp, color = Color.White)
    Canvas(modifier) {
        val pad = 18.dp.toPx()
        val radius = size.minDimension / 2 - pad
        val c = Offset(size.width / 2, size.height / 2)
        // Horizon, 30° and 60° elevation rings; N-S and E-W axes.
        listOf(1f, 2f / 3f, 1f / 3f).forEach { drawCircle(grid, radius * it, c, style = Stroke(1.dp.toPx())) }
        drawLine(grid, Offset(c.x, c.y - radius), Offset(c.x, c.y + radius), 1.dp.toPx())
        drawLine(grid, Offset(c.x - radius, c.y), Offset(c.x + radius, c.y), 1.dp.toPx())
        listOf("N" to Offset(0f, -1f), "E" to Offset(1f, 0f), "S" to Offset(0f, 1f), "W" to Offset(-1f, 0f)).forEach { (t, d) ->
            val m = measurer.measure(t, labelStyle)
            val at = c + Offset(d.x * (radius + pad / 2), d.y * (radius + pad / 2))
            drawText(m, topLeft = at - Offset(m.size.width / 2f, m.size.height / 2f))
        }
        val dot = 9.dp.toPx()
        sats.forEach { s ->
            val el = s.elevationDeg ?: return@forEach
            val az = s.azimuthDeg ?: return@forEach
            val (x, y) = skyOffset(el, az)
            val at = c + Offset(x * radius, y * radius)
            val col = constellationColor(s.constellation)
            // Filled = used in the fix; ring = tracked only.
            if (s.usedInFix) {
                drawCircle(col, dot, at)
                val m = measurer.measure(s.id.toString(), satStyle)
                drawText(m, topLeft = at - Offset(m.size.width / 2f, m.size.height / 2f))
            } else {
                drawCircle(Color.White, dot, at)
                drawCircle(col, dot, at, style = Stroke(2.dp.toPx()))
                val m = measurer.measure(s.id.toString(), satStyle.copy(color = col))
                drawText(m, topLeft = at - Offset(m.size.width / 2f, m.size.height / 2f))
            }
        }
    }
}

@Composable
private fun Legend(sats: List<SatelliteInfo>) {
    val groups = sats.groupBy { it.constellation }.toSortedMap()
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        groups.forEach { (c, list) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(constellationColor(c), CircleShape))
                Spacer(Modifier.width(4.dp))
                Text("${constellationName(c)} ${list.count { it.usedInFix }}/${list.size}", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** C/N0 bars, one per satellite, strongest first within used, then tracked. */
@Composable
private fun SignalBars(sats: List<SatelliteInfo>) {
    val sorted = sats.sortedWith(compareByDescending<SatelliteInfo> { it.usedInFix }.thenByDescending { it.snrDbHz ?: -1 })
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).height(120.dp).testTag("signal_bars"),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        sorted.forEach { s ->
            val col = constellationColor(s.constellation)
            val frac = ((s.snrDbHz ?: 0).coerceIn(0, 55) / 55f).coerceAtLeast(0.02f)
            Column(Modifier.width(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text((s.snrDbHz ?: DASH).toString(), style = MaterialTheme.typography.labelSmall, fontSize = 9.sp)
                Box(
                    Modifier.width(12.dp).height((80 * frac).dp)
                        .then(if (s.usedInFix) Modifier.background(col) else Modifier.border(1.5.dp, col)),
                )
                Text("${constellationCode(s.constellation)}${s.id}", style = MaterialTheme.typography.labelSmall, fontSize = 8.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = Color(Tokens.primary))
        content()
        HorizontalDivider(Modifier.padding(top = 4.dp), color = Color(Tokens.stripDivider))
    }
}

@Composable
private fun Field(label: Int, value: String, mono: Boolean = false) {
    Row(Modifier.fillMaxWidth()) {
        Text(stringResource(label), Modifier.weight(0.42f), style = MaterialTheme.typography.bodyMedium, color = Color(Tokens.fixNone))
        Text(
            value,
            Modifier.weight(0.58f),
            style = if (mono) NumberType.coordMedium else MaterialTheme.typography.bodyMedium,
        )
    }
}

private fun fixNameRes(fix: FixQuality): Int = when (fix) {
    FixQuality.RTK_FIX -> R.string.fix_name_rtk_fix
    FixQuality.RTK_FLOAT -> R.string.fix_name_rtk_float
    FixQuality.DGPS, FixQuality.PPS -> R.string.fix_name_dgps
    FixQuality.SINGLE, FixQuality.ESTIMATED -> R.string.fix_name_single
    else -> R.string.fix_name_none
}
