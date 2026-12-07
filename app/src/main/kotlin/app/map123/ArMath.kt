package app.map123

import kotlin.math.sin
import androidx.compose.ui.geometry.Offset
import app.map123.core.model.LatLon
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.tan

/*
 * AR geometry (R5). Everything is drawn on a ground plane [EYE_M] below the phone: GNSS heights are too noisy to place
 * things vertically, and the ground is where a surveyor looks for a mark.
 */

internal const val EYE_M = 1.5
internal const val PIN_M = 2.0
internal const val RIBBON_M = 0.6
internal const val NEAR_M = 0.3
internal const val LOOK_AHEAD_M = 10.0
internal const val ARRIVE_M = 5.0
/** Inside this circle the phone's GNSS cannot tell you any closer: about its usual accuracy. */
internal const val INSIDE_M = 3.0
internal const val MAX_PINS = 30
internal const val FALLBACK_HFOV = 63f
internal const val FALLBACK_VFOV = 49f
private const val OFF_ROUTE_M = 10.0
private const val BACK_ON_ROUTE_M = 7.0
private const val EARTH_M = 6_371_008.8

/** Metres east, north and up of the phone. */
internal data class Enu(val e: Double, val n: Double, val u: Double)

/** [p] seen from [origin]; flat-earth, good to well under a metre within the 1 km AR range. */
internal fun enu(origin: LatLon, p: LatLon, up: Double = -EYE_M): Enu {
    var dLon = p.lon - origin.lon
    if (dLon > 180) dLon -= 360
    if (dLon < -180) dLon += 360
    val e = Math.toRadians(dLon) * cos(Math.toRadians(origin.lat)) * EARTH_M
    val n = Math.toRadians(p.lat - origin.lat) * EARTH_M
    return Enu(e, n, up)
}

/** Focal length in pixels for a field of view of [fovDeg] across [sizePx]. */
internal fun focalPx(fovDeg: Float, sizePx: Float): Float = (sizePx / 2) / tan(Math.toRadians(fovDeg / 2.0)).toFloat()

/**
 * The back camera as a pinhole. [pose]: rotation matrix device → world (east, north, up), row-major, already remapped
 * to the display rotation so that device x is screen right and y screen up; the camera looks along −z.
 */
internal class ArCamera(val pose: FloatArray, val fx: Float, val fy: Float, val width: Float, val height: Float) {
    val azimuth: Float get() = cameraAzimuth(pose)

    /** Camera coordinates: the transpose takes world back to device. */
    private fun toCamera(p: Enu): DoubleArray {
        val r = pose
        return doubleArrayOf(
            r[0] * p.e + r[3] * p.n + r[6] * p.u,
            r[1] * p.e + r[4] * p.n + r[7] * p.u,
            r[2] * p.e + r[5] * p.n + r[8] * p.u,
        )
    }

    private fun screen(c: DoubleArray): Offset {
        val depth = -c[2]
        return Offset((width / 2 + fx * c[0] / depth).toFloat(), (height / 2 - fy * c[1] / depth).toFloat())
    }

    /** Where [p] is on the screen; null behind the camera (or closer than [NEAR_M]). May be off the screen. */
    fun project(p: Enu): Offset? {
        val c = toCamera(p)
        return if (-c[2] < NEAR_M) null else screen(c)
    }

    /** A segment cut at the near plane, so one passing behind the camera does not flip across the screen. */
    fun projectSegment(a: Enu, b: Enu): Pair<Offset, Offset>? {
        var ca = toCamera(a)
        var cb = toCamera(b)
        val da = -ca[2]
        val db = -cb[2]
        if (da < NEAR_M && db < NEAR_M) return null
        if (da < NEAR_M) ca = cut(ca, cb, (NEAR_M - da) / (db - da))
        if (db < NEAR_M) cb = cut(cb, ca, (NEAR_M - db) / (da - db))
        return screen(ca) to screen(cb)
    }

    private fun cut(from: DoubleArray, to: DoubleArray, t: Double) = DoubleArray(3) { from[it] + (to[it] - from[it]) * t }
}

/** Where a walk along a line stands. [offset]: metres beside the line; [ahead]: the point [LOOK_AHEAD_M] further on. */
internal data class PathState(
    val nearest: Enu, val ahead: Enu, val remaining: Double, val offset: Double, val end: Enu, val atEnd: Boolean, val chainage: Double = 0.0,
)

/** Walking along [points] from first to last; heights are ignored. */
internal class PathFollow(private val points: List<Enu>) {
    private val chain = DoubleArray(points.size).also { c ->
        for (i in 1 until points.size) c[i] = c[i - 1] + hypot(points[i].e - points[i - 1].e, points[i].n - points[i - 1].n)
    }
    private val total = chain.lastOrNull() ?: 0.0

    fun reversed() = PathFollow(points.asReversed())

    /** Null for a line without length. */
    fun at(here: Enu = Enu(0.0, 0.0, 0.0)): PathState? {
        if (total <= 0.0) return null
        var best = Double.MAX_VALUE
        var bestChain = 0.0
        var bestE = 0.0
        var bestN = 0.0
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val len = chain[i] - chain[i - 1]
            if (len <= 0.0) continue
            val t = (((here.e - a.e) * (b.e - a.e) + (here.n - a.n) * (b.n - a.n)) / (len * len)).coerceIn(0.0, 1.0)
            val e = a.e + (b.e - a.e) * t
            val n = a.n + (b.n - a.n) * t
            val d = hypot(here.e - e, here.n - n)
            if (d < best) {
                best = d; bestChain = chain[i - 1] + len * t; bestE = e; bestN = n
            }
        }
        val end = points.last().copy(u = -EYE_M)
        return PathState(
            Enu(bestE, bestN, -EYE_M), pointAt(minOf(bestChain + LOOK_AHEAD_M, total)), total - bestChain, best, end,
            hypot(here.e - end.e, here.n - end.n) <= ARRIVE_M, bestChain,
        )
    }

    /** Chevrons along the way: every [every] metres from [from] for [upTo] metres, each with its unit direction. */
    fun marks(from: Double, every: Double, upTo: Double): List<Pair<Enu, Enu>> {
        if (total <= 0.0) return emptyList()
        val out = ArrayList<Pair<Enu, Enu>>()
        var c = (kotlin.math.floor(from / every) + 1) * every
        while (c <= minOf(from + upTo, total)) {
            val p = pointAt(c)
            val q = pointAt(minOf(c + 0.5, total))
            val r = if (q == p) pointAt(c - 0.5) else p
            val (de, dn) = if (q == p) p.e - r.e to p.n - r.n else q.e - p.e to q.n - p.n
            val len = hypot(de, dn)
            if (len > 0) out += p to Enu(de / len, dn / len, 0.0)
            c += every
        }
        return out
    }

    private fun pointAt(c: Double): Enu {
        val i = (1 until points.size).firstOrNull { chain[it] >= c && chain[it] > chain[it - 1] } ?: (points.size - 1)
        val a = points[i - 1]
        val b = points[i]
        val len = chain[i] - chain[i - 1]
        val t = if (len <= 0.0) 1.0 else ((c - chain[i - 1]) / len).coerceIn(0.0, 1.0)
        return Enu(a.e + (b.e - a.e) * t, a.n + (b.n - a.n) * t, -EYE_M)
    }
}

/** True from more than 10 m beside the line until back within 7 m, so GNSS noise does not flicker the warning. */
internal fun offRoute(was: Boolean, offset: Double) = offset > if (was) BACK_ON_ROUTE_M else OFF_ROUTE_M

/** How far to turn from where the camera looks to [targetAz]; degrees in [−180, 180), right positive. */
internal fun relativeTurn(targetAz: Double, cameraAz: Float): Double = ((targetAz - cameraAz) % 360 + 540) % 360 - 180

internal enum class Turn { AHEAD, LEFT, RIGHT, AROUND }

internal fun turnOf(rel: Double): Turn = when {
    abs(rel) <= 10 -> Turn.AHEAD
    abs(rel) > 135 -> Turn.AROUND
    rel > 0 -> Turn.RIGHT
    else -> Turn.LEFT
}

/** The items whose labels can be shown: walking nearest first, one is dropped when it would sit on a kept one. */
internal fun <T> declutter(items: List<T>, at: (T) -> Offset, minPx: Float): Set<T> {
    val kept = LinkedHashSet<T>()
    val spots = ArrayList<Offset>()
    for (item in items) {
        val p = at(item)
        if (spots.none { (it - p).getDistance() < minPx }) {
            kept += item
            spots += p
        }
    }
    return kept
}

/**
 * The target split along the way the camera faces: metres ahead (negative = behind) and to the right
 * (negative = left).
 */
internal fun aheadSide(distance: Double, targetAz: Double, cameraAz: Float): Pair<Double, Double> {
    val rel = Math.toRadians(relativeTurn(targetAz, cameraAz))
    return distance * cos(rel) to distance * sin(rel)
}
