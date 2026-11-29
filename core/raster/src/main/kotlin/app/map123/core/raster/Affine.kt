package app.map123.core.raster

import kotlin.math.abs
import kotlin.math.hypot

internal data class Pt(val x: Double, val y: Double)

/** x' = a*x + c*y + e ; y' = b*x + d*y + f  (PDF matrix order). */
internal data class Affine(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
    val det get() = a * d - b * c
    val isUsable get() = listOf(a, b, c, d, e, f).all { it.isFinite() } && det.isFinite() && abs(det) > 1e-300

    fun x(px: Double, py: Double) = a * px + c * py + e
    fun y(px: Double, py: Double) = b * px + d * py + f
    fun apply(p: Pt) = Pt(x(p.x, p.y), y(p.x, p.y))

    /** This transform first, then [next]. */
    fun then(next: Affine) = Affine(
        next.a * a + next.c * b, next.b * a + next.d * b,
        next.a * c + next.c * d, next.b * c + next.d * d,
        next.x(e, f), next.y(e, f),
    )

    fun inverse(): Affine {
        val k = 1 / det
        return Affine(d * k, -b * k, -c * k, a * k, (c * f - d * e) * k, (b * e - a * f) * k)
    }

    /** Largest distance between the mapped [src] and [dst]. */
    fun residual(src: List<Pt>, dst: List<Pt>): Double = src.indices.maxOf { val p = apply(src[it]); hypot(p.x - dst[it].x, p.y - dst[it].y) }

    companion object {
        /** Least-squares affine fit (>= 3 points), or null when the points do not determine one. */
        fun fit(src: List<Pt>, dst: List<Pt>): Affine? {
            val n = minOf(src.size, dst.size)
            if (n < 3) return null
            val sx = src.sumOf { it.x } / n
            val sy = src.sumOf { it.y } / n
            val dx = dst.sumOf { it.x } / n
            val dy = dst.sumOf { it.y } / n
            var sxx = 0.0; var sxy = 0.0; var syy = 0.0
            var xx = 0.0; var yx = 0.0; var xy = 0.0; var yy = 0.0
            for (i in 0 until n) {
                val x = src[i].x - sx
                val y = src[i].y - sy
                val u = dst[i].x - dx
                val v = dst[i].y - dy
                sxx += x * x; sxy += x * y; syy += y * y
                xx += x * u; yx += y * u; xy += x * v; yy += y * v
            }
            val det = sxx * syy - sxy * sxy
            if (!det.isFinite() || abs(det) <= 1e-12 * (sxx + syy) * (sxx + syy)) return null
            val a = (xx * syy - yx * sxy) / det
            val c = (yx * sxx - xx * sxy) / det
            val b = (xy * syy - yy * sxy) / det
            val d = (yy * sxx - xy * sxy) / det
            return Affine(a, b, c, d, dx - a * sx - c * sy, dy - b * sx - d * sy).takeIf { it.isUsable }
        }
    }
}
