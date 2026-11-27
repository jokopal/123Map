package app.map123.core.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.map123.core.geo.ScaleBarSpec

/** Scale bar drawn as a bracket with its label above; dark ink with a white halo for light and dark maps. */
@Composable
fun ScaleBarView(spec: ScaleBarSpec?, modifier: Modifier = Modifier) {
    if (spec == null) return
    val ink = Color(Tokens.onSurface)
    val width = with(LocalDensity.current) { spec.widthPx.toDp() }
    Column(modifier.testTag("scale_bar")) {
        Text(
            text = spec.label,
            color = ink,
            style = MaterialTheme.typography.labelLarge.copy(shadow = Shadow(Color.White, Offset.Zero, blurRadius = 6f)),
        )
        Canvas(Modifier.width(width).height(8.dp)) {
            val inset = 2.dp.toPx()
            val path = Path().apply {
                moveTo(inset, 0f)
                lineTo(inset, size.height - inset)
                lineTo(size.width - inset, size.height - inset)
                lineTo(size.width - inset, 0f)
            }
            drawPath(path, Color.White, style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round))
            drawPath(path, ink, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}
