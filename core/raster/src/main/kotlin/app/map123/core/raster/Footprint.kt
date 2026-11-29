package app.map123.core.raster

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sqrt

/** Area and zoom levels of the output. x0..y1 are Web Mercator units (0..1, y southwards). */
internal class Footprint(val x0: Double, val y0: Double, val x1: Double, val y1: Double, val nativeZoom: Int, val pixelSize: Double, val clipped: Boolean) {
    val west = Mercator.lon(x0)
    val east = Mercator.lon(x1)
    val north = Mercator.lat(y0)
    val south = Mercator.lat(y1)

    /** Lowest zoom worth storing: the whole raster fits in one tile. */
    val minZoom: Int = floor(ln(1 / maxOf(x1 - x0, y1 - y0, 1e-12)) / ln(2.0)).toInt().coerceIn(0, MAX_ZOOM)

    fun tiles(z: Int): TileRect {
        val n = 1 shl z
        fun index(v: Double) = floor(v * n).toInt().coerceIn(0, n - 1)
        // Half an output pixel: edges sampled at a finite number of points may bulge a little.
        val pad = 0.5 / n / Mercator.TILE
        return TileRect(index(x0 - pad), index(y0 - pad), index(x1 + pad), index(y1 + pad))
    }

    companion object {
        const val MAX_ZOOM = 22
        private const val SAMPLES = 64

        /** An output pixel may be this much bigger than a source pixel before the next zoom is used. */
        private const val MAX_ENLARGE = 1.2

        fun of(r: GeoRaster, crs: RasterCrs): Footprint {
            val (px0, py0, px1, py1) = r.valid
            var x0 = Double.MAX_VALUE
            var y0 = Double.MAX_VALUE
            var x1 = -Double.MAX_VALUE
            var y1 = -Double.MAX_VALUE
            var missing = 0
            for (j in 0..SAMPLES) {
                var lastLon = Double.NaN
                for (i in 0..SAMPLES) {
                    val px = px0 + (px1 - px0) * i / SAMPLES
                    val py = py0 + (py1 - py0) * j / SAMPLES
                    val p = crs.toWgs84(r.epsg, r.toCrs.x(px, py), r.toCrs.y(px, py))
                    if (p == null || !p.lat.isFinite() || !p.lon.isFinite()) {
                        missing++
                        continue
                    }
                    if (abs(p.lon - lastLon) > 180) throw RasterException(RasterError.CRS_UNSUPPORTED, "the raster crosses the antimeridian")
                    lastLon = p.lon
                    val x = Mercator.x(p.lon)
                    val y = Mercator.y(p.lat)
                    x0 = minOf(x0, x)
                    x1 = maxOf(x1, x)
                    y0 = minOf(y0, y)
                    y1 = maxOf(y1, y)
                }
            }
            if (x0 > x1) throw RasterException(RasterError.CRS_UNSUPPORTED, "the position is outside the range of EPSG:${r.epsg}")
            val size = pixelSize(r, crs)
            val zoom = ceil(ln(1 / (size * MAX_ENLARGE * Mercator.TILE)) / ln(2.0)).coerceIn(0.0, MAX_ZOOM.toDouble()).toInt()
            return Footprint(x0.coerceIn(0.0, 1.0), y0.coerceIn(0.0, 1.0), x1.coerceIn(0.0, 1.0), y1.coerceIn(0.0, 1.0), zoom, size, missing > 0)
        }

        /** Side of a source pixel in Mercator units: the smallest of a few places. */
        private fun pixelSize(r: GeoRaster, crs: RasterCrs): Double {
            val (px0, py0, px1, py1) = r.valid
            // Steps of at most a pixel, always inside the raster.
            val dx = minOf(1.0, px1 - px0)
            val dy = minOf(1.0, py1 - py0)
            fun at(px: Double, py: Double): Pt? = crs.toWgs84(r.epsg, r.toCrs.x(px, py), r.toCrs.y(px, py))
                ?.takeIf { abs(it.lat) <= Mercator.MAX_LAT }?.let { Pt(Mercator.x(it.lon), Mercator.y(it.lat)) }
            var best = Double.MAX_VALUE
            for (i in 0..4) for (j in 0..4) {
                val px = px0 + (px1 - px0 - dx) * i / 4
                val py = py0 + (py1 - py0 - dy) * j / 4
                val o = at(px, py) ?: continue
                val u = at(px + dx, py) ?: continue
                val v = at(px, py + dy) ?: continue
                val area = abs((u.x - o.x) * (v.y - o.y) - (u.y - o.y) * (v.x - o.x)) / (dx * dy)
                if (area > 0) best = minOf(best, sqrt(area))
            }
            return if (best < Double.MAX_VALUE) best else throw RasterException(RasterError.CRS_UNSUPPORTED, "the pixel size cannot be determined in EPSG:${r.epsg}")
        }
    }
}

/** Inclusive tile range of one zoom, XYZ numbering. */
internal data class TileRect(val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
    val count get() = (x1 - x0 + 1).toLong() * (y1 - y0 + 1)
    fun parent() = TileRect(x0 shr 1, y0 shr 1, x1 shr 1, y1 shr 1)
}
