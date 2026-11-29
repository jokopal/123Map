package app.map123.core.designsystem

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker1D
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** The bottom corner the wheel sits in: under the thumb of that hand. */
enum class WheelSide { LEFT, RIGHT }

/** [hubIcon] is what the hub shows while this tool is selected. */
data class WheelTool(val icon: ImageVector, val label: String, val hubIcon: ImageVector = icon, val onClick: () -> Unit)

private const val HUB = 0.39f
private const val RING_INNER = 0.43f
private const val TICK_DEG = 5
private const val VISIBLE_DEG = 48f
private val LensSize = 54.dp
private val ItemSize = 48.dp

/** How far tool [i] is from the index when the wheel is turned to [position]; the shorter way round of [n] tools. */
internal fun wheelOffset(i: Int, position: Float, n: Int): Float {
    val d = i - position
    return d - n * floor(d / n + 0.5f)
}

/** Where a tool that far from the index is drawn: degrees counter-clockwise from the right; later tools are higher up. */
internal fun wheelAngle(offset: Float, stepDeg: Float, side: WheelSide): Float =
    if (side == WheelSide.RIGHT) 135f - offset * stepDeg else 45f + offset * stepDeg

/** Degrees between two tools: a finger apart, also on small wheels. */
internal fun wheelStep(itemRadius: Dp): Float = max(22.5f, Math.toDegrees(54.0 / itemRadius.value).toFloat())

/** The tool to stop at when the finger leaves with [velocity] tools per second. */
internal fun wheelTarget(position: Float, velocity: Float): Int = (position + (velocity * 0.15f).coerceIn(-3f, 3f)).roundToInt()

/**
 * Quarter wheel in a bottom corner. Dragging turns it and it snaps to a tool; tapping a tool turns the wheel to it.
 * The tool at the index is named beside the wheel and run by the hub (or by tapping it). Screen readers reach every
 * tool through actions on the wheel.
 */
@Composable
fun RotaryWheel(tools: List<WheelTool>, side: WheelSide, modifier: Modifier = Modifier, radius: Dp = 214.dp) {
    if (tools.isEmpty()) return
    val n = tools.size
    var kept by rememberSaveable(n) { mutableIntStateOf(0) }
    var position by remember(n) { mutableFloatStateOf(kept.toFloat()) }
    val scope = rememberCoroutineScope()
    var turning by remember { mutableStateOf<Job?>(null) }
    val haptic = LocalHapticFeedback.current
    val now = Math.floorMod(position.roundToInt(), n)
    LaunchedEffect(now) {
        if (now != kept) {
            kept = now
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    fun turnTo(target: Float) {
        turning?.cancel()
        turning = scope.launch {
            animate(position, target, animationSpec = spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow)) { v, _ -> position = v }
        }
    }

    val hub = radius * HUB
    val ringInner = radius * RING_INNER
    val itemRadius = (ringInner + radius) / 2
    val step = wheelStep(itemRadius)
    val right = side == WheelSide.RIGHT
    val corner = if (right) AbsoluteAlignment.BottomRight else AbsoluteAlignment.BottomLeft
    val quarter = remember(right) { quarterShape(right) }
    val latest by rememberUpdatedState(tools)

    Box(modifier.size(radius).testTag("tool_wheel")) {
        Canvas(Modifier.fillMaxSize()) {
            // Index: a triangle outside the rim, pointing at the selected tool.
            val c = centre(size, right)
            val dir = unit(wheelAngle(0f, step, side))
            val across = Offset(-dir.y, dir.x) * 8.dp.toPx()
            val tip = c + dir * (size.width + 1.dp.toPx())
            val base = c + dir * (size.width + 12.dp.toPx())
            val a = base + across
            val b = base - across
            drawPath(Path().apply { moveTo(tip.x, tip.y); lineTo(a.x, a.y); lineTo(b.x, b.y); close() }, Color(Tokens.primary))
        }
        SelectedLabel(tools[now].label, radius, right)
        val description = stringResource(R.string.cd_tool_wheel, tools[now].label)
        Box(
            Modifier
                .fillMaxSize()
                .clip(quarter) // touches outside the disc stay with the map
                .semantics {
                    contentDescription = description
                    customActions = tools.mapIndexed { i, t ->
                        CustomAccessibilityAction(t.label) {
                            turnTo(position + wheelOffset(i, position, n))
                            t.onClick()
                            true
                        }
                    }
                }
                .pointerInput(side, n, step) {
                    val c = Offset(if (right) size.width.toFloat() else 0f, size.height.toFloat())
                    fun angle(p: Offset) = (atan2(c.y - p.y, p.x - c.x) * 180 / PI).toFloat()
                    val speed = VelocityTracker1D(isDataDifferential = false)
                    val settle = { turnTo(wheelTarget(position, speed.calculateVelocity()).toFloat()) }
                    detectDragGestures(
                        onDragStart = { turning?.cancel(); speed.resetTracking() },
                        onDragEnd = settle,
                        onDragCancel = settle,
                    ) { change, _ ->
                        var d = angle(change.position) - angle(change.previousPosition)
                        change.consume()
                        if (d > 180f) d -= 360f
                        if (d < -180f) d += 360f
                        position += (if (right) d else -d) / step
                        speed.addDataPoint(change.uptimeMillis, position)
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val line = Color(Tokens.hairline)
                val c = centre(size, right)
                val r = size.width
                val ring = quarterRing(c, r, ringInner.toPx(), right)
                drawPath(ring, Color(Tokens.glass))
                drawPath(ring, line, style = Stroke(2f)) // half of it is clipped at the rim
                // Ticks turn with the wheel: one per 5°, long every 15°.
                val index = wheelAngle(0f, step, side)
                val turn = position * step * (if (right) 1 else -1)
                for (k in 0 until 360 / TICK_DEG) {
                    val a = index + turn + k * TICK_DEG
                    val shown = Math.floorMod(a.roundToInt(), 360).let { if (right) it in 88..182 else it <= 92 || it >= 358 }
                    if (!shown) continue
                    val len = (if (k % 3 == 0) 9.dp else 5.dp).toPx()
                    val dir = unit(a)
                    drawLine(Color(Tokens.outline), c + dir * (r - len), c + dir * (r - 1f), 1f)
                }
                val at = c + unit(index) * itemRadius.toPx()
                drawCircle(Color(Tokens.primaryContainer), LensSize.toPx() / 2, at)
                drawCircle(Color(Tokens.primary), LensSize.toPx() / 2, at, style = Stroke(1.dp.toPx()))
            }
            tools.forEachIndexed { i, tool ->
                val offset = wheelOffset(i, position, n)
                if (abs(offset * step) > VISIBLE_DEG) return@forEachIndexed
                val dir = unit(wheelAngle(offset, step, side))
                val x = (if (right) radius else 0.dp) + itemRadius * dir.x - ItemSize / 2
                val y = radius + itemRadius * dir.y - ItemSize / 2
                val atIndex = i == now
                key(i) {
                    Box(
                        Modifier
                            .absoluteOffset(x, y)
                            .size(ItemSize)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) {
                                val away = wheelOffset(i, position, n)
                                if (abs(away) < 0.1f) latest[i].onClick() else turnTo(position + away)
                            }
                            .semantics { selected = atIndex }
                            .alpha((1.6f - abs(offset) * 0.45f).coerceIn(0.35f, 1f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            tool.icon, tool.label, Modifier.size(if (atIndex) 28.dp else 24.dp),
                            tint = Color(if (atIndex) Tokens.primary else Tokens.onSurface),
                        )
                    }
                }
            }
            val run = stringResource(R.string.cd_run_tool, tools[now].label)
            Box(
                Modifier
                    .align(corner)
                    .size(hub)
                    .clip(quarter)
                    .background(Color(Tokens.primary))
                    .clickable(role = Role.Button) { latest[Math.floorMod(position.roundToInt(), n)].onClick() }
                    .semantics { contentDescription = run }
                    .testTag("tool_wheel_hub"),
            ) {
                val inset = hub * 0.42f - 16.dp
                Icon(
                    tools[now].hubIcon, null,
                    Modifier.align(corner).absoluteOffset(x = if (right) -inset else inset, y = -inset).size(32.dp),
                    tint = Color(Tokens.onPrimary),
                )
            }
        }
    }
}

/** Name of the selected tool, outside the rim at the index. */
@Composable
private fun SelectedLabel(text: String, radius: Dp, right: Boolean) {
    Text(
        text,
        Modifier
            .layout { measurable, constraints ->
                val p = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = max(constraints.maxWidth, 160.dp.roundToPx())))
                layout(0, 0) {
                    val d = (radius + 16.dp).toPx() * 0.7071f
                    val x = if (right) radius.toPx() - d - p.width else d
                    p.place(x.roundToInt(), (radius.toPx() - d - p.height).roundToInt())
                }
            }
            .background(Color(Tokens.onSurface), RoundedCornerShape(15.dp))
            .padding(horizontal = 14.dp, vertical = 5.dp)
            .testTag("tool_wheel_label"),
        color = Color(Tokens.surface), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

private fun centre(size: Size, right: Boolean) = Offset(if (right) size.width else 0f, size.height)

private fun unit(deg: Float) = (deg * PI / 180).let { Offset(cos(it).toFloat(), -sin(it).toFloat()) }

private fun circle(c: Offset, r: Float) = Rect(c.x - r, c.y - r, c.x + r, c.y + r)

/** Quarter disc whose centre is the bottom right (or left) corner. */
private fun quarterShape(right: Boolean) = GenericShape { s, _ ->
    val c = centre(s, right)
    moveTo(c.x, c.y)
    arcTo(circle(c, s.width), if (right) 180f else 270f, 90f, false)
    close()
}

private fun quarterRing(c: Offset, r: Float, inner: Float, right: Boolean) = Path().apply {
    val start = if (right) 180f else 270f
    arcTo(circle(c, r), start, 90f, true)
    arcTo(circle(c, inner), start + 90f, -90f, false)
    close()
}
