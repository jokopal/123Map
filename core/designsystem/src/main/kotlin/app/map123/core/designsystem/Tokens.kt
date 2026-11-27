package app.map123.core.designsystem

import androidx.compose.ui.graphics.Color
import app.map123.core.model.FixQuality

/** Design tokens. Role colors are neutral placeholders until the owner's design is available. */
object Tokens {
    const val primary: Long = 0xFF00695C
    const val onPrimary: Long = 0xFFFFFFFF
    const val surface: Long = 0xFFFFFFFF
    const val onSurface: Long = 0xFF1F2328
    const val stripSurface: Long = 0xFFF6F6F4
    const val stripDivider: Long = 0xFFC9C9C4
    const val mapControlSurface: Long = 0xFFFFFFFF

    const val fixRtk: Long = 0xFF1B873F
    const val fixFloat: Long = 0xFFE0A100
    const val fixDgps: Long = 0xFF1F6FEB
    const val fixSingle: Long = 0xFFD1242F
    const val fixNone: Long = 0xFF6E7781
}

fun fixColor(fix: FixQuality): Color = Color(
    when (fix) {
        FixQuality.RTK_FIX -> Tokens.fixRtk
        FixQuality.RTK_FLOAT -> Tokens.fixFloat
        FixQuality.DGPS, FixQuality.PPS -> Tokens.fixDgps
        FixQuality.SINGLE, FixQuality.ESTIMATED -> Tokens.fixSingle
        else -> Tokens.fixNone
    },
)

/** Label color for text drawn on [fixColor]; dark on the yellow RTK FLOAT badge for WCAG AA contrast. */
fun onFixColor(fix: FixQuality): Color =
    if (fix == FixQuality.RTK_FLOAT) Color(Tokens.onSurface) else Color.White
