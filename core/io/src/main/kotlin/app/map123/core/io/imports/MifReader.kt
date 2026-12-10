package app.map123.core.io.imports

import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import java.io.File
import java.nio.charset.Charset

/**
 * MapInfo Interchange Format (I-08): the .mif holds the header and geometries, the .mid one attribute row per object.
 * A zip may hold several layers; a lone .mif gives geometries without attributes. Binary .tab is not read.
 */
internal class MifReader(private val ctx: ImportContext) {

    fun readZip(file: File): List<RawLayer> = ZipArchive(file, ctx.limits).use { zip ->
        val mifs = zip.entries.filter { it.extension == "mif" }
        if (mifs.isEmpty()) corrupt("no .mif in the zip")
        mifs.map { mif ->
            val base = mif.path.substringBeforeLast('.')
            val mid = zip.entries.firstOrNull { it.path.equals("$base.mid", ignoreCase = true) }
            TempDir().use { tmp ->
                val m = tmp.file("mif").also { zip.extract(mif, it) }
                val d = mid?.let { e -> tmp.file("mid").also { zip.extract(e, it) } }
                read(m, d, base.substringAfterLast('/'))
            }
        }
    }

    fun readLoose(file: File, base: String): List<RawLayer> = listOf(read(file, null, base))

    private fun read(mif: File, mid: File?, name: String): RawLayer {
        val header = mif.bufferedReader(Charsets.ISO_8859_1).use { r -> generateSequence { r.readLine() }.takeWhile { !it.trim().equals("data", true) }.toList() }
        val charsetName = header.firstNotNullOfOrNull { CHARSET.find(it)?.groupValues?.get(1) }
        val delimiter = header.firstNotNullOfOrNull { DELIMITER.find(it)?.groupValues?.get(1) }?.firstOrNull() ?: '\t'
        val crs = header.firstOrNull { it.trim().startsWith("coordsys", true) }?.let(::coordSys) ?: CrsWkt.None
        val columns = columns(header)
        val text = decode(mif.readBytes(), charsetName)
        val dataAt = DATA.find(text)?.range?.last ?: corrupt("no Data section")
        val geometries = Geometries(Tokens(text.substring(dataAt + 1))).all()
        val rows = mid?.let { decode(it.readBytes(), charsetName) }?.lineSequence()?.filter { it.isNotEmpty() }?.map { split(it, delimiter) }?.toList()
        if (mid == null && columns.isNotEmpty()) ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, "$name.mid")
        val features = geometries.mapIndexedTo(ArrayList()) { i, g ->
            val row = rows?.getOrNull(i)
            rawFeature(ctx, columns.mapIndexed { k, c -> c.first to row?.getOrNull(k) }, g)
        }
        val types = geometries.flatten().map {
            when (it) {
                is ImportedGeometry.Points -> GeometryType.POINT
                is ImportedGeometry.Lines -> GeometryType.LINE
                is ImportedGeometry.Polygons -> GeometryType.POLYGON
            }
        }
        val fields = columns.filter { !NameFields.isName(it.first) && !NameFields.isRemarks(it.first) }.map { ImportedField(it.first, if (it.second) AttributeType.NUMERIC else AttributeType.TEXT) }
        return RawLayer(
            name, crs, features, fields, types.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: GeometryType.POINT,
            textFields = columns.filter { !it.second }.map { it.first }.toSet(),
        )
    }

    /** Name and whether numeric. */
    private fun columns(header: List<String>): List<Pair<String, Boolean>> {
        val at = header.indexOfFirst { it.trim().startsWith("columns", true) }
        if (at < 0) return emptyList()
        val n = header[at].trim().split(WS).getOrNull(1)?.toIntOrNull() ?: corrupt("Columns")
        if (n < 0 || at + n >= header.size) corrupt("Columns")
        return (1..n).map { k ->
            val parts = header[at + k].trim().split(WS, limit = 2)
            val type = parts.getOrNull(1).orEmpty().lowercase()
            parts[0] to (type.startsWith("integer") || type.startsWith("smallint") || type.startsWith("largeint") || type.startsWith("float") || type.startsWith("decimal"))
        }
    }

    /** Values of one .mid line; quoted with "" escapes. */
    private fun split(line: String, d: Char): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quoted && c == '"' && line.getOrNull(i + 1) == '"' -> { sb.append('"'); i++ }
                c == '"' -> quoted = !quoted
                !quoted && c == d -> { out += sb.toString(); sb.clear() }
                else -> sb.append(c)
            }
            i++
        }
        out += sb.toString()
        return out
    }

    private class Tokens(private val s: String) {
        private var i = 0

        fun next(): String? {
            while (i < s.length && (s[i].isWhitespace() || s[i] == ',' || s[i] == '(' || s[i] == ')')) i++
            if (i >= s.length) return null
            if (s[i] == '"') {
                val end = s.indexOf('"', i + 1).let { if (it < 0) s.length else it }
                return s.substring(i, end).also { i = end + 1 }
            }
            val start = i
            while (i < s.length && !s[i].isWhitespace() && s[i] != ',' && s[i] != '(' && s[i] != ')') i++
            return s.substring(start, i)
        }

        fun peek(): String? {
            val at = i
            return next().also { i = at }
        }
    }

    private inner class Geometries(private val t: Tokens) {
        /** One entry per object, in .mid order; an empty list for "none" or what cannot be read. */
        fun all(): List<List<ImportedGeometry>> {
            val out = ArrayList<List<ImportedGeometry>>()
            while (true) {
                val k = t.next() ?: break
                when (k.lowercase()) {
                    in OBJECTS -> out += obj(k.lowercase())
                    else -> Unit // style clauses (Pen, Brush, Symbol, Center, Smooth…) and their values
                }
            }
            return out
        }

        private fun num() = t.next()?.toDoubleOrNull() ?: corrupt("number expected")
        private fun count() = num().toInt().also { if (it < 0) corrupt("count") }

        private fun pts(n: Int): List<ImportedPoint> {
            ctx.meter.vertices(n)
            return List(n) { val x = num(); val y = num(); ImportedPoint(y, x) }
        }

        private fun obj(k: String): List<ImportedGeometry> = when (k) {
            "none" -> emptyList()
            "point" -> listOf(ImportedGeometry.Points(pts(1)))
            "multipoint" -> listOf(ImportedGeometry.Points(pts(count())))
            "line" -> listOf(ImportedGeometry.Lines(listOf(pts(2))))
            "pline" -> {
                val multiple = t.peek().equals("multiple", true)
                if (multiple) {
                    t.next()
                    val n = count()
                    listOf(ImportedGeometry.Lines(List(n) { pts(count()) }))
                } else {
                    listOf(ImportedGeometry.Lines(listOf(pts(count()))))
                }
            }
            "region" -> listOf(region(List(count()) { pts(count()) }))
            "rect", "roundrect" -> {
                val (a, b) = pts(2)
                if (k == "roundrect") num()
                listOf(ImportedGeometry.Polygons(listOf(listOf(listOf(a, ImportedPoint(a.lat, b.lon), b, ImportedPoint(b.lat, a.lon))))))
            }
            "collection" -> {
                val n = count()
                (0 until n).flatMap { obj(t.next()?.lowercase() ?: corrupt("collection")) }
            }
            else -> {
                // Arc, Ellipse, Text: no surveyed geometry; skip their numbers.
                ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, "MIF $k")
                if (k == "text") t.next()
                repeat(if (k == "arc") 6 else 4) { num() }
                emptyList()
            }
        }
    }

    /** MapInfo regions list rings without roles: a ring inside the previous outer ring is its hole. */
    private fun region(rings: List<List<ImportedPoint>>): ImportedGeometry.Polygons {
        val polygons = ArrayList<MutableList<List<ImportedPoint>>>()
        for (raw in rings) {
            val ring = if (raw.size > 1 && raw.first() == raw.last()) raw.dropLast(1) else raw
            if (ring.isEmpty()) continue
            val outer = polygons.lastOrNull { inside(ring.first(), it.first()) }
            if (outer != null) outer += ring else polygons += mutableListOf(ring)
        }
        return ImportedGeometry.Polygons(polygons)
    }

    private fun inside(p: ImportedPoint, ring: List<ImportedPoint>): Boolean {
        var c = false
        var j = ring.lastIndex
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[j]
            if ((a.lat > p.lat) != (b.lat > p.lat) && p.lon < (b.lon - a.lon) * (p.lat - a.lat) / (b.lat - a.lat) + a.lon) c = !c
            j = i
        }
        return c
    }

    /** Lat/long and Transverse Mercator on WGS84 (datum 104); anything else is named, not guessed. */
    private fun coordSys(line: String): CrsWkt.Result {
        val t = line.trim().replace(Regex("(?i)\\s+bounds.*$"), "")
        val m = EARTH.find(t) ?: return CrsWkt.Unsupported(t.take(80))
        val v = m.groupValues[1].split(',').map { it.trim().trim('"') }
        val projection = v.getOrNull(0)?.toIntOrNull()
        val datum = v.getOrNull(1)?.toIntOrNull()
        if (datum != 104) return CrsWkt.Unsupported(t.take(80))
        return when {
            projection == 1 -> CrsWkt.byCode(4326)
            projection == 8 && v.getOrNull(2) == "m" && v.size >= 8 -> {
                val (lon0, lat0, k, fe, fn) = v.subList(3, 8).map { it.toDoubleOrNull() ?: return CrsWkt.Unsupported(t.take(80)) }
                CrsWkt.parse(
                    "PROJCS[\"MapInfo TM\",GEOGCS[\"WGS 84\",DATUM[\"WGS_1984\",SPHEROID[\"WGS 84\",6378137,298.257223563]],PRIMEM[\"Greenwich\",0]," +
                        "UNIT[\"degree\",0.0174532925199433]],PROJECTION[\"Transverse_Mercator\"],PARAMETER[\"latitude_of_origin\",$lat0]," +
                        "PARAMETER[\"central_meridian\",$lon0],PARAMETER[\"scale_factor\",$k],PARAMETER[\"false_easting\",$fe]," +
                        "PARAMETER[\"false_northing\",$fn],UNIT[\"metre\",1]]",
                ).let { if (it is CrsWkt.None) CrsWkt.Unsupported(t.take(80)) else it }
            }
            else -> CrsWkt.Unsupported(t.take(80))
        }
    }

    /** "Neutral" (GDAL's default) and unknown names: UTF-8 when the bytes are valid UTF-8, else Windows-1252. */
    private fun decode(bytes: ByteArray, name: String?): String {
        val n = name?.lowercase()
        if (n == "utf-8" || n == "utf8") return String(bytes, Charsets.UTF_8)
        val cp1252 = runCatching { Charset.forName("windows-1252") }.getOrDefault(Charsets.ISO_8859_1)
        if (n == "windowslatin1") return String(bytes, cp1252)
        return try {
            Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        } catch (_: java.nio.charset.CharacterCodingException) {
            if (n != "neutral") ctx.warnings.add(ImportWarningKind.ENCODING_GUESSED, 1, name.orEmpty())
            String(bytes, cp1252)
        }
    }

    companion object {
        private val WS = Regex("\\s+")
        private val CHARSET = Regex("(?i)^\\s*charset\\s+\"([^\"]*)\"")
        private val DELIMITER = Regex("(?i)^\\s*delimiter\\s+\"(.)\"")
        private val DATA = Regex("(?im)^\\s*data\\s*$")
        private val EARTH = Regex("(?i)coordsys\\s+earth\\s+projection\\s+(.*)$")
        private val OBJECTS = setOf("none", "point", "multipoint", "line", "pline", "region", "rect", "roundrect", "collection", "arc", "ellipse", "text")

        /** The first line of a .mif is "Version n". */
        fun looksLikeMif(text: String) = Regex("(?i)^version\\s+\\d+").containsMatchIn(text.trimStart())
    }
}
