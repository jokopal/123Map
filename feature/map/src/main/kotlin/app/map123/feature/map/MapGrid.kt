package app.map123.feature.map

import app.map123.core.model.LatLon
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToLong

/** The CRS a grid is drawn in (M-08): degrees, or metres of a projection. */
interface GridCrs {
    val geographic: Boolean

    /** x, y (longitude, latitude when [geographic]); null outside the range of the CRS. */
    fun forward(lat: Double, lon: Double): DoubleArray?

    fun inverse(x: Double, y: Double): LatLon?
}

/** Coordinate grid lines with labels at the bottom and left edge, as GeoJSON for [MapData.grid]. */
object MapGrid {
    internal const val LABEL = "t"

    /** Lines across the longer side of the screen. */
    private const val TARGET_LINES = 5.0
    private const val MAX_LINES = 40
    private const val SEGMENTS = 24
    private const val EDGE = 8
    private const val MIN_ZOOM = 4.0

    /** Degrees: 10°, 5°, 2°, 1°, then minutes, then seconds; below a second, 1-2-5 decimals. */
    private val DEGREE_STEPS = doubleArrayOf(10.0, 5.0, 2.0, 1.0) +
        doubleArrayOf(30.0, 20.0, 10.0, 5.0, 2.0, 1.0).map { it / 60 } +
        doubleArrayOf(30.0, 20.0, 10.0, 5.0, 2.0, 1.0).map { it / 3600 }

    /** About [TARGET_LINES] lines over [span]. */
    internal fun step(span: Double, geographic: Boolean): Double {
        val raw = span / TARGET_LINES
        if (geographic && raw >= DEGREE_STEPS.last() && raw <= DEGREE_STEPS.first()) return DEGREE_STEPS.reversed().first { it >= raw * 0.999 }
        val p = 10.0.pow(floor(log10(raw)))
        val m = raw / p
        return p * when {
            m < 1.5 -> 1.0
            m < 3.5 -> 2.0
            m < 7.5 -> 5.0
            else -> 10.0
        }
    }

    /** Empty when zoomed out too far or when the CRS does not reach the view. */
    fun geoJson(bounds: Bounds, zoom: Double, crs: GridCrs): String {
        if (zoom < MIN_ZOOM) return MapData.EMPTY
        var minX = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE
        var minY = Double.MAX_VALUE
        var maxY = -Double.MAX_VALUE
        var reached = 0
        // A projection bends the screen edges: sample them.
        for (i in 0..EDGE) for (j in 0..EDGE) {
            if (i in 1 until EDGE && j in 1 until EDGE) continue
            val lat = bounds.south + (bounds.north - bounds.south) * i / EDGE
            val lon = bounds.west + (bounds.east - bounds.west) * j / EDGE
            val p = crs.forward(lat, lon)?.takeIf { it[0].isFinite() && it[1].isFinite() } ?: continue
            reached++
            minX = minOf(minX, p[0]); maxX = maxOf(maxX, p[0]); minY = minOf(minY, p[1]); maxY = maxOf(maxY, p[1])
        }
        if (reached < 4 || maxX <= minX || maxY <= minY) return MapData.EMPTY
        val s = step(max(maxX - minX, maxY - minY), crs.geographic)
        if ((maxX - minX) / s > MAX_LINES || (maxY - minY) / s > MAX_LINES) return MapData.EMPTY
        val parts = ArrayList<String>()
        fun inside(p: LatLon) = p.lat in bounds.south..bounds.north && p.lon in bounds.west..bounds.east
        fun add(points: List<LatLon>, text: String) {
            if (points.size < 2) return
            parts += """{"type":"Feature","geometry":{"type":"LineString","coordinates":[${points.joinToString(",") { "[${it.lon},${it.lat}]" }}]},"properties":{}}"""
            // The label where the line enters the screen: bottom for x, left for y.
            points.firstOrNull(::inside)?.let { at ->
                parts += """{"type":"Feature","geometry":{"type":"Point","coordinates":[${at.lon},${at.lat}]},"properties":{"$LABEL":${JSONObject.quote(text)}}}"""
            }
        }
        // Counted in steps, not summed: no drift in the labels.
        for (k in ceil(minX / s).toLong()..floor(maxX / s).toLong()) {
            val x = k * s
            add((0..SEGMENTS).mapNotNull { crs.inverse(x, minY + (maxY - minY) * it / SEGMENTS) }, label(x, s, crs.geographic, east = true))
        }
        for (k in ceil(minY / s).toLong()..floor(maxY / s).toLong()) {
            val y = k * s
            add((0..SEGMENTS).mapNotNull { crs.inverse(minX + (maxX - minX) * it / SEGMENTS, y) }, label(y, s, crs.geographic, east = false))
        }
        return if (parts.isEmpty()) MapData.EMPTY else parts.joinToString(",", """{"type":"FeatureCollection","features":[""", "]}")
    }

    /** Metres as whole numbers (decimals only for sub-metre steps); degrees as d°m's" with the hemisphere. */
    internal fun label(v: Double, step: Double, geographic: Boolean, east: Boolean): String {
        if (!geographic) {
            val decimals = if (step >= 1) 0 else ceil(-log10(step)).toInt()
            return String.format(Locale.ROOT, "%.${decimals}f", v + 0.0)
        }
        val hemi = when {
            abs(v) < 1e-9 -> ""
            east -> if (v > 0) "E" else "W"
            else -> if (v > 0) "N" else "S"
        }
        if (step < 1.0 / 3600 * 0.999) return String.format(Locale.ROOT, "%.6f°", abs(v)) + hemi
        val total = (abs(v) * 3600).roundToLong()
        val d = total / 3600
        val m = total % 3600 / 60
        val sec = total % 60
        return when {
            step >= 0.999 -> "$d°"
            step >= 1.0 / 60 * 0.999 -> String.format(Locale.ROOT, "%d°%02d'", d, m)
            else -> String.format(Locale.ROOT, "%d°%02d'%02d\"", d, m, sec)
        } + hemi
    }
}
