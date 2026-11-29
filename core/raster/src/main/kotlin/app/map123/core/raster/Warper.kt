package app.map123.core.raster

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** Renders tiles of one zoom from a raster: approximated inverse projection, then bilinear sampling. */
internal class Warper(private val raster: GeoRaster, private val crs: RasterCrs, foot: Footprint, private val zoom: Int, private val checkCancelled: () -> Unit) {
    private val fromCrs = raster.toCrs.inverse()
    private val native = raster.source.levels[0]
    private val level: Int
    private val size: LevelSize

    /** Source pixels of the level that make one pixel of the sampled grid. */
    private val reduce: Int
    private val gridW: Int
    private val gridH: Int
    private val toGridX: Double
    private val toGridY: Double
    private val sx = DoubleArray(T * T)
    private val sy = DoubleArray(T * T)
    private val node = DoubleArray(2)
    private var window = IntArray(0)
    private val piece by lazy { IntArray(PIECE * PIECE) }

    init {
        // Source pixels per output pixel.
        val scale = 1.0 / (1 shl zoom) / T / foot.pixelSize
        val levels = raster.source.levels
        fun factor(l: LevelSize) = native.width.toDouble() / l.width
        level = levels.indices.filter { it == 0 || factor(levels[it]) <= scale * 1.1 }.maxByOrNull { factor(levels[it]) }!!
        size = levels[level]
        reduce = (scale / factor(size)).coerceIn(1.0, (1 shl 26).toDouble()).roundToInt()
        if (reduce > 1 && size.width.toLong() * size.height > MAX_REDUCED_PIXELS) {
            throw RasterException(RasterError.TOO_LARGE, "${size.width} x ${size.height} pixels without smaller overviews")
        }
        gridW = ceilDiv(size.width)
        gridH = ceilDiv(size.height)
        toGridX = size.width.toDouble() / native.width / reduce
        toGridY = size.height.toDouble() / native.height / reduce
    }

    private fun ceilDiv(v: Int) = ((v.toLong() + reduce - 1) / reduce).toInt()

    /** False when the tile has no visible pixel. [out] is 256 x 256 straight ARGB. */
    fun tile(tx: Int, ty: Int, out: IntArray): Boolean {
        locate(tx, ty)
        val (vx0, vy0, vx1, vy1) = raster.valid
        var x0 = Double.MAX_VALUE
        var y0 = Double.MAX_VALUE
        var x1 = -Double.MAX_VALUE
        var y1 = -Double.MAX_VALUE
        for (i in sx.indices) {
            val x = sx[i]
            val y = sy[i]
            // NaN fails too.
            if (!(x >= vx0 && x < vx1 && y >= vy0 && y < vy1)) {
                sx[i] = Double.NaN
                continue
            }
            if (x < x0) x0 = x
            if (x > x1) x1 = x
            if (y < y0) y0 = y
            if (y > y1) y1 = y
        }
        if (x0 > x1) return false
        val wx0 = floor(x0 * toGridX - 0.5).toInt().coerceIn(0, gridW - 1)
        val wy0 = floor(y0 * toGridY - 0.5).toInt().coerceIn(0, gridH - 1)
        val ww = (floor(x1 * toGridX - 0.5).toInt() + 1).coerceIn(0, gridW - 1) - wx0 + 1
        val wh = (floor(y1 * toGridY - 0.5).toInt() + 1).coerceIn(0, gridH - 1) - wy0 + 1
        if (ww.toLong() * wh > MAX_WINDOW) throw RasterException(RasterError.TOO_LARGE, "the pixels are too far from square")
        if (window.size < ww * wh) window = IntArray(ww * wh)
        if (reduce == 1) raster.source.read(level, wx0, wy0, ww, wh, window) else readReduced(wx0, wy0, ww, wh)
        var visible = 0
        for (i in sx.indices) {
            if (sx[i].isNaN()) {
                out[i] = 0
                continue
            }
            val gx = sx[i] * toGridX - 0.5 - wx0
            val gy = sy[i] * toGridY - 0.5 - wy0
            val ix = floor(gx).toInt()
            val iy = floor(gy).toInt()
            val ax = ix.coerceIn(0, ww - 1)
            val bx = (ix + 1).coerceIn(0, ww - 1)
            val ay = iy.coerceIn(0, wh - 1) * ww
            val by = (iy + 1).coerceIn(0, wh - 1) * ww
            val c = bilinear(window[ay + ax], window[ay + bx], window[by + ax], window[by + bx], ((gx - ix) * 256).toInt(), ((gy - iy) * 256).toInt())
            visible = visible or (c ushr 24)
            out[i] = c
        }
        return visible != 0
    }

    private fun bilinear(p: Int, q: Int, r: Int, s: Int, fx: Int, fy: Int): Int {
        if (p == q && r == s && p == r) return p
        val wp = (256 - fx) * (256 - fy)
        val wq = fx * (256 - fy)
        val wr = (256 - fx) * fy
        val ws = fx * fy
        if ((p and q and r and s) ushr 24 == 255) {
            fun ch(shift: Int) = ((p ushr shift and 255) * wp + (q ushr shift and 255) * wq + (r ushr shift and 255) * wr + (s ushr shift and 255) * ws + 32768) ushr 16
            return (255 shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
        // Weighted by alpha, so hidden colours do not bleed in.
        val ap = (p ushr 24).toLong() * wp
        val aq = (q ushr 24).toLong() * wq
        val ar = (r ushr 24).toLong() * wr
        val az = (s ushr 24).toLong() * ws
        val sum = ap + aq + ar + az
        val alpha = ((sum + 32768) ushr 16).toInt()
        if (alpha == 0) return 0
        fun ch(shift: Int) =
            (((p ushr shift and 255) * ap + (q ushr shift and 255) * aq + (r ushr shift and 255) * ar + (s ushr shift and 255) * az + sum / 2) / sum).toInt()
        return (alpha shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** Box average of [reduce] x [reduce] pixels, read in bounded pieces. */
    private fun readReduced(gx: Int, gy: Int, gw: Int, gh: Int) {
        val n = gw * gh
        val sa = LongArray(n)
        val sr = LongArray(n)
        val sg = LongArray(n)
        val sb = LongArray(n)
        val count = LongArray(n)
        val x0 = gx.toLong() * reduce
        val y0 = gy.toLong() * reduce
        val x1 = minOf(size.width.toLong(), x0 + gw.toLong() * reduce)
        val y1 = minOf(size.height.toLong(), y0 + gh.toLong() * reduce)
        for (py in y0 until y1 step PIECE.toLong()) for (px in x0 until x1 step PIECE.toLong()) {
            checkCancelled()
            val w = minOf(PIECE.toLong(), x1 - px).toInt()
            val h = minOf(PIECE.toLong(), y1 - py).toInt()
            raster.source.read(level, px.toInt(), py.toInt(), w, h, piece)
            for (j in 0 until h) {
                val row = ((py + j - y0) / reduce).toInt() * gw
                for (i in 0 until w) {
                    val c = piece[j * w + i]
                    val at = row + ((px + i - x0) / reduce).toInt()
                    val alpha = (c ushr 24).toLong()
                    count[at]++
                    sa[at] += alpha
                    sr[at] += (c ushr 16 and 255) * alpha
                    sg[at] += (c ushr 8 and 255) * alpha
                    sb[at] += (c and 255) * alpha
                }
            }
        }
        for (i in 0 until n) window[i] = average(sa[i], sr[i], sg[i], sb[i], count[i])
    }

    /** Fills [sx], [sy] with level-0 pixel positions (NaN = none). */
    private fun locate(tx: Int, ty: Int) {
        var step = 32
        while (step >= 4) {
            if (approximate(tx, ty, step)) return
            step /= 2
        }
        for (j in 0 until T) for (i in 0 until T) {
            val at = j * T + i
            if (exact(tx, ty, i + 0.5, j + 0.5)) {
                sx[at] = node[0]
                sy[at] = node[1]
            } else {
                sx[at] = Double.NaN
            }
        }
    }

    private fun exact(tx: Int, ty: Int, i: Double, j: Double): Boolean {
        val n = (1 shl zoom).toDouble()
        val p = crs.fromWgs84(raster.epsg, Mercator.lat((ty + j / T) / n), Mercator.lon((tx + i / T) / n)) ?: return false
        node[0] = fromCrs.x(p[0], p[1])
        node[1] = fromCrs.y(p[0], p[1])
        return node[0].isFinite() && node[1].isFinite()
    }

    /** Bilinear between exact nodes every [step] pixels; false when the error at any cell centre is above the limit. */
    private fun approximate(tx: Int, ty: Int, step: Int): Boolean {
        val n = T / step
        val gx = DoubleArray((n + 1) * (n + 1))
        val gy = DoubleArray(gx.size)
        for (j in 0..n) for (i in 0..n) {
            if (!exact(tx, ty, (i * step).toDouble(), (j * step).toDouble())) return false
            gx[j * (n + 1) + i] = node[0]
            gy[j * (n + 1) + i] = node[1]
        }
        for (j in 0 until n) for (i in 0 until n) {
            val a = j * (n + 1) + i
            if (!exact(tx, ty, (i + 0.5) * step, (j + 0.5) * step)) return false
            val mx = (gx[a] + gx[a + 1] + gx[a + n + 1] + gx[a + n + 2]) / 4
            val my = (gy[a] + gy[a + 1] + gy[a + n + 1] + gy[a + n + 2]) / 4
            if (abs(mx - node[0]) * toGridX > MAX_ERROR || abs(my - node[1]) * toGridY > MAX_ERROR) return false
        }
        for (j in 0 until T) {
            val cj = j / step
            val fj = (j - cj * step + 0.5) / step
            for (i in 0 until T) {
                val ci = i / step
                val fi = (i - ci * step + 0.5) / step
                val a = cj * (n + 1) + ci
                val at = j * T + i
                sx[at] = (gx[a] * (1 - fi) + gx[a + 1] * fi) * (1 - fj) + (gx[a + n + 1] * (1 - fi) + gx[a + n + 2] * fi) * fj
                sy[at] = (gy[a] * (1 - fi) + gy[a + 1] * fi) * (1 - fj) + (gy[a + n + 1] * (1 - fi) + gy[a + n + 2] * fi) * fj
            }
        }
        return true
    }

    companion object {
        private const val T = Mercator.TILE
        private const val PIECE = 512
        private const val MAX_WINDOW = 1L shl 22

        /** Grid error in sampled pixels. */
        private const val MAX_ERROR = 0.1

        /** Source pixels read for a reduced import. */
        private const val MAX_REDUCED_PIXELS = 8_000_000_000L

        /** Mean colour of alpha-weighted sums over [count] pixels. */
        fun average(a: Long, r: Long, g: Long, b: Long, count: Long): Int {
            if (count == 0L || a == 0L) return 0
            val alpha = ((a + count / 2) / count).toInt()
            return if (alpha == 0) 0 else (alpha shl 24) or (((r + a / 2) / a).toInt() shl 16) or (((g + a / 2) / a).toInt() shl 8) or ((b + a / 2) / a).toInt()
        }
    }
}
