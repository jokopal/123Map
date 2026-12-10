package app.map123.feature.map

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow

/** Camera actions the UI can ask of the map. Safe to call once the map is ready. */
interface MapCommands {
    fun zoomIn()
    fun zoomOut()
    fun resetNorth()
    fun flyTo(lat: Double, lon: Double, zoom: Double)

    /** Centres on a position, zooming in to at least [minZoom] but never zooming out. */
    fun centerOn(lat: Double, lon: Double, minZoom: Double)

    /** Shows the user's position in [colorArgb] (the fix colour), facing [heading] (degrees from true north) when known. */
    fun showPosition(lat: Double, lon: Double, colorArgb: Int, heading: Float? = null)

    /** Turns the map so that [bearing] (degrees from north) points up, without animation (follow the compass). */
    fun rotateTo(bearing: Double) = Unit

    fun hidePosition()

    /** Marks a place being previewed (choosing the CRS of an import). */
    fun showMarker(lat: Double, lon: Double) = Unit

    fun hideMarker() = Unit

    /** Positions of the offline team's members (R3), each with its name; an empty list hides them. */
    fun showTeam(members: List<TeamMark>) = Unit

    /** Frames [bounds] (zoom to layer). */
    fun fitBounds(bounds: Bounds)

    /** What the screen shows now, for "download this area". */
    fun visibleBounds(): Bounds?

    fun zoom(): Double
}

/** Camera snapshot for overlays. [metersPerDp] is ground metres per density-independent pixel. */
/** [bounds] is what the screen shows; [moving] while a gesture or animation runs. */
data class CameraInfo(
    val latitude: Double, val zoom: Double, val bearing: Double, val metersPerDp: Double, val bounds: Bounds? = null, val moving: Boolean = false,
)

private const val EARTH_CIRCUMFERENCE_M = 40075016.686

/** Web Mercator ground resolution; MapLibre zoom levels are defined on 512 dp tiles. */
internal fun metersPerPixel(latitude: Double, zoom: Double, tileSize: Double = 512.0): Double =
    EARTH_CIRCUMFERENCE_M * cos(latitude * PI / 180.0) / (tileSize * 2.0.pow(zoom))

/** A team member on the map; [stale] when the last position is old (drawn grey). */
data class TeamMark(val name: String, val lat: Double, val lon: Double, val stale: Boolean = false)
