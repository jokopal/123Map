package app.map123.core.io.imports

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

/** The CRSs an import can convert without PROJ, for the "choose CRS" dialog (I-07). */
object ImportCrs {
    data class Choice(val epsg: Int, val name: String)

    /** WGS84 first, then what Indonesian data uses: UTM 46–54, TM-3, SRGI2013, DGN95, web mercator. */
    val choices: List<Choice> by lazy {
        (listOf(4326) + (32746..32754) + (32646..32654) + CrsRegistry.DGN95_TM3 + listOf(9470) + CrsRegistry.SRGI2013_UTM_N + CrsRegistry.SRGI2013_UTM_S +
            listOf(4755) + CrsRegistry.DGN95_UTM_N + CrsRegistry.DGN95_UTM_S + listOf(3857))
            .map { Choice(it, CrsRegistry.byEpsg(it)!!.name) }
    }

    /** [x] is easting or longitude, [y] northing or latitude. Null when the CRS is unknown or the result is out of its range. */
    fun toWgs84(epsg: Int, x: Double, y: Double): ImportedPoint? = CrsRegistry.byEpsg(epsg)?.toWgs84(x, y)
}

internal enum class Datum { WGS84, DGN95, SRGI2013 }

internal sealed interface Projection {
    /** x = longitude, y = latitude in degrees. */
    data object Geographic : Projection
    data class TransverseMercator(val lon0: Double, val k0: Double, val falseEasting: Double, val falseNorthing: Double) : Projection

    /** Spherical mercator of the WGS84 semi-major axis (EPSG:3857). */
    data object WebMercator : Projection
}

/** A horizontal CRS on the WGS84 ellipsoid. [epsg] is null for a CRS defined by its parameters only. */
internal data class Crs(val epsg: Int?, val name: String, val datum: Datum, val projection: Projection) {
    /** DGN95 and SRGI2013 coordinates are taken as WGS84: they differ from it by datum and epoch. */
    val datumAssumed: Boolean get() = datum != Datum.WGS84

    val label: String get() = epsg?.let { "EPSG:$it" } ?: name

    fun toWgs84(x: Double, y: Double): ImportedPoint? {
        if (!x.isFinite() || !y.isFinite()) return null
        return when (projection) {
            Projection.Geographic -> if (abs(x) <= 180 && abs(y) <= 90) ImportedPoint(y, x) else null
            Projection.WebMercator -> webMercator(x, y)
            is Projection.TransverseMercator -> KruegerTm.inverse(projection, x, y)
        }
    }
}

private const val A = 6378137.0

private fun webMercator(x: Double, y: Double): ImportedPoint? {
    val limit = PI * A + 1e-3
    if (abs(x) > limit || abs(y) > limit) return null
    val lon = Math.toDegrees(x / A).coerceIn(-180.0, 180.0)
    return ImportedPoint(Math.toDegrees(2 * atan(exp(y / A)) - PI / 2), lon)
}

/**
 * Inverse transverse Mercator on the WGS84 ellipsoid: Krüger series to the 6th order in n, as in Karney (2011),
 * "Transverse Mercator with an accuracy of a few nanometers", eq. 36, latitude by Newton iteration.
 */
internal object KruegerTm {
    /** Beyond this distance from the central meridian the input is taken as wrong rather than projected. */
    private const val MAX_DLON = 10.0
    private const val F = 1 / 298.257223563
    private const val N = F / (2 - F)
    private val e2 = F * (2 - F)
    private val e = sqrt(e2)
    private val radius = A / (1 + N) * (1 + N * N * (1.0 / 4 + N * N * (1.0 / 64 + N * N / 256)))
    private val beta: DoubleArray = run {
        val n = N
        val n2 = n * n
        val n3 = n2 * n
        val n4 = n3 * n
        val n5 = n4 * n
        val n6 = n5 * n
        doubleArrayOf(
            n / 2 - 2 * n2 / 3 + 37 * n3 / 96 - n4 / 360 - 81 * n5 / 512 + 96199 * n6 / 604800,
            n2 / 48 + n3 / 15 - 437 * n4 / 1440 + 46 * n5 / 105 - 1118711 * n6 / 3870720,
            17 * n3 / 480 - 37 * n4 / 840 - 209 * n5 / 4480 + 5569 * n6 / 90720,
            4397 * n4 / 161280 - 11 * n5 / 504 - 830251 * n6 / 7257600,
            4583 * n5 / 161280 - 108847 * n6 / 3991680,
            20648693 * n6 / 638668800,
        )
    }

    fun inverse(p: Projection.TransverseMercator, x: Double, y: Double): ImportedPoint? {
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
        if (lat.isNaN() || abs(dLon) > MAX_DLON || lat < -80.5 || lat > 84.5) return null
        var lon = p.lon0 + dLon
        if (lon > 180) lon -= 360 else if (lon < -180) lon += 360
        return ImportedPoint(lat, lon)
    }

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
 * EPSG codes the import knows. Codes, names and parameters were taken from the EPSG registry v12.012 in proj.db
 * (GDAL image 3.11.4); ImportCrsTest compares every code with reference values written by cs2cs.
 */
internal object CrsRegistry {
    val SRGI2013_UTM_N = 9476..9482
    val SRGI2013_UTM_S = 9487..9494
    val DGN95_UTM_N = 23866..23872
    val DGN95_UTM_S = 23877..23884
    val DGN95_TM3 = 23830..23845

    val WGS84 = Crs(4326, "WGS 84", Datum.WGS84, Projection.Geographic)

    private val all: Map<Int, Crs> = buildMap {
        fun add(c: Crs) = put(c.epsg!!, c)
        add(WGS84)
        add(Crs(4755, "DGN95", Datum.DGN95, Projection.Geographic))
        add(Crs(9470, "SRGI2013", Datum.SRGI2013, Projection.Geographic))
        add(Crs(3857, "WGS 84 / Pseudo-Mercator", Datum.WGS84, Projection.WebMercator))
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
                Crs(
                    code, "DGN95 / Indonesia TM-3 zone ${46 + half / 2}.${1 + half % 2}", Datum.DGN95,
                    Projection.TransverseMercator(94.5 + 3 * i, 0.9999, 200000.0, 1500000.0),
                ),
            )
        }
    }

    private fun utm(code: Int, base: String, datum: Datum, zone: Int, south: Boolean) = Crs(
        code, "$base / UTM zone $zone${if (south) "S" else "N"}", datum,
        Projection.TransverseMercator(zone * 6.0 - 183, 0.9996, 500000.0, if (south) 10000000.0 else 0.0),
    )

    fun byEpsg(epsg: Int): Crs? = all[epsg]

    /** The listed CRS with this datum and projection, or null. */
    fun match(datum: Datum, projection: Projection): Crs? = all.values.firstOrNull { it.datum == datum && same(it.projection, projection) }

    private fun same(a: Projection, b: Projection): Boolean =
        if (a is Projection.TransverseMercator && b is Projection.TransverseMercator) {
            abs(a.lon0 - b.lon0) < 1e-9 && abs(a.k0 - b.k0) < 1e-12 && abs(a.falseEasting - b.falseEasting) < 1e-6 &&
                abs(a.falseNorthing - b.falseNorthing) < 1e-6
        } else {
            a == b
        }
}
