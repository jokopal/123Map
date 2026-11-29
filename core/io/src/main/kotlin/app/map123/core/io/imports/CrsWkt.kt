package app.map123.core.io.imports

import app.map123.core.geo.CrsRegistry
import app.map123.core.geo.Datum
import app.map123.core.geo.HorizontalCrs
import app.map123.core.geo.Projection
import kotlin.math.abs

/**
 * Reads CRS definitions: WKT1 (GDAL and ESRI .prj), WKT2, and the identifiers GeoJSON uses. Only CRSs that can be
 * converted here are [Known]; a definition without a place on earth (engineering, undefined, unreadable) is [None].
 */
internal object CrsWkt {
    sealed interface Result
    data class Known(val crs: HorizontalCrs) : Result
    data class Unsupported(val name: String) : Result
    data object None : Result

    private const val MAX_LENGTH = 100_000
    private const val MAX_DEPTH = 30

    private class Node(val key: String, val values: List<String>, val children: List<Node>) {
        fun child(vararg keys: String) = children.firstOrNull { c -> keys.any { it.equals(c.key, ignoreCase = true) } }
        val name get() = values.firstOrNull().orEmpty()
    }

    /** "EPSG:32748", an OGC urn or an OGC url. */
    fun parseName(text: String): Result {
        val t = text.trim()
        if (t.isEmpty()) return None
        if (t.contains("CRS84", ignoreCase = true)) return Known(CrsRegistry.WGS84)
        val epsg = Regex("EPSG(?:::?|/[^/:]*/|:[^:]*:)(\\d{1,6})$", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)?.toInt()
        return if (epsg != null) byCode(epsg) else Unsupported(t.take(100))
    }

    fun byCode(epsg: Int): Result = CrsRegistry.byEpsg(epsg)?.let { Known(it) } ?: Unsupported("EPSG:$epsg")

    fun parse(text: String): Result {
        val t = text.trim().trimStart('\uFEFF')
        if (t.isEmpty() || t.length > MAX_LENGTH) return None
        val root = try {
            Parser(t).node(0)
        } catch (_: IllegalArgumentException) {
            return None
        }
        return read(root)
    }

    private fun read(root: Node): Result = when (root.key.uppercase()) {
        "GEOGCS", "GEOGCRS", "GEODCRS", "GEODETICCRS", "GEOGRAPHICCRS" -> withCode(root) { geographic(root) }
        "PROJCS" -> withCode(root) { projected(root, root.child("GEOGCS"), root.child("PROJECTION")?.name, root) }
        "PROJCRS", "PROJECTEDCRS" -> withCode(root) {
            val conversion = root.child("CONVERSION")
            projected(root, root.child("BASEGEOGCRS", "BASEGEODCRS"), conversion?.child("METHOD")?.name, conversion ?: root)
        }
        "COMPD_CS", "COMPOUNDCRS" -> root.children.firstOrNull()?.let { read(it) } ?: None
        "GEOCCS", "BOUNDCRS", "DERIVEDPROJCRS" -> Unsupported(root.name.ifBlank { root.key })
        else -> None
    }

    private fun withCode(root: Node, byParameters: () -> Result): Result {
        val id = root.child("AUTHORITY", "ID")
        val code = id?.takeIf { it.name.equals("EPSG", ignoreCase = true) }?.values?.getOrNull(1)?.toIntOrNull()
        return if (code != null) byCode(code).let { if (it is Unsupported) Unsupported("${it.name} (${root.name})") else it } else byParameters()
    }

    private fun geographic(node: Node): Result {
        val datum = datum(node) ?: return Unsupported(node.name.ifBlank { "GEOGCS" })
        return Known(CrsRegistry.match(datum, Projection.Geographic)!!)
    }

    private fun projected(root: Node, base: Node?, method: String?, params: Node): Result {
        val unsupported = Unsupported(root.name.ifBlank { "PROJCS" })
        val datum = base?.let { datum(it) } ?: return unsupported
        if (!metres(root)) return unsupported
        val values = params.children.filter { it.key.equals("PARAMETER", ignoreCase = true) }
            .associate { normal(it.name) to (it.values.getOrNull(1)?.toDoubleOrNull() ?: Double.NaN) }
        fun value(default: Double, vararg names: String) = names.firstNotNullOfOrNull { values[normal(it)] } ?: default
        val lat0 = value(0.0, "Latitude_Of_Origin", "Latitude of natural origin")
        val lon0 = value(0.0, "Central_Meridian", "Longitude of natural origin")
        val k0 = value(1.0, "Scale_Factor", "Scale factor at natural origin")
        val fe = value(0.0, "False_Easting")
        val fn = value(0.0, "False_Northing")
        val projection: Projection = when (normal(method.orEmpty())) {
            "transversemercator" -> {
                val ok = lat0 == 0.0 && lon0 in -180.0..180.0 && k0 in 0.9..1.1 && abs(fe) < 1e8 && abs(fn) < 1e8
                if (!ok) return unsupported
                Projection.TransverseMercator(lon0, k0, fe, fn)
            }
            "mercatorauxiliarysphere", "popularvisualisationpseudomercator" -> {
                if (lon0 != 0.0 || fe != 0.0 || fn != 0.0 || value(0.0, "Standard_Parallel_1") != 0.0) return unsupported
                Projection.WebMercator
            }
            "mercator1sp" -> {
                // GDAL's WKT1 for web mercator: only the PROJ4 extension tells it is spherical.
                val proj4 = root.child("EXTENSION")?.values?.getOrNull(1).orEmpty()
                if (!proj4.contains("+a=6378137 +b=6378137") || lon0 != 0.0 || fe != 0.0 || fn != 0.0) return unsupported
                Projection.WebMercator
            }
            else -> return unsupported
        }
        return Known(CrsRegistry.match(datum, projection) ?: HorizontalCrs(null, root.name.ifBlank { "TM" }, datum, projection))
    }

    /** Datum of a geographic CRS in degrees from Greenwich; null when it is not one of ours. */
    private fun datum(geog: Node): Datum? {
        val node = geog.child("DATUM", "ENSEMBLE", "TRF", "GEODETICDATUM") ?: return null
        val datum = when (normal(node.name).removePrefix("d")) {
            "wgs1984", "wgs84", "worldgeodeticsystem1984", "worldgeodeticsystem1984ensemble" -> Datum.WGS84
            // The D_ prefix of ESRI names was removed above; unprefixed names lose their own leading d.
            "datumgeodesinasional1995", "atumgeodesinasional1995", "gn1995", "dgn1995", "gn95", "dgn95" -> Datum.DGN95
            "sistemreferensigeospasialindonesia2013", "srgi2013" -> Datum.SRGI2013
            else -> return null
        }
        val ellipsoid = node.child("SPHEROID", "ELLIPSOID") ?: return null
        val a = ellipsoid.values.getOrNull(1)?.toDoubleOrNull() ?: return null
        val rf = ellipsoid.values.getOrNull(2)?.toDoubleOrNull() ?: return null
        // GRS80 (298.257222101) and rounded values pass: the difference stays below a millimetre.
        if (abs(a - 6378137.0) > 0.001 || abs(rf - 298.257223563) > 1e-4) return null
        if (node.child("TOWGS84")?.values.orEmpty().any { (it.toDoubleOrNull() ?: 1.0) != 0.0 }) return null
        val prime = geog.child("PRIMEM") ?: node.child("PRIMEM")
        if (prime != null && prime.values.getOrNull(1)?.toDoubleOrNull() != 0.0) return null
        val unit = geog.child("UNIT", "ANGLEUNIT")?.values?.getOrNull(1)?.toDoubleOrNull()
        if (unit != null && abs(unit - Math.PI / 180) > 1e-9) return null
        return datum
    }

    private fun metres(root: Node): Boolean {
        val unit = root.child("UNIT", "LENGTHUNIT") ?: root.child("AXIS")?.child("UNIT", "LENGTHUNIT") ?: return true
        val factor = unit.values.getOrNull(1)?.toDoubleOrNull() ?: return false
        return abs(factor - 1.0) < 1e-12
    }

    private fun normal(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** KEY["text",1.5,CHILD[...]]; parentheses are allowed as brackets. */
    private class Parser(private val t: String) {
        private var i = 0

        fun node(depth: Int): Node {
            require(depth < MAX_DEPTH)
            val key = word()
            require(key.isNotEmpty())
            skip()
            require(i < t.length && (t[i] == '[' || t[i] == '('))
            i++
            val values = ArrayList<String>()
            val children = ArrayList<Node>()
            while (true) {
                skip()
                require(i < t.length)
                when {
                    t[i] == '"' -> values += quoted()
                    t[i] == ']' || t[i] == ')' -> { i++; return Node(key, values, children) }
                    t[i] == ',' -> i++
                    else -> {
                        val start = i
                        val w = word()
                        require(w.isNotEmpty())
                        skip()
                        if (i < t.length && (t[i] == '[' || t[i] == '(')) {
                            i = start
                            children += node(depth + 1)
                        } else {
                            values += w
                        }
                    }
                }
            }
        }

        private fun skip() {
            while (i < t.length && t[i].isWhitespace()) i++
        }

        private fun word(): String {
            skip()
            val start = i
            while (i < t.length && (t[i].isLetterOrDigit() || t[i] in "_.+-")) i++
            return t.substring(start, i)
        }

        private fun quoted(): String {
            val sb = StringBuilder()
            i++
            while (true) {
                require(i < t.length)
                if (t[i] == '"') {
                    if (t.getOrNull(i + 1) != '"') break
                    i++
                }
                sb.append(t[i++])
            }
            i++
            return sb.toString()
        }
    }
}
