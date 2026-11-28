package app.map123.core.designsystem

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Station positions of the 1-2-3 traverse from the logo, in a unit box. */
private val STATIONS = listOf(Offset(0.12f, 0.82f), Offset(0.46f, 0.18f), Offset(0.88f, 0.62f))

/**
 * How many legs of the 1→2→3 traverse are walked at [phase] (0..3): 0..1 walks leg 1→2, 1..2 leg 2→3,
 * 2..3 holds the finished traverse before it starts again.
 */
internal fun walkedLegs(phase: Float): Float = phase.coerceIn(0f, 2f)

/** The brand's waiting indicator: stations 1, 2, 3 light up in turn, replacing a spinner. */
@Composable
fun PolygonLoader(contentDescription: String, modifier: Modifier = Modifier, size: Dp = 72.dp, color: Color = Color(Tokens.primary)) {
    val phase by rememberInfiniteTransition(label = "polygon").animateFloat(
        initialValue = 0f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 2400, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    val faint = color.copy(alpha = 0.22f)
    Canvas(modifier.size(size).testTag("polygon_loader").semantics { this.contentDescription = contentDescription }) {
        val legs = walkedLegs(phase)
        val pts = STATIONS.map { Offset(it.x * this.size.width, it.y * this.size.height) }
        val stroke = this.size.minDimension * 0.06f
        drawLine(faint, pts[0], pts[1], stroke)
        drawLine(faint, pts[1], pts[2], stroke)
        for (i in 0 until 2) {
            val t = (legs - i).coerceIn(0f, 1f)
            if (t > 0f) drawLine(color, pts[i], pts[i] + (pts[i + 1] - pts[i]) * t, stroke)
        }
        pts.forEachIndexed { i, p -> station(p, stroke, if (legs >= i) color else faint, square = i == 2) }
    }
}

private fun DrawScope.station(at: Offset, stroke: Float, color: Color, square: Boolean) {
    val r = stroke * 1.9f
    if (square) {
        drawRect(Color.White, at - Offset(r, r), Size(2 * r, 2 * r))
        drawRect(color, at - Offset(r, r), Size(2 * r, 2 * r), style = Stroke(stroke))
    } else {
        drawCircle(Color.White, r, at)
        drawCircle(color, r, at, style = Stroke(stroke))
    }
}
