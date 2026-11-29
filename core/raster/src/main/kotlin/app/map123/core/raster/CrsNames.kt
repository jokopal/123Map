package app.map123.core.raster

import kotlin.math.abs
import kotlin.math.roundToInt

/** EPSG codes for CRSs that files describe by name, WKT or parameters instead of by code. */
internal object CrsNames {
    private val utmName = Regex("""UTM[ _]+zone[ _]+(\d{1,2})\s*([NS])""", RegexOption.IGNORE_CASE)
    private val authority = Regex("""(?:AUTHORITY|ID)\[\s*"EPSG"\s*,\s*"?(\d{4,6})"?\s*(?:,[^\]]*)?]\s*]\s*$""", RegexOption.IGNORE_CASE)

    /** From a citation such as "WGS 84 / UTM zone 50S" or a WKT string. SRGI2013 and DGN95 are taken as WGS84, with a warning. */
    fun epsg(text: String, warnings: MutableList<String>): Int? {
        authority.find(text)?.let { return it.groupValues[1].toInt() }
        val flat = text.uppercase().replace('_', ' ')
        val geographic = flat.trimStart().startsWith("GEOGCS") || flat.trimStart().startsWith("GEOGCRS")
        val wgs84 = Regex("""WGS ?(19)?84""").containsMatchIn(flat)
        val local = Regex("SRGI ?2013|DGN ?(19)?95").find(flat)?.value
        if (!wgs84 && local == null) return null
        val code = when {
            geographic -> 4326
            wgs84 && (flat.contains("PSEUDO-MERCATOR") || flat.contains("MERCATOR AUXILIARY SPHERE")) -> 3857
            else -> utmName.find(text)?.let { m ->
                val zone = m.groupValues[1].toInt()
                if (zone !in 1..60) null else zone + if (m.groupValues[2].equals("S", true)) 32700 else 32600
            }
        } ?: return null
        if (local != null && !wgs84) warnings += "$local is taken as WGS84"
        return code
    }

    /** The WGS84 UTM zone with these transverse Mercator parameters. */
    fun utm(lon0: Double, lat0: Double, scale: Double, falseEasting: Double, falseNorthing: Double): Int? {
        val zone = ((lon0 + 183) / 6).roundToInt()
        val south = abs(falseNorthing - 1e7) < 1e-3
        if (zone !in 1..60 || abs(zone * 6 - 183 - lon0) > 1e-9 || abs(lat0) > 1e-9 || abs(scale - 0.9996) > 1e-9) return null
        if (abs(falseEasting - 500000) > 1e-3 || (!south && abs(falseNorthing) > 1e-3)) return null
        return zone + if (south) 32700 else 32600
    }
}
