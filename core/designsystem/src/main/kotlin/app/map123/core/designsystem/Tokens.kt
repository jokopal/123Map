package app.map123.core.designsystem

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import app.map123.core.model.FixQuality

/** Light, dark, high contrast for sunlight (U-03/U-04), or whatever the phone uses. */
enum class ThemeMode { LIGHT, DARK, CONTRAST, SYSTEM }

/** Colours that change with the theme (docs/brand/tokens-proposal.md). [large]: glove-sized buttons. */
data class Palette(
    val dark: Boolean,
    val large: Boolean,
    val primary: Long,
    val onPrimary: Long,
    val surface: Long,
    val onSurface: Long,
    val stripSurface: Long,
    val stripDivider: Long,
    val mapControlSurface: Long,
    val topBar: Long,
    val onTopBar: Long,
    val primaryContainer: Long,
    val onPrimaryContainer: Long,
    val secondary: Long,
    val onSecondary: Long,
    val onSurfaceVariant: Long,
    val outline: Long,
    val mapControlOutline: Long,
    val hairline: Long,
    val glass: Long,
    val glassStrip: Long,
    val paper: Long,
)

val LightPalette = Palette(
    dark = false, large = false,
    primary = 0xFF4A1F5E, onPrimary = 0xFFFFFFFF, surface = 0xFFFFFFFF, onSurface = 0xFF1E1A22,
    stripSurface = 0xFFF7F4F9, stripDivider = 0xFFCEC5D5, mapControlSurface = 0xFFFFFFFF,
    topBar = 0xFF4A1F5E, onTopBar = 0xFFFFFFFF, primaryContainer = 0xFFEFE4F6, onPrimaryContainer = 0xFF2E1240,
    secondary = 0xFFD7BCE8, onSecondary = 0xFF2E1240, onSurfaceVariant = 0xFF5C5463, outline = 0xFF7A7182,
    mapControlOutline = 0xFFD4CCDA,
    // 1 physical pixel of ink at ~30%, the edge of every floating element.
    hairline = 0x4D1E1A22,
    // Near-opaque so text stays readable over the map.
    glass = 0xF5FFFFFF, glassStrip = 0xF5F7F4F9, paper = 0xFFFBF8F2,
)

val DarkPalette = Palette(
    dark = true, large = false,
    primary = 0xFFD7BCE8, onPrimary = 0xFF2E1240, surface = 0xFF17141A, onSurface = 0xFFECE6F0,
    stripSurface = 0xFF221E26, stripDivider = 0xFF4A4350, mapControlSurface = 0xFF2A2530,
    topBar = 0xFF2A1236, onTopBar = 0xFFFFFFFF, primaryContainer = 0xFF3D1A4E, onPrimaryContainer = 0xFFEFE4F6,
    secondary = 0xFF5E3A72, onSecondary = 0xFFF4ECF9, onSurfaceVariant = 0xFFBDB3C4, outline = 0xFF958C9C,
    mapControlOutline = 0xFF4A4350, hairline = 0x40FFFFFF,
    glass = 0xF5221E26, glassStrip = 0xF5221E26, paper = 0xFF1E1A22,
)

/** Black on white, opaque edges and bigger buttons: for full sun and gloves. */
val ContrastPalette = Palette(
    dark = false, large = true,
    primary = 0xFF2E1240, onPrimary = 0xFFFFFFFF, surface = 0xFFFFFFFF, onSurface = 0xFF000000,
    stripSurface = 0xFFFFFFFF, stripDivider = 0xFF1E1A22, mapControlSurface = 0xFFFFFFFF,
    topBar = 0xFF2E1240, onTopBar = 0xFFFFFFFF, primaryContainer = 0xFFEFE4F6, onPrimaryContainer = 0xFF000000,
    secondary = 0xFFD7BCE8, onSecondary = 0xFF000000, onSurfaceVariant = 0xFF1E1A22, outline = 0xFF000000,
    mapControlOutline = 0xFF000000, hairline = 0xFF000000,
    glass = 0xFFFFFFFF, glassStrip = 0xFFFFFFFF, paper = 0xFFFFFFFF,
)

fun paletteFor(mode: ThemeMode, systemDark: Boolean): Palette = when (mode) {
    ThemeMode.LIGHT -> LightPalette
    ThemeMode.DARK -> DarkPalette
    ThemeMode.CONTRAST -> ContrastPalette
    ThemeMode.SYSTEM -> if (systemDark) DarkPalette else LightPalette
}

/**
 * Design tokens. Brand: plum + lilac, chosen away from the GNSS fix colours.
 * Theme colours come from [palette], a snapshot state: composition and drawing that read them update when it changes.
 * Fix, track and map-data colours are semantic and the same in every theme.
 */
object Tokens {
    var palette: Palette by mutableStateOf(LightPalette)

    val large get() = palette.large
    val primary get() = palette.primary
    val onPrimary get() = palette.onPrimary
    val surface get() = palette.surface
    val onSurface get() = palette.onSurface
    val stripSurface get() = palette.stripSurface
    val stripDivider get() = palette.stripDivider
    val mapControlSurface get() = palette.mapControlSurface
    val topBar get() = palette.topBar
    val onTopBar get() = palette.onTopBar
    val primaryContainer get() = palette.primaryContainer
    val onPrimaryContainer get() = palette.onPrimaryContainer
    val secondary get() = palette.secondary
    val onSecondary get() = palette.onSecondary
    val onSurfaceVariant get() = palette.onSurfaceVariant
    val outline get() = palette.outline
    val mapControlOutline get() = palette.mapControlOutline
    val hairline get() = palette.hairline
    val glass get() = palette.glass
    val glassStrip get() = palette.glassStrip
    val paper get() = palette.paper

    const val hairlineOnDark: Long = 0x40FFFFFF

    /** REC indicator on plum. */
    const val recording: Long = 0xFFFF8A80

    /** Drawn on the map, whatever the theme. */
    const val mapAccent: Long = 0xFF4A1F5E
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
    if (fix == FixQuality.RTK_FLOAT) Color(0xFF1E1A22) else Color.White
