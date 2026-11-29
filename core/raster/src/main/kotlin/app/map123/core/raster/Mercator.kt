package app.map123.core.raster

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan

/** Web Mercator as a unit square: x 0..1 eastwards, y 0..1 southwards. */
internal object Mercator {
    const val MAX_LAT = 85.05112877980659
    const val TILE = 256

    fun x(lon: Double) = (lon + 180) / 360
    fun y(lat: Double) = (1 - ln(tan(PI / 4 + Math.toRadians(lat.coerceIn(-MAX_LAT, MAX_LAT)) / 2)) / PI) / 2
    fun lon(x: Double) = x * 360 - 180
    fun lat(y: Double) = Math.toDegrees(atan(sinh(PI * (1 - 2 * y))))
}
