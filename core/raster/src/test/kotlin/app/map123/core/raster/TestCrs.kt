package app.map123.core.raster

import app.map123.core.model.LatLon
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.atanh
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/** Stand-in for the CRS of the app: WGS84, web mercator, UTM (Krüger series, 4th order: sub-millimetre inside a zone). */
object TestCrs : RasterCrs {
    private const val A = 6378137.0
    private const val N = 1 / 298.257223563 / (2 - 1 / 298.257223563)
    private val radius = A / (1 + N) * (1 + N * N / 4 + N.pow(4) / 64)
    private val e = sqrt(1 - (1 - 1 / 298.257223563).pow(2))
    private val alpha = doubleArrayOf(
        N / 2 - 2.0 / 3 * N * N + 5.0 / 16 * N.pow(3) + 41.0 / 180 * N.pow(4), 13.0 / 48 * N * N - 3.0 / 5 * N.pow(3) + 557.0 / 1440 * N.pow(4),
        61.0 / 240 * N.pow(3) - 103.0 / 140 * N.pow(4), 49561.0 / 161280 * N.pow(4),
    )
    private val beta = doubleArrayOf(
        N / 2 - 2.0 / 3 * N * N + 37.0 / 96 * N.pow(3) - 1.0 / 360 * N.pow(4), N * N / 48 + N.pow(3) / 15 - 437.0 / 1440 * N.pow(4),
        17.0 / 480 * N.pow(3) - 37.0 / 840 * N.pow(4), 4397.0 / 161280 * N.pow(4),
    )

    /** Central meridian and false northing. */
    private fun utm(epsg: Int): Pair<Double, Double>? = when (epsg) {
        in 32601..32660 -> (epsg - 32600) * 6.0 - 183 to 0.0
        in 32701..32760 -> (epsg - 32700) * 6.0 - 183 to 1e7
        else -> null
    }

    override fun knows(epsg: Int) = epsg == 4326 || epsg == 3857 || utm(epsg) != null

    override fun fromWgs84(epsg: Int, lat: Double, lon: Double): DoubleArray? {
        if (epsg == 4326) return doubleArrayOf(lon, lat)
        if (epsg == 3857) return doubleArrayOf(Math.toRadians(lon) * A, ln(tan(PI / 4 + Math.toRadians(lat) / 2)) * A)
        val (lon0, fn) = utm(epsg) ?: return null
        if (abs(lon - lon0) > 10) return null
        val s = sin(Math.toRadians(lat))
        val t = sinh(atanh(s) - e * atanh(e * s))
        val lam = Math.toRadians(lon - lon0)
        val xi = atan2(t, cos(lam))
        val eta = atanh(sin(lam) / hypot(1.0, t))
        var x = eta
        var y = xi
        for (j in 1..4) {
            y += alpha[j - 1] * sin(2 * j * xi) * cosh(2 * j * eta)
            x += alpha[j - 1] * cos(2 * j * xi) * sinh(2 * j * eta)
        }
        return doubleArrayOf(500000 + 0.9996 * radius * x, fn + 0.9996 * radius * y)
    }

    override fun toWgs84(epsg: Int, x: Double, y: Double): LatLon? {
        if (epsg == 4326) return if (abs(x) <= 180 && abs(y) <= 90) LatLon(y, x) else null
        if (epsg == 3857) return LatLon(Math.toDegrees(2 * atan(exp(y / A)) - PI / 2), Math.toDegrees(x / A))
        val (lon0, fn) = utm(epsg) ?: return null
        val xi = (y - fn) / (0.9996 * radius)
        val eta = (x - 500000) / (0.9996 * radius)
        if (abs(xi) > PI / 2 || abs(eta) > 0.2) return null
        var xi1 = xi
        var eta1 = eta
        for (j in 1..4) {
            xi1 -= beta[j - 1] * sin(2 * j * xi) * cosh(2 * j * eta)
            eta1 -= beta[j - 1] * cos(2 * j * xi) * sinh(2 * j * eta)
        }
        val tauP = sin(xi1) / hypot(sinh(eta1), cos(xi1))
        var tau = tauP
        repeat(8) {
            val sigma = sinh(e * atanh(e * tau / hypot(1.0, tau)))
            val guess = tau * hypot(1.0, sigma) - sigma * hypot(1.0, tau)
            tau += (tauP - guess) / hypot(1.0, guess) * (1 + (1 - e * e) * tau * tau) / ((1 - e * e) * hypot(1.0, tau))
        }
        return LatLon(Math.toDegrees(atan(tau)), lon0 + Math.toDegrees(atan2(sinh(eta1), cos(xi1))))
    }
}

/** Test resource as a file. */
fun fixture(path: String): File = File(checkNotNull(TestCrs::class.java.getResource("/$path")) { "no fixture $path" }.toURI())

fun a(c: Int) = c ushr 24
fun r(c: Int) = c shr 16 and 255
fun g(c: Int) = c shr 8 and 255
fun b(c: Int) = c and 255
fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b

fun assertColour(what: String, expected: Int, actual: Int, tolerance: Int = 0) {
    val d = maxOf(abs(a(expected) - a(actual)), abs(r(expected) - r(actual)), maxOf(abs(g(expected) - g(actual)), abs(b(expected) - b(actual))))
    if (d > tolerance) throw AssertionError("$what: expected %08x, got %08x".format(expected, actual))
}

inline fun <T> rasterError(expected: RasterError, block: () -> T): RasterException {
    try {
        block()
    } catch (e: RasterException) {
        if (e.error != expected) throw AssertionError("expected $expected, got $e", e)
        return e
    }
    throw AssertionError("expected $expected, nothing thrown")
}
