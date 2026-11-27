package app.map123.spike.geopdf

import kotlin.math.*

/**
 * Test-only stand-in for PROJ: forward Transverse Mercator (Krueger series, 4th order in n,
 * sub-millimetre inside a UTM zone) configured from a WKT1 string. In the app this step is
 * PROJ (OSR CoordinateTransformation from the GDAL spike R-1).
 */
class Tm(val a: Double, val invf: Double, val lat0: Double, val lon0: Double, val k0: Double, val fe: Double, val fn: Double) {
    private val f = 1 / invf
    private val n = f / (2 - f)
    private val bigA = a / (1 + n) * (1 + n * n / 4 + n.pow(4) / 64)
    private val al = doubleArrayOf(
        n / 2 - 2.0 / 3 * n * n + 5.0 / 16 * n.pow(3) + 41.0 / 180 * n.pow(4),
        13.0 / 48 * n * n - 3.0 / 5 * n.pow(3) + 557.0 / 1440 * n.pow(4),
        61.0 / 240 * n.pow(3) - 103.0 / 140 * n.pow(4),
        49561.0 / 161280 * n.pow(4),
    )
    private val xi0 = xiEta(lat0, 0.0).first

    private fun xiEta(latDeg: Double, dLonDeg: Double): Pair<Double, Double> {
        val phi = Math.toRadians(latDeg); val lam = Math.toRadians(dLonDeg)
        val k = 2 * sqrt(n) / (1 + n)
        val t = sinh(atanh(sin(phi)) - k * atanh(k * sin(phi)))
        val xiP = atan2(t, cos(lam)); val etaP = atanh(sin(lam) / sqrt(1 + t * t))
        var xi = xiP; var eta = etaP
        for (j in 1..4) {
            xi += al[j - 1] * sin(2 * j * xiP) * cosh(2 * j * etaP)
            eta += al[j - 1] * cos(2 * j * xiP) * sinh(2 * j * etaP)
        }
        return xi to eta
    }

    fun forward(lat: Double, lon: Double): Pt {
        val (xi, eta) = xiEta(lat, lon - lon0)
        return Pt(fe + k0 * bigA * eta, fn + k0 * bigA * (xi - xi0))
    }

    companion object {
        private fun param(wkt: String, vararg names: String): Double? {
            for (nm in names) {
                val m = Regex("PARAMETER\\[\"$nm\",\\s*([-0-9.eE+]+)", RegexOption.IGNORE_CASE).find(wkt)
                if (m != null) return m.groupValues[1].toDouble()
            }
            return null
        }

        /** Returns lat/lon -> CRS function, or null if the CRS is not geographic / TM. */
        fun projector(wkt: String?, epsg: Int?): ((Double, Double) -> Pt)? {
            if (epsg == 4326 || (wkt != null && wkt.trimStart().startsWith("GEOGCS"))) return { lat, lon -> Pt(lon, lat) }
            if (wkt == null) return utmFromEpsg(epsg)
            if (!wkt.contains("Transverse_Mercator", ignoreCase = true)) return null
            val sph = Regex("SPHEROID\\[\"[^\"]*\",\\s*([-0-9.eE+]+),\\s*([-0-9.eE+]+)").find(wkt) ?: return null
            val tm = Tm(
                sph.groupValues[1].toDouble(), sph.groupValues[2].toDouble(),
                param(wkt, "latitude_of_origin", "Latitude_Of_Origin") ?: 0.0,
                param(wkt, "central_meridian", "Central_Meridian") ?: return null,
                param(wkt, "scale_factor", "Scale_Factor") ?: 1.0,
                param(wkt, "false_easting", "False_Easting") ?: 0.0,
                param(wkt, "false_northing", "False_Northing") ?: 0.0,
            )
            return tm::forward
        }

        private fun utmFromEpsg(epsg: Int?): ((Double, Double) -> Pt)? {
            epsg ?: return null
            val (zone, south, a, invf) = when (epsg) {
                in 32601..32660 -> listOf(epsg - 32600, 0, 6378137.0, 298.257223563)
                in 32701..32760 -> listOf(epsg - 32700, 1, 6378137.0, 298.257223563)
                in 26901..26923 -> listOf(epsg - 26900, 0, 6378137.0, 298.257222101)
                else -> return null
            }
            val tm = Tm(a as Double, invf as Double, 0.0, (zone as Int) * 6.0 - 183.0, 0.9996, 500000.0, if (south == 1) 10000000.0 else 0.0)
            return tm::forward
        }
    }
}
