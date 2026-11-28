package app.map123.feature.map

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan

/** Geographic box in degrees (WGS84). */
data class Bounds(val west: Double, val south: Double, val east: Double, val north: Double) {
    init {
        require(west <= east && south <= north) { "bad bounds $this" }
    }

    fun toCsv() = "$west,$south,$east,$north"

    companion object {
        val WORLD = Bounds(-180.0, -MAX_LAT, 180.0, MAX_LAT)

        fun parseCsv(text: String?): Bounds? = runCatching {
            val p = text!!.split(',').map { it.trim().toDouble() }
            Bounds(p[0], p[1], p[2], p[3])
        }.getOrNull()
    }
}

/** Web Mercator stops here; tiles beyond do not exist. */
const val MAX_LAT = 85.05112878

/** XYZ (Google/OSM) tile scheme: y grows southwards. */
object TileMath {
    fun lonToX(lon: Double, z: Int): Int {
        val n = 1 shl z
        return floor((lon + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)
    }

    fun latToY(lat: Double, z: Int): Int {
        val n = 1 shl z
        val r = lat.coerceIn(-MAX_LAT, MAX_LAT) * PI / 180.0
        return floor((1.0 - ln(tan(r) + 1.0 / cos(r)) / PI) / 2.0 * n).toInt().coerceIn(0, n - 1)
    }

    fun xToLon(x: Int, z: Int): Double = x.toDouble() / (1 shl z) * 360.0 - 180.0

    fun yToLat(y: Int, z: Int): Double = atan(sinh(PI * (1.0 - 2.0 * y / (1 shl z)))) * 180.0 / PI

    fun tileBounds(z: Int, x: Int, y: Int) = Bounds(xToLon(x, z), yToLat(y + 1, z), xToLon(x + 1, z), yToLat(y, z))

    /** EPSG:3857 box of a tile, for WMS GetMap. */
    fun tileBboxMercator(z: Int, x: Int, y: Int): DoubleArray {
        val size = 2 * ORIGIN / (1 shl z)
        return doubleArrayOf(-ORIGIN + x * size, ORIGIN - (y + 1) * size, -ORIGIN + (x + 1) * size, ORIGIN - y * size)
    }

    /** MBTiles stores rows bottom-up (TMS). */
    fun tmsRow(z: Int, y: Int) = (1 shl z) - 1 - y

    fun ranges(b: Bounds, minZoom: Int, maxZoom: Int): List<TileRange> = (minZoom..maxZoom).map { z ->
        TileRange(z, lonToX(b.west, z), lonToX(b.east, z), latToY(b.north, z), latToY(b.south, z))
    }

    fun count(ranges: List<TileRange>): Long = ranges.sumOf { it.count }

    private const val ORIGIN = 20037508.342789244
}

data class TileRange(val z: Int, val xMin: Int, val xMax: Int, val yMin: Int, val yMax: Int) {
    val count: Long get() = (xMax - xMin + 1).toLong() * (yMax - yMin + 1)

    fun tiles(): Sequence<Tile> = sequence {
        for (x in xMin..xMax) for (y in yMin..yMax) yield(Tile(z, x, y))
    }
}

data class Tile(val z: Int, val x: Int, val y: Int)
