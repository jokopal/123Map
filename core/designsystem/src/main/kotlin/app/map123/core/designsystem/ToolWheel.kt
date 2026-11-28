package app.map123.core.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class WheelItem(val icon: ImageVector, val contentDescription: String, val onClick: () -> Unit)

/** Item centre angles in degrees, spread evenly over the half circle (180° = left, 0° = right). */
internal fun wheelAngles(n: Int): List<Double> = List(n) { i -> 180.0 - (i + 0.5) * 180.0 / n }

/**
 * Half wheel docked on a baseline: a primary hub in the middle and tools on the arc around it.
 * The outer edge carries protractor ticks every 10°, a nod to the surveyor's protractor.
 * The flat side is the bottom edge of the composable; place it on the baseline strip.
 */
@Composable
fun ToolWheel(
    items: List<WheelItem>,
    hubIcon: ImageVector,
    hubContentDescription: String,
    onHub: () -> Unit,
    modifier: Modifier = Modifier,
    radius: Dp = 112.dp,
) {
    val hubRadius = radius * 0.36f
    val ringInner = hubRadius + 6.dp
    val itemRadius = (ringInner + radius) / 2
    val glass = Color(Tokens.glass)
    val line = Color(Tokens.hairline)
    Box(modifier.size(radius * 2, radius).testTag("tool_wheel")) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height)
            val r = size.height
            val ri = ringInner.toPx()
            val hair = 1f // one physical pixel
            // Ring body
            val ring = Path().apply {
                arcTo(Rect(c, r), 180f, 180f, forceMoveTo = true)
                lineTo(c.x + ri, c.y)
                arcTo(Rect(c, ri), 0f, -180f, forceMoveTo = false)
                close()
            }
            drawPath(ring, glass)
            drawPath(ring, line, style = Stroke(hair))
            // Protractor ticks on the outer edge: long every 30°, short every 10°.
            for (deg in 10 until 180 step 10) {
                val a = deg * PI / 180
                val len = if (deg % 30 == 0) 7.dp.toPx() else 3.5.dp.toPx()
                val dir = Offset(cos(a).toFloat(), -sin(a).toFloat())
                drawLine(line, c + dir * (r - len), c + dir * (r - hair), hair)
            }
            // Sector separators between tools.
            val n = items.size
            for (i in 1 until n) {
                val a = (180.0 - i * 180.0 / n) * PI / 180
                val dir = Offset(cos(a).toFloat(), -sin(a).toFloat())
                drawLine(line, c + dir * (ri + 10.dp.toPx()), c + dir * (r - 12.dp.toPx()), hair)
            }
        }
        val angles = wheelAngles(items.size)
        items.forEachIndexed { i, item ->
            val a = angles[i] * PI / 180
            val x = radius + itemRadius * cos(a).toFloat() - 24.dp
            val y = radius - itemRadius * sin(a).toFloat() - 24.dp
            IconButton(
                onClick = item.onClick,
                modifier = Modifier.offset(x, y).size(48.dp),
                colors = IconButtonDefaults.iconButtonColors(contentColor = Color(Tokens.onSurface)),
            ) { Icon(item.icon, contentDescription = item.contentDescription) }
        }
        // Hub: a half disc in the brand colour, icon centred in its visible half.
        val halfDisc = GenericShape { s, _ -> arcTo(Rect(Offset(s.width / 2, s.height), s.height), 180f, 180f, true); close() }
        Surface(
            onClick = onHub,
            shape = halfDisc,
            color = Color(Tokens.primary),
            contentColor = Color(Tokens.onPrimary),
            modifier = Modifier.align(Alignment.BottomCenter).size(hubRadius * 2, hubRadius).testTag("tool_wheel_hub"),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(hubIcon, contentDescription = hubContentDescription, modifier = Modifier.offset(y = hubRadius * 0.18f))
            }
        }
    }
}

private fun Rect(center: Offset, radius: Float) = Rect(center.x - radius, center.y - radius, center.x + radius, center.y + radius)
