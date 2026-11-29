package app.map123.core.geo

import app.map123.core.model.LatLon
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

enum class Datum { WGS84, DGN95, SRGI2013 }

sealed interface Projection {
    /** x = longitude, y = latitude in degrees. */
    data object Geographic : Projection
    data class TransverseMercator(val lon0: Double, val k0: Double, val falseEasting: Double, val falseNorthing: Double) : Projection

    /** Spherical mercator of the WGS84 semi-major axis (EPSG:3857). */
    data object WebMercator : Projection
}

/** A horizontal CRS on the WGS84 ellipsoid. [epsg] is null for a CRS defined by its parameters only. */
data class HorizontalCrs(val epsg: Int?, val name: String, val datum: Datum, val projection: Projection) {
    /** DGN95 and SRGI2013 coordinates are taken as WGS84: they differ from it by datum and epoch. */
    val datumAssumed: Boolean get() = datum != Datum.WGS84

    val label: String get() = epsg?.let { "EPSG:$it" } ?: name

    /** Null when the coordinates are outside the range of the projection. */
    fun toWgs84(x: Double, y: Double): LatLon? {
        if (!x.isFinite() || !y.isFinite()) return null
        return when (projection) {
            Projection.Geographic -> if (abs(x) <= 180 && abs(y) <= 90) LatLon(y, x) else null
            Projection.WebMercator -> webMercatorInverse(x, y)
            is Projection.TransverseMercator -> KruegerTm.inverse(projection, x, y)
        }
    }

    /** Null when the position is not on earth or outside the range of the projection. */
    fun fromWgs84(lat: Double, lon: Double): XY? {
        if (!(abs(lat) <= 90 && abs(lon) <= 180)) return null // NaN as well
        return when (projection) {
            Projection.Geographic -> XY(lon, lat)
            Projection.WebMercator -> webMercatorForward(lat, lon)
            is Projection.TransverseMercator -> KruegerTm.forward(projection, lat, lon)
        }
    }
}

private const val A = 6378137.0

private const val MERCATOR_LIMIT = PI * A + 1e-3

private fun webMercatorInverse(x: Double, y: Double): LatLon? {
    if (abs(x) > MERCATOR_LIMIT || abs(y) > MERCATOR_LIMIT) return null
    val lon = Math.toDegrees(x / A).coerceIn(-180.0, 180.0)
    return LatLon(Math.toDegrees(2 * atan(exp(y / A)) - PI / 2), lon)
}

private fun webMercatorForward(lat: Double, lon: Double): XY? =
    XY(A * Math.toRadians(lon), A * asinh(tan(Math.toRadians(lat)))).takeIf { abs(it.y) <= MERCATOR_LIMIT }

/**
 * Transverse Mercator on the WGS84 ellipsoid: Krüger series to the 6th order in n, as in Karney (2011),
 * "Transverse Mercator with an accuracy of a few nanometers", eq. 35 and 36, latitude by Newton iteration.
 */
internal object KruegerTm {
    /** Beyond this distance from the central meridian the input is taken as wrong rather than projected. */
    private const val MAX_DLON = 10.0
    private const val F = 1 / 298.257223563
    private const val N = F / (2 - F)
    private val e2 = F * (2 - F)
    private val e = sqrt(e2)
    private val radius = A / (1 + N) * (1 + N * N * (1.0 / 4 + N * N * (1.0 / 64 + N * N / 256)))
    private const val N2 = N * N
    private const val N3 = N2 * N
    private const val N4 = N3 * N
    private const val N5 = N4 * N
    private const val N6 = N5 * N
    private val alpha = doubleArrayOf(
        N / 2 - 2 * N2 / 3 + 5 * N3 / 16 + 41 * N4 / 180 - 127 * N5 / 288 + 7891 * N6 / 37800,
        13 * N2 / 48 - 3 * N3 / 5 + 557 * N4 / 1440 + 281 * N5 / 630 - 1983433 * N6 / 1935360,
        61 * N3 / 240 - 103 * N4 / 140 + 15061 * N5 / 26880 + 167603 * N6 / 181440,
        49561 * N4 / 161280 - 179 * N5 / 168 + 6601661 * N6 / 7257600,
        34729 * N5 / 80640 - 3418889 * N6 / 1995840,
        212378941 * N6 / 319334400,
    )
    private val beta = doubleArrayOf(
        N / 2 - 2 * N2 / 3 + 37 * N3 / 96 - N4 / 360 - 81 * N5 / 512 + 96199 * N6 / 604800,
        N2 / 48 + N3 / 15 - 437 * N4 / 1440 + 46 * N5 / 105 - 1118711 * N6 / 3870720,
        17 * N3 / 480 - 37 * N4 / 840 - 209 * N5 / 4480 + 5569 * N6 / 90720,
        4397 * N4 / 161280 - 11 * N5 / 504 - 830251 * N6 / 7257600,
        4583 * N5 / 161280 - 108847 * N6 / 3991680,
        20648693 * N6 / 638668800,
    )

    fun forward(p: Projection.TransverseMercator, lat: Double, lon: Double): XY? {
        var dLon = lon - p.lon0
        if (dLon > 180) dLon -= 360 else if (dLon < -180) dLon += 360
        if (abs(dLon) > MAX_DLON || !inLatRange(lat)) return null
        val lambda = Math.toRadians(dLon)
        val tau = tan(Math.toRadians(lat))
        val sigma = sinh(e * atanh(e * tau / hypot(1.0, tau)))
        val tauPrime = tau * hypot(1.0, sigma) - sigma * hypot(1.0, tau)
        val xi1 = atan2(tauPrime, cos(lambda))
        val eta1 = asinh(sin(lambda) / hypot(tauPrime, cos(lambda)))
        var xi = xi1
        var eta = eta1
        for (j in alpha.indices) {
            val k = 2.0 * (j + 1)
            xi += alpha[j] * sin(k * xi1) * cosh(k * eta1)
            eta += alpha[j] * cos(k * xi1) * sinh(k * eta1)
        }
        return XY(p.falseEasting + p.k0 * radius * eta, p.falseNorthing + p.k0 * radius * xi)
    }

    fun inverse(p: Projection.TransverseMercator, x: Double, y: Double): LatLon? {
        val xi = (y - p.falseNorthing) / (p.k0 * radius)
        val eta = (x - p.falseEasting) / (p.k0 * radius)
        if (abs(xi) > PI / 2 || abs(eta) > 1) return null
        var xi1 = xi
        var eta1 = eta
        for (j in beta.indices) {
            val k = 2.0 * (j + 1)
            xi1 -= beta[j] * sin(k * xi) * cosh(k * eta)
            eta1 -= beta[j] * cos(k * xi) * sinh(k * eta)
        }
        val sinhEta = sinh(eta1)
        val cosXi = cos(xi1)
        val tauPrime = sin(xi1) / hypot(sinhEta, cosXi)
        val dLon = Math.toDegrees(atan2(sinhEta, cosXi))
        val lat = Math.toDegrees(atan(geodeticTangent(tauPrime)))
        if (abs(dLon) > MAX_DLON || !inLatRange(lat)) return null
        var lon = p.lon0 + dLon
        if (lon > 180) lon -= 360 else if (lon < -180) lon += 360
        return LatLon(lat, lon)
    }

    /** False for NaN. */
    private fun inLatRange(lat: Double) = lat >= -80.5 && lat <= 84.5

    /** tan(geodetic latitude) from tan(conformal latitude). */
    private fun geodeticTangent(tauPrime: Double): Double {
        var tau = tauPrime / (1 - e2)
        repeat(6) {
            val sigma = sinh(e * atanh(e * tau / hypot(1.0, tau)))
            val guess = tau * hypot(1.0, sigma) - sigma * hypot(1.0, tau)
            val step = (tauPrime - guess) / hypot(1.0, guess) * (1 + (1 - e2) * tau * tau) / ((1 - e2) * hypot(1.0, tau))
            tau += step
            if (abs(step) <= 1e-15 * (1 + abs(tau))) return tau
        }
        return tau
    }

    private fun atanh(v: Double) = asinh(v / sqrt(1 - v * v))
}

/**
 * The EPSG codes known without PROJ. Codes, names and parameters were taken from the EPSG registry v12.012 in proj.db
 * (GDAL image 3.11.4); CrsTest compares every code with reference values written by cs2cs.
 */
object CrsRegistry {
    val SRGI2013_UTM_N = 9476..9482
    val SRGI2013_UTM_S = 9487..9494
    val DGN95_UTM_N = 23866..23872
    val DGN95_UTM_S = 23877..23884
    val DGN95_TM3 = 23830..23845

    val WGS84 = HorizontalCrs(4326, "WGS 84", Datum.WGS84, Projection.Geographic)

    private val all: Map<Int, HorizontalCrs> = buildMap {
        fun add(c: HorizontalCrs) = put(c.epsg!!, c)
        add(WGS84)
        add(HorizontalCrs(4755, "DGN95", Datum.DGN95, Projection.Geographic))
        add(HorizontalCrs(9470, "SRGI2013", Datum.SRGI2013, Projection.Geographic))
        add(HorizontalCrs(3857, "WGS 84 / Pseudo-Mercator", Datum.WGS84, Projection.WebMercator))
        for (zone in 1..60) {
            add(utm(32600 + zone, "WGS 84", Datum.WGS84, zone, south = false))
            add(utm(32700 + zone, "WGS 84", Datum.WGS84, zone, south = true))
        }
        SRGI2013_UTM_N.forEachIndexed { i, code -> add(utm(code, "SRGI2013", Datum.SRGI2013, 46 + i, south = false)) }
        SRGI2013_UTM_S.forEachIndexed { i, code -> add(utm(code, "SRGI2013", Datum.SRGI2013, 47 + i, south = true)) }
        DGN95_UTM_N.forEachIndexed { i, code -> add(utm(code, "DGN95", Datum.DGN95, 46 + i, south = false)) }
        DGN95_UTM_S.forEachIndexed { i, code -> add(utm(code, "DGN95", Datum.DGN95, 47 + i, south = true)) }
        // Zones 46.2, 47.1, 47.2 … 54.1: two 3° zones per UTM zone, from 94.5°E.
        DGN95_TM3.forEachIndexed { i, code ->
            val half = i + 1
            add(
                HorizontalCrs(
                    code, "DGN95 / Indonesia TM-3 zone ${46 + half / 2}.${1 + half % 2}", Datum.DGN95,
                    Projection.TransverseMercator(94.5 + 3 * i, 0.9999, 200000.0, 1500000.0),
                ),
            )
        }
    }

    private fun utm(code: Int, base: String, datum: Datum, zone: Int, south: Boolean) = HorizontalCrs(
        code, "$base / UTM zone $zone${if (south) "S" else "N"}", datum,
        Projection.TransverseMercator(zone * 6.0 - 183, 0.9996, 500000.0, if (south) 10000000.0 else 0.0),
    )

    fun byEpsg(epsg: Int): HorizontalCrs? = all[epsg]

    /** The listed CRS with this datum and projection, or null. */
    fun match(datum: Datum, projection: Projection): HorizontalCrs? = all.values.firstOrNull { it.datum == datum && same(it.projection, projection) }

    private fun same(a: Projection, b: Projection): Boolean =
        if (a is Projection.TransverseMercator && b is Projection.TransverseMercator) {
            abs(a.lon0 - b.lon0) < 1e-9 && abs(a.k0 - b.k0) < 1e-12 && abs(a.falseEasting - b.falseEasting) < 1e-6 &&
                abs(a.falseNorthing - b.falseNorthing) < 1e-6
        } else {
            a == b
        }
}
