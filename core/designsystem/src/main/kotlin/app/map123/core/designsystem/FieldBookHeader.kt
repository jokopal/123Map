package app.map123.core.designsystem

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.SettingsInputAntenna
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.map123.core.model.FixQuality
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow

data class GnssBadgeState(
    val fix: FixQuality,
    val accuracyH: Double?,
    val accuracyV: Double?,
    val satellites: Int?,
    val satellitesInView: Int? = null,
    val receiverConnected: Boolean = false,
    val ntripConnected: Boolean = false,
    /** Age of the last RTK correction the receiver applied (GGA field 13). */
    val correctionAgeS: Double? = null,
    /** Live position in the user's coordinate format; null hides the plate. */
    val position: PositionPlate? = null,
)

/** One row of the header's position plate: a short axis (N, S, E, W, Z) and its value. */
data class PositionRow(val axis: String, val value: String)

/** The live position as the header shows it: the coordinate system on the plate's tab, then one row per axis. */
data class PositionPlate(val system: String, val rows: List<PositionRow>)

private const val DASH = "—"

private fun fixLabelRes(fix: FixQuality, short: Boolean = false): Int = when (fix) {
    FixQuality.RTK_FIX -> if (short) R.string.gnss_fix_rtk_short else R.string.gnss_fix_rtk
    FixQuality.RTK_FLOAT -> if (short) R.string.gnss_fix_float_short else R.string.gnss_fix_float
    FixQuality.DGPS, FixQuality.PPS -> R.string.gnss_fix_dgps
    FixQuality.SINGLE, FixQuality.ESTIMATED -> R.string.gnss_fix_single
    else -> R.string.gnss_none
}

/** Accuracy in metres: centimetre detail below 1 m (RTK), decimetres above. */
internal fun formatAccuracy(v: Double?): String = when {
    v == null || !v.isFinite() || v < 0.0 -> DASH
    v < 1.0 -> String.format(Locale.ROOT, "%.3f m", v)
    else -> String.format(Locale.ROOT, "%.1f m", v)
}

/** Corrections older than this are stale: an RTK FIX will soon degrade. */
const val CORRECTION_STALE_S = 30.0

/** Whole seconds, "—" when unknown. */
internal fun formatAge(age: Double?): String? = when {
    age == null || !age.isFinite() || age < 0.0 -> null
    age < 100 -> String.format(Locale.ROOT, "%.0f s", age)
    else -> "99+ s"
}

/** "used/inView"; whichever count is known otherwise. */
internal fun formatSatellites(inView: Int?, used: Int?): String = when {
    inView != null && used != null -> "$used/$inView"
    used != null -> "$used"
    inView != null -> "$inView"
    else -> DASH
}

private const val RULER_MIN = 0.005
private const val RULER_DECADES = 4.0

/** Place of an accuracy (m) on the logarithmic header ruler, 5 mm to 50 m; null when unknown. */
internal fun rulerFraction(accuracy: Double?): Float? =
    if (accuracy == null || !accuracy.isFinite() || accuracy < 0) null
    else (log10(accuracy.coerceAtLeast(RULER_MIN) / RULER_MIN) / RULER_DECADES).coerceIn(0.0, 1.0).toFloat()

/**
 * Field-book header: one line of GNSS readings on paper, closed by a logarithmic ruler whose marker is the
 * horizontal accuracy. The readings open the GNSS details; the live position sits on its own plate between the accuracy
 * and the satellites, and [onPosition] (copy, typically) runs when it is tapped. [menu] hosts the menu button's dropdown.
 */
@Composable
fun FieldBookHeader(
    state: GnssBadgeState,
    onGnss: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    menu: @Composable () -> Unit = {},
    onPosition: (() -> Unit)? = null,
) {
    // Below this the plate would be too narrow to read: the position takes a line of its own under the readings.
    var strip by remember { mutableStateOf(false) }
    Column(
        modifier
            .testTag("field_book_header")
            .fillMaxWidth()
            .background(Color(Tokens.paper))
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BoxWithConstraints(Modifier.weight(1f)) {
                // Two lines where one would be cut (phones), and satellites over the links on the narrowest or with large text.
                val room = maxWidth / LocalDensity.current.fontScale
                val stacked = room < 420.dp
                // With a position the right-hand readings stack, to leave the position its room.
                val tight = room < 340.dp || state.position != null
                // A plate needs about 90 dp; on 360-400 dp phones the fix badge drops "RTK" to make it.
                val plate = state.position != null && room >= 300.dp
                SideEffect { strip = state.position != null && !plate }
                Row(
                    Modifier
                        .testTag("gnss_status_bar")
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable(role = Role.Button, onClick = onGnss)
                        .padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (plate) 8.dp else 10.dp),
                ) {
                    FixBadge(state.fix, short = plate && room < 352.dp)
                    Accuracy(state, stacked, fill = state.position == null)
                    // The plate's own edge separates it from the satellites; a rule beside it would double the line.
                    if (plate) Position(state.position!!, onPosition ?: onGnss, Modifier.weight(1f)) else Rule()
                    val satellites: @Composable () -> Unit = {
                        Text(
                            formatSatellites(state.satellitesInView, state.satellites),
                            color = Color(Tokens.onSurface), style = NumberType.coordMedium, maxLines = 1,
                        )
                    }
                    if (tight) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            satellites()
                            Row(Modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { Links(state) }
                        }
                    } else {
                        satellites()
                        Rule()
                        Column(horizontalAlignment = Alignment.CenterHorizontally) { Links(state) }
                    }
                }
            }
            // The Box anchors a DropdownMenu passed in [menu] to the menu button.
            Box {
                IconButton(onClick = onMenu) { Icon(Icons.Outlined.Menu, stringResource(R.string.cd_menu), tint = Color(Tokens.onSurface)) }
                menu()
            }
        }
        if (strip) state.position?.let { PositionStrip(it, onPosition ?: onGnss) }
        AccuracyRuler(state)
    }
}

@Composable
private fun FixBadge(fix: FixQuality, short: Boolean = false) {
    val shape = RoundedCornerShape(5.dp)
    Box(
        Modifier
            .background(fixColor(fix), shape)
            // Amber alone is 2.1:1 on the paper; the outline keeps the badge edge visible.
            .then(if (fix == FixQuality.RTK_FLOAT) Modifier.border(1.dp, Color(Tokens.fixFloatOutline), shape) else Modifier)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) { Text(stringResource(fixLabelRes(fix, short)), color = onFixColor(fix), style = MaterialTheme.typography.labelMedium, maxLines = 1) }
}

@Composable
private fun RowScope.Accuracy(state: GnssBadgeState, stacked: Boolean, fill: Boolean) {
    val h = stringResource(R.string.gnss_h, formatAccuracy(state.accuracyH))
    val v = stringResource(R.string.gnss_v, formatAccuracy(state.accuracyV))
    val ink = Color(Tokens.onSurface)
    val style = if (fill) NumberType.coordMedium else NumberType.coordMedium.copy(fontSize = 12.sp, lineHeight = 16.sp)
    val room = if (fill) Modifier.weight(1f) else Modifier
    if (stacked) {
        Column(room) {
            Text(h, color = ink, style = style, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(v, color = ink, style = style, maxLines = 1)
        }
    } else {
        Row(room, Arrangement.spacedBy(12.dp)) {
            Text(h, color = ink, style = style, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(v, color = ink, style = style, maxLines = 1)
        }
    }
}

/** Receiver and NTRIP, and the age of the corrections. */
@Composable
private fun Links(state: GnssBadgeState) {
    val muted = Color(Tokens.fixNone)
    val ink = Color(Tokens.onSurface)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(
            Icons.Outlined.SettingsInputAntenna,
            stringResource(if (state.receiverConnected) R.string.gnss_cd_receiver_on else R.string.gnss_cd_receiver_off),
            Modifier.size(18.dp), tint = if (state.receiverConnected) ink else muted,
        )
        Icon(
            if (state.ntripConnected) Icons.Outlined.Cloud else Icons.Outlined.CloudOff,
            stringResource(if (state.ntripConnected) R.string.gnss_cd_ntrip_on else R.string.gnss_cd_ntrip_off),
            Modifier.size(18.dp), tint = if (state.ntripConnected) ink else muted,
        )
    }
    formatAge(state.correctionAgeS)?.let { age ->
        val stale = (state.correctionAgeS ?: 0.0) > CORRECTION_STALE_S
        Text(
            age, Modifier.testTag("gnss_correction_age"), color = if (stale) MaterialTheme.colorScheme.error else ink,
            style = MaterialTheme.typography.labelSmall, maxLines = 1,
        )
    }
}

/** Hairline between two readings. */
@Composable
private fun Rule() = Box(Modifier.width(hairline()).height(28.dp).background(Color(Tokens.hairline)))

/**
 * The live position on a plate of its own, like a reading written in a box of the field book: the coordinate system on
 * a plum tab set in the top edge, the axes muted on the left, the values flush right so their decimal points line up.
 * The type shrinks (to 3/4 at most) rather than cut a digit. Tapping runs [onClick] (copy) rather than the readings' action.
 */
@Composable
private fun Position(plate: PositionPlate, onClick: () -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(6.dp)
    BoxWithConstraints(modifier.testTag("gnss_position_room"), contentAlignment = Alignment.Center) {
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val base = NumberType.coordSmall.copy(fontSize = 11.sp, lineHeight = 12.5.sp)
        val axisWidth = plate.rows.maxOfOrNull { measurer.measure(it.axis, base).size.width } ?: 0
        val valueWidth = plate.rows.maxOfOrNull { measurer.measure(it.value, base).size.width } ?: 0
        // As wide as its widest reading, never wider: on a tablet or in landscape it sits centred in its room.
        val natural = with(density) { (axisWidth + valueWidth).toDp() } + PLATE_INSET * 2 + PLATE_GAP + 2.dp
        val room = with(density) { (minOf(maxWidth, natural) - PLATE_INSET * 2 - PLATE_GAP).toPx() }
        val scale = if (axisWidth + valueWidth <= 0) 1f else (room / (axisWidth + valueWidth)).coerceIn(0.75f, 1f)
        val style = base.copy(fontSize = base.fontSize * scale, lineHeight = base.lineHeight * scale)
        Box(
            Modifier
                .widthIn(max = natural)
                .testTag("gnss_position")
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.gnss_copy_position), onClick = onClick),
        ) {
        Row(
            Modifier
                .padding(top = 5.dp)
                .fillMaxWidth()
                .background(Color(Tokens.surface), shape)
                .border(hairline(), Color(Tokens.hairline), shape)
                .padding(start = PLATE_INSET, end = PLATE_INSET, top = 7.dp, bottom = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(PLATE_GAP),
        ) {
            Column {
                plate.rows.forEach { Text(it.axis, color = Color(Tokens.onSurfaceVariant), style = style, fontWeight = FontWeight.Bold, maxLines = 1) }
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                plate.rows.forEach { Text(it.value, color = Color(Tokens.onSurface), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        Text(
            plate.system,
            Modifier
                .padding(start = PLATE_INSET)
                .background(Color(Tokens.primary), RoundedCornerShape(3.dp))
                .padding(horizontal = 4.dp),
            color = Color(Tokens.onPrimary), style = PLATE_TAB, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        }
    }
}

/** The plate laid flat for the narrowest phones: one line under the readings, the system tab first. */
@Composable
private fun PositionStrip(plate: PositionPlate, onClick: () -> Unit) {
    val muted = Color(Tokens.onSurfaceVariant)
    val ink = Color(Tokens.onSurface)
    val text = buildAnnotatedString {
        plate.rows.forEachIndexed { i, row ->
            if (i > 0) append("  ")
            withStyle(SpanStyle(color = muted, fontWeight = FontWeight.Bold)) { append(row.axis) }
            append(" ")
            withStyle(SpanStyle(color = ink)) { append(row.value) }
        }
    }
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .testTag("gnss_position")
            .heightIn(min = 24.dp)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.gnss_copy_position), onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val measurer = rememberTextMeasurer()
        val base = NumberType.coordSmall.copy(fontSize = 11.sp, lineHeight = 14.sp)
        val tab = measurer.measure(plate.system, PLATE_TAB).size.width
        val need = measurer.measure(text, base).size.width
        val room = with(LocalDensity.current) { maxWidth.toPx() - tab - (8 + 8).dp.toPx() }
        val scale = if (need <= 0) 1f else (room / need).coerceIn(0.75f, 1f)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                plate.system, Modifier.background(Color(Tokens.primary), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp),
                color = Color(Tokens.onPrimary), style = PLATE_TAB, maxLines = 1,
            )
            Text(text, style = base.copy(fontSize = base.fontSize * scale), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private val PLATE_INSET = 6.dp
private val PLATE_GAP = 5.dp
private val PLATE_TAB = TextStyle(fontSize = 9.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp)

@Composable
private fun AccuracyRuler(state: GnssBadgeState) {
    val measurer = rememberTextMeasurer()
    val style = TextStyle(fontSize = 9.sp, color = Color(Tokens.onSurfaceVariant))
    Canvas(Modifier.fillMaxWidth().height(20.dp).testTag("accuracy_ruler")) {
        val ink = Color(Tokens.onSurface)
        val tick = Color(Tokens.outline)
        val pad = 12.dp.toPx()
        fun place(fraction: Float) = pad + fraction * (size.width - 2 * pad)
        for (decade in -3..1) for (k in 1..9) {
            val m = k * 10.0.pow(decade)
            if (m < RULER_MIN * 0.999 || m > RULER_MIN * 10.0.pow(RULER_DECADES) * 1.001) continue
            val x = place(rulerFraction(m) ?: continue)
            val len = (if (k == 1) 9.dp else 4.dp).toPx()
            drawLine(tick, Offset(x, size.height - len), Offset(x, size.height), 1f)
            if (k == 1) {
                val text = measurer.measure(RULER_LABELS[decade] ?: continue, style)
                drawText(text, topLeft = Offset(x + 3.dp.toPx(), size.height - 5.dp.toPx() - text.size.height))
            }
        }
        drawLine(ink, Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 1.dp.toPx())
        rulerFraction(state.accuracyH)?.let { f ->
            val x = place(f)
            val top = size.height - 11.dp.toPx()
            val half = 6.dp.toPx()
            drawPath(Path().apply { moveTo(x, size.height); lineTo(x - half, top); lineTo(x + half, top); close() }, fixColor(state.fix))
        }
    }
}

private val RULER_LABELS = mapOf(-2 to "1 cm", -1 to "10 cm", 0 to "1 m", 1 to "10 m")

/** Index tab hanging from the header: the open project, or the running track. */
@Composable
fun ProjectTab(text: String, recording: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    // Slanted trailing edge, like the tab of a file divider.
    val shape = GenericShape { s, _ ->
        moveTo(0f, 0f)
        lineTo(s.width - s.height * 0.3f, 0f)
        lineTo(s.width, s.height)
        lineTo(0f, s.height)
        close()
    }
    Row(
        modifier
            .testTag("project_tab")
            .widthIn(max = 280.dp)
            .clip(shape)
            .background(Color(Tokens.primary))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(start = 12.dp, end = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (recording) {
            Box(Modifier.size(10.dp).background(Color(Tokens.recording), CircleShape))
        } else {
            Icon(painterResource(R.drawable.ic_123map_mark), null, Modifier.size(24.dp), tint = Color(Tokens.onPrimary))
        }
        Text(
            text, Modifier.weight(1f, fill = false), color = Color(Tokens.onPrimary), style = MaterialTheme.typography.titleSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Icon(Icons.Outlined.ExpandMore, null, Modifier.size(18.dp), tint = Color(Tokens.onPrimary))
    }
}
