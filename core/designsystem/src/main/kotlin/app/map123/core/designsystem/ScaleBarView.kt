package app.map123.core.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.map123.core.geo.ScaleBarSpec

/** Scale bar for the baseline strip: label, then a fine bracket with end ticks and a mid tick. */
@Composable
fun ScaleBarView(spec: ScaleBarSpec?, modifier: Modifier = Modifier) {
    if (spec == null) return
    val ink = Color(Tokens.onSurface)
    val width = with(LocalDensity.current) { spec.widthPx.toDp() }
    Row(modifier.testTag("scale_bar"), verticalAlignment = Alignment.CenterVertically) {
        Text(text = spec.label, color = ink, style = NumberType.coordSmall, modifier = Modifier.padding(end = 6.dp))
        Canvas(Modifier.width(width).height(8.dp)) {
            val stroke = 1.2.dp.toPx()
            val y = size.height - stroke / 2
            val path = Path().apply {
                moveTo(stroke / 2, 0f)
                lineTo(stroke / 2, y)
                lineTo(size.width - stroke / 2, y)
                lineTo(size.width - stroke / 2, 0f)
                moveTo(size.width / 2, size.height * 0.45f)
                lineTo(size.width / 2, y)
            }
            drawPath(path, ink, style = Stroke(width = stroke))
        }
    }
}
