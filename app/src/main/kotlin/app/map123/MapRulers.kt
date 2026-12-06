package app.map123

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.map123.core.designsystem.NumberType
import app.map123.core.designsystem.Tokens
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/** Thickness of both map rulers. */
internal val RulerWidth = 20.dp

/** Guide lines locked to the screen, as fractions (0..1) of the ruler each came from. */
@Immutable
data class Guides(val vertical: List<Float> = emptyList(), val horizontal: List<Float> = emptyList()) {
    val count: Int get() = vertical.size + horizontal.size
}

/** More would clutter a phone screen. */
internal const val MAX_GUIDES = 4

internal val GuidesSaver = Saver<Guides, String>(
    save = { g -> g.vertical.joinToString(",") + ";" + g.horizontal.joinToString(",") },
    restore = { s -> s.split(';').let { p -> Guides(p.getOrNull(0).floats(), p.getOrNull(1).floats()) } },
)

private fun String?.floats(): List<Float> = this?.split(',')?.mapNotNull { it.toFloatOrNull() } ?: emptyList()

private const val FOOT = 0.3048

/**
 * Ruler graduation: [stepM] metres between labelled ticks, split in [subdivisions] small ticks. The k-th labelled tick
 * reads [label] (k), in metres or kilometres (feet or miles), whichever the step is counted in.
 */
internal class RulerScale(val stepM: Double, val subdivisions: Int, private val step: Double, private val big: Boolean, private val units: Units) {
    fun label(k: Int): String {
        if (k == 0) return "0"
        val v = k * step / (if (big) bigFactor(units) else 1.0)
        val n = BigDecimal(v).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        return "$n ${if (big) bigUnit(units) else smallUnit(units)}"
    }
}

private fun smallUnit(u: Units) = if (u == Units.METRIC) "m" else "ft"
private fun bigUnit(u: Units) = if (u == Units.METRIC) "km" else "mi"
private fun bigFactor(u: Units) = if (u == Units.METRIC) 1000.0 else 5280.0

/** The smallest 1, 2 or 5 x 10^n not below [v]. */
private fun nice(v: Double): Double {
    val base = 10.0.pow(floor(log10(v)))
    return listOf(1.0, 2.0, 5.0, 10.0).map { it * base }.first { it >= v * (1 - 1e-9) }
}

/** Graduation for [metresPerDp]: labelled ticks at least [minMajorDp] apart, on round values; null without a scale. */
internal fun rulerScale(metresPerDp: Double, units: Units, minMajorDp: Double = 64.0): RulerScale? {
    if (!metresPerDp.isFinite() || metresPerDp <= 0) return null
    val perMetre = if (units == Units.METRIC) 1.0 else 1 / FOOT
    val factor = bigFactor(units)
    val want = minMajorDp * metresPerDp * perMetre
    val big = want >= factor
    val lead = if (big) nice(want / factor) else nice(want)
    val step = if (big) lead * factor else lead
    val digit = (lead / 10.0.pow(floor(log10(lead)))).roundToInt()
    return RulerScale(step / perMetre, if (digit == 2) 4 else 5, step, step >= factor, units)
}

/**
 * A map ruler on one edge of the map. The ticks sit on the edge that faces the map ([mapSideAtStart]: the left or top
 * edge). With [guidesOn], pressing the ruler drops a guide where the finger is and drags it; a guide's handle slides it,
 * holding the handle removes it, and so does dragging it off the end of the ruler.
 */
@Composable
internal fun MapRuler(
    scale: RulerScale?,
    metresPerDp: Double?,
    vertical: Boolean,
    mapSideAtStart: Boolean,
    guides: List<Float>,
    canAdd: Boolean,
    guidesOn: Boolean,
    onGuides: (List<Float>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 9.sp, color = Color(Tokens.onSurfaceVariant))
    val haptic = LocalHapticFeedback.current
    val current = rememberUpdatedState(guides)
    val adding = rememberUpdatedState(canAdd)
    val change = rememberUpdatedState(onGuides)
    val name = stringResource(R.string.cd_map_ruler)
    val state = pluralStringResource(R.plurals.ruler_guides_count, guides.size, guides.size)
    val addLabel = stringResource(R.string.action_add_guide)
    val clearLabel = stringResource(R.string.action_clear_guides)
    val gestures = if (guidesOn && scale != null) Modifier.guideGestures(vertical, current, adding, change, haptic) else Modifier
    Canvas(
        modifier
            .semantics {
                contentDescription = name
                if (guidesOn) {
                    stateDescription = state
                    // Dragging is not for everyone: the same through the accessibility actions.
                    customActions = listOf(
                        CustomAccessibilityAction(addLabel) { if (adding.value) change.value(current.value + 0.5f); adding.value },
                        CustomAccessibilityAction(clearLabel) { change.value(emptyList()); true },
                    )
                }
            }
            .then(gestures),
    ) {
        val along = if (vertical) size.height else size.width
        val across = if (vertical) size.width else size.height
        val edge = if (mapSideAtStart) 0f else across
        val dir = if (mapSideAtStart) 1f else -1f
        fun at(pos: Float, inset: Float) = if (vertical) Offset(edge + dir * inset, pos) else Offset(pos, edge + dir * inset)
        // The edge facing the map: ink on the header's ruler, a hairline on the see-through side ruler.
        drawLine(
            if (vertical) Color(Tokens.hairline) else Color(Tokens.onSurface),
            at(0f, 0.5f), at(along, 0.5f), if (vertical) 1f else 1.dp.toPx(),
        )
        if (scale != null && metresPerDp != null) {
            val minor = (scale.stepM / scale.subdivisions / metresPerDp).toFloat() * density
            if (minor >= 2f) {
                val tick = Color(Tokens.outline)
                var i = 0
                while (i * minor <= along) {
                    val pos = i * minor
                    val major = i % scale.subdivisions == 0
                    val len = when {
                        major -> 9.dp
                        scale.subdivisions % 2 == 0 && i % (scale.subdivisions / 2) == 0 -> 6.dp
                        else -> 3.5.dp
                    }.toPx()
                    drawLine(tick, at(pos, 0f), at(pos, len), 1f)
                    if (major) {
                        val text = measurer.measure(scale.label(i / scale.subdivisions), labelStyle)
                        if (vertical) {
                            val px = if (mapSideAtStart) across - 2.dp.toPx() else 2.dp.toPx() + text.size.height
                            val py = pos + 3.dp.toPx()
                            if (py + text.size.width <= along) rotate(90f, Offset(px, py)) { drawText(text, topLeft = Offset(px, py)) }
                        } else if (pos + 3.dp.toPx() + text.size.width <= along) {
                            drawText(text, topLeft = Offset(pos + 3.dp.toPx(), edge + dir * 5.dp.toPx() - text.size.height))
                        }
                    }
                    i++
                }
            }
        }
        if (guidesOn) {
            val half = 6.dp.toPx()
            val depth = 10.dp.toPx()
            guides.forEach { f ->
                val pos = f * along
                val tip = at(pos, 0f)
                val a = at(pos - half, depth)
                val b = at(pos + half, depth)
                drawPath(Path().apply { moveTo(tip.x, tip.y); lineTo(a.x, a.y); lineTo(b.x, b.y); close() }, Color(Tokens.mapAccent))
            }
        }
    }
}

private fun Modifier.guideGestures(
    vertical: Boolean,
    guides: State<List<Float>>,
    canAdd: State<Boolean>,
    onGuides: State<(List<Float>) -> Unit>,
    haptic: HapticFeedback,
): Modifier = pointerInput(vertical) {
    awaitEachGesture {
        val down = awaitFirstDown()
        val length = (if (vertical) size.height else size.width).toFloat().coerceAtLeast(1f)
        fun along(o: Offset) = if (vertical) o.y else o.x
        val start = along(down.position) / length
        val reach = 24.dp.toPx() / length
        val list = guides.value
        var index = list.indices.minByOrNull { abs(list[it] - start) }?.takeIf { abs(list[it] - start) <= reach }
        if (index == null) {
            if (!canAdd.value) return@awaitEachGesture
            index = list.size
            onGuides.value(list + start.coerceIn(0f, 1f))
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        } else {
            // On a handle: hold to remove, move to slide.
            val moved: Boolean? = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                var result: Boolean? = null
                while (result == null) {
                    val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                    result = when {
                        c == null || !c.pressed -> false
                        abs(along(c.position) - along(down.position)) > viewConfiguration.touchSlop -> true
                        else -> null
                    }
                }
                result
            }
            if (moved == null) {
                onGuides.value(guides.value.filterIndexed { i, _ -> i != index })
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                do {
                    val e = awaitPointerEvent()
                    e.changes.forEach { it.consume() }
                } while (e.changes.any { it.pressed })
                return@awaitEachGesture
            }
            if (!moved) return@awaitEachGesture
        }
        down.consume()
        val i = index
        var last = along(down.position)
        drag(down.id) { c ->
            c.consume()
            last = along(c.position)
            val now = guides.value
            if (i < now.size) onGuides.value(now.toMutableList().also { it[i] = (last / length).coerceIn(0f, 1f) })
        }
        // Pulled off either end of the ruler: gone.
        val off = 16.dp.toPx()
        if (last < -off || last > length + off) {
            val now = guides.value
            if (i < now.size) onGuides.value(now.filterIndexed { k, _ -> k != i })
        }
    }
}

/**
 * The guide lines over the map: vertical ones across the whole map from the header's ruler, horizontal ones across to
 * the side ruler ([sideLength] long, on the right when [rulerOnRight]). Each carries its distance from the ruler's zero.
 */
@Composable
internal fun GuideLines(guides: Guides, sideLength: Dp, rulerOnRight: Boolean, metresPerDp: Double, units: Units, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val chipStyle = NumberType.coordSmall.copy(fontSize = 10.sp, lineHeight = 12.sp, color = Color.White)
    Canvas(modifier.fillMaxSize()) {
        val plum = Color(Tokens.mapAccent)
        val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
        val stroke = 1.5.dp.toPx()
        val ruler = RulerWidth.toPx()
        val side = sideLength.toPx()
        val pad = 4.dp.toPx()
        fun chip(text: String, x: Float, y: Float) {
            val layout = measurer.measure(text, chipStyle)
            val w = layout.size.width + 2 * pad
            val h = layout.size.height + pad
            val left = x.coerceIn(0f, size.width - w)
            val top = y.coerceIn(0f, size.height - h)
            drawRoundRect(plum, Offset(left, top), Size(w, h), CornerRadius(3.dp.toPx()))
            drawText(layout, topLeft = Offset(left + pad, top + pad / 2))
        }
        fun metres(px: Float) = formatLength(px / density * metresPerDp, units)
        val xs = guides.vertical.map { it * size.width }
        val ys = guides.horizontal.map { it * side }
        xs.forEach { x -> drawLine(plum.copy(alpha = 0.85f), Offset(x, 0f), Offset(x, size.height), stroke, pathEffect = dash) }
        ys.forEach { y ->
            val from = if (rulerOnRight) 0f else ruler
            val to = if (rulerOnRight) size.width - ruler else size.width
            drawLine(plum.copy(alpha = 0.85f), Offset(from, y), Offset(to, y), stroke, pathEffect = dash)
        }
        // Below the project tab hanging from the header, which would hide it.
        xs.forEach { x -> chip(metres(x), x + pad, 56.dp.toPx()) }
        ys.forEach { y ->
            val text = metres(y)
            val w = measurer.measure(text, chipStyle).size.width + 2 * pad
            chip(text, if (rulerOnRight) size.width - ruler - w - pad else ruler + pad, y - 20.dp.toPx())
        }
        xs.forEach { x ->
            ys.forEach { y ->
                drawCircle(Color.White, 5.dp.toPx(), Offset(x, y))
                drawCircle(plum, 5.dp.toPx(), Offset(x, y), style = Stroke(2.dp.toPx()))
            }
        }
    }
}
