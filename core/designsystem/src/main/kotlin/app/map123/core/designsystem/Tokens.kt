package app.map123.core.designsystem

import androidx.compose.ui.graphics.Color
import app.map123.core.model.FixQuality

/**
 * Design tokens, light scheme (docs/brand/tokens-proposal.md). Brand: plum + lilac, chosen away from the
 * GNSS fix colours. Fix colours are semantic and must not change with the brand.
 */
object Tokens {
    const val primary: Long = 0xFF4A1F5E
    const val onPrimary: Long = 0xFFFFFFFF
    const val surface: Long = 0xFFFFFFFF
    const val onSurface: Long = 0xFF1E1A22
    const val stripSurface: Long = 0xFFF7F4F9
    const val stripDivider: Long = 0xFFCEC5D5
    const val mapControlSurface: Long = 0xFFFFFFFF

    const val topBar: Long = 0xFF4A1F5E
    const val onTopBar: Long = 0xFFFFFFFF
    const val primaryContainer: Long = 0xFFEFE4F6
    const val onPrimaryContainer: Long = 0xFF2E1240
    const val secondary: Long = 0xFFD7BCE8
    const val onSecondary: Long = 0xFF2E1240
    const val onSurfaceVariant: Long = 0xFF5C5463
    const val outline: Long = 0xFF7A7182
    const val mapControlOutline: Long = 0xFFD4CCDA

    /** Hairline: 1 physical pixel of ink at ~30%, the edge of every floating element. */
    const val hairline: Long = 0x4D1E1A22
    const val hairlineOnDark: Long = 0x40FFFFFF

    /** Floating surfaces over the map: near-opaque so text stays readable in sunlight. */
    const val glass: Long = 0xF5FFFFFF
    const val glassStrip: Long = 0xF5F7F4F9
    /** Field-book header. */
    const val paper: Long = 0xFFFBF8F2

    /** REC indicator on plum. */
    const val recording: Long = 0xFFFF8A80
    const val trackLine: Long = 0xFF4A1F5E
    const val trackCasing: Long = 0xFFFFFFFF
    const val stationFill: Long = 0xFFFFFFFF
    const val stationRing: Long = 0xFF4A1F5E

    const val fixRtk: Long = 0xFF1B873F
    const val fixFloat: Long = 0xFFE0A100
    const val fixDgps: Long = 0xFF1F6FEB
    const val fixSingle: Long = 0xFFD1242F
    const val fixNone: Long = 0xFF6E7781

    /** Outline for the amber FLOAT badge: amber alone is only 2.1:1 against the light strip. */
    const val fixFloatOutline: Long = 0xFF8A6400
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
