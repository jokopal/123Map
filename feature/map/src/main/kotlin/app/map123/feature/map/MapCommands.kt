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
}

/** Camera snapshot for overlays. [metersPerDp] is ground metres per density-independent pixel. */
data class CameraInfo(val latitude: Double, val zoom: Double, val bearing: Double, val metersPerDp: Double)

private const val EARTH_CIRCUMFERENCE_M = 40075016.686

/** Web Mercator ground resolution; MapLibre zoom levels are defined on 512 dp tiles. */
internal fun metersPerPixel(latitude: Double, zoom: Double, tileSize: Double = 512.0): Double =
    EARTH_CIRCUMFERENCE_M * cos(latitude * PI / 180.0) / (tileSize * 2.0.pow(zoom))
