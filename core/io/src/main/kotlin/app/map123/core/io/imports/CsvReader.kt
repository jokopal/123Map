package app.map123.core.io.imports

import app.map123.core.io.uniqueIn
import java.io.File
import java.io.Reader
import java.io.StringReader
import java.util.Locale

/**
 * CSV and other delimited text: the delimiter, decimal comma, encoding and coordinate columns are detected; a WKT
 * column is read as geometry. Without recognisable columns the caller is asked to choose them (I-07).
 */
internal class CsvReader(private val ctx: ImportContext) {
    private class Layout(val columns: CsvColumns?, val wkt: Int?, val geographic: Boolean, val header: Boolean)

    fun read(file: File, baseName: String): List<RawLayer> {
        val delimiter = Delimiters.detect(TextFiles.head(file))
        val rows = ArrayList<List<String>>()
        TextFiles.open(file, ctx).use { reader ->
            val parser = CsvParser(reader, delimiter.char)
            while (true) {
                val row = parser.next() ?: break
                if (row.all { it.isBlank() } || (rows.isEmpty() && isSepLine(row, delimiter.char))) continue
                if (row.size > MAX_COLUMNS) tooLarge("columns")
                if (rows.size > ctx.limits.maxFeatures) tooLarge("features")
                row.forEach { ctx.meter.text(it) }
                rows += row
            }
        }
        if (rows.isEmpty()) throw ImportException(ImportError.EMPTY)
        val first = rows[0]
        val layout = layout(first)
        val used = mutableSetOf<String>()
        val names = first.mapIndexed { i, cell -> uniqueIn(if (layout.header) cell.trim().ifEmpty { "field" } else "column_${i + 1}", used) }
        val data = if (layout.header) rows.subList(1, rows.size) else rows
        val taken = setOfNotNull(layout.columns?.x, layout.columns?.y, layout.columns?.height, layout.wkt)
        val attributes = names.indices.filter { it !in taken }
        val normal = attributes.associateWith { c -> NumberColumn.of(data.asSequence().map { it.getOrNull(c).orEmpty().trim() }, delimiter.char) }
        var crs: CrsWkt.Result? = null
        var numeric = 0
        val features = ArrayList<RawFeature>(data.size)
        for (row in data) {
            fun cell(i: Int) = row.getOrNull(i).orEmpty().trim()
            val geometries: List<ImportedGeometry> = if (layout.wkt != null) {
                wkt(cell(layout.wkt)) { srid -> if (crs == null) crs = CrsWkt.byCode(srid) }
            } else {
                point(layout.columns!!, ::cell).also { g -> if (g.any { it is ImportedGeometry.Points && it.points[0].lat.isFinite() }) numeric++ }
            }
            features += rawFeature(ctx, attributes.map { names[it] to normal.getValue(it).tidy(cell(it)) }, geometries)
        }
        if (features.isEmpty()) throw ImportException(ImportError.EMPTY)
        if (layout.wkt == null && numeric == 0) throw columnsNeeded(first)
        return listOf(RawLayer(baseName, crs, features, wgs84ByDefault = layout.geographic))
    }

    private fun isSepLine(row: List<String>, delimiter: Char) =
        row.size <= 2 && row[0].startsWith("sep=", ignoreCase = true) && (row.size == 1 || delimiter == ';' || row[1].isEmpty())

    private fun columnsNeeded(first: List<String>) =
        ImportException(ImportError.CSV_COLUMNS_NEEDED, first.joinToString("\n") { it.trim().replace('\n', ' ').replace('\r', ' ') })

    private fun layout(first: List<String>): Layout {
        ctx.options.csvColumns?.let { c ->
            val used = listOfNotNull(c.x, c.y, c.height)
            if (used.any { it !in first.indices }) throw columnsNeeded(first)
            val header = Numbers.coordinate(first[c.x]) == null || Numbers.coordinate(first[c.y]) == null
            return Layout(c, null, geographic = false, header = header)
        }
        return CsvHeader.find(first)?.let { Layout(it.columns, it.wkt, it.geographic, header = true) } ?: throw columnsNeeded(first)
    }

    private fun point(c: CsvColumns, cell: (Int) -> String): List<ImportedGeometry> {
        val x = cell(c.x)
        val y = cell(c.y)
        if (x.isEmpty() && y.isEmpty()) return emptyList()
        ctx.meter.vertices(1)
        val p = ImportedPoint(Numbers.coordinate(y) ?: Double.NaN, Numbers.coordinate(x) ?: Double.NaN, c.height?.let { Numbers.parse(cell(it)) })
        return listOf(ImportedGeometry.Points(listOf(p)))
    }

    private fun wkt(text: String, onSrid: (Int) -> Unit): List<ImportedGeometry> {
        if (text.isEmpty()) return emptyList()
        return try {
            val parsed = WktReader(ctx.meter).read(text)
            parsed.srid?.takeIf { it > 0 }?.let(onSrid)
            parsed.geometries
        } catch (_: WktReader.BadWkt) {
            listOf(ImportedGeometry.Points(listOf(ImportedPoint(Double.NaN, Double.NaN)))) // counted as unreadable coordinates
        } catch (e: WktReader.UnsupportedWkt) {
            ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, e.type)
            emptyList()
        }
    }

    companion object {
        private const val MAX_COLUMNS = 2_000

        /** Text whose first row names coordinate columns. */
        fun looksLikeCsv(head: String): Boolean {
            val first = try {
                CsvParser(StringReader(head), Delimiters.detect(head).char).next()
            } catch (_: ImportException) {
                null
            }
            return first != null && first.size > 1 && CsvHeader.find(first) != null
        }
    }
}

/** Coordinate columns by their usual names. */
internal object CsvHeader {
    class Found(val columns: CsvColumns?, val wkt: Int?, val geographic: Boolean)

    private val LAT = setOf("lat", "latitude", "lintang", "gpslat", "gpslatitude", "latdd", "latwgs84", "latdec", "ylat")
    private val LON = setOf("lon", "long", "lng", "longitude", "bujur", "gpslon", "gpslong", "gpslng", "gpslongitude", "londd", "longdd", "lonwgs84", "longwgs84", "londec", "xlon", "xlong")
    private val Y = setOf("y", "northing", "north", "n", "utara", "ycoord", "ycoordinate", "coordy", "koordinaty", "koordy", "pointy", "utmy", "utmn", "utmnorthing")
    private val X = setOf("x", "easting", "east", "e", "timur", "xcoord", "xcoordinate", "coordx", "koordinatx", "koordx", "pointx", "utmx", "utme", "utmeasting")
    private val WKT = setOf("wkt", "wktgeom", "geomwkt", "geom", "geometry", "thegeom")

    /** "height" and "tinggi" are left alone: they are as often the height of a tree or a pole. */
    private val HEIGHT = setOf("z", "elev", "elevation", "elevasi", "altitude", "alt", "ketinggian", "zcoord", "koordinatz")

    fun find(header: List<String>): Found? {
        val names = header.map { normal(it) }
        fun index(set: Set<String>) = names.indexOfFirst { it in set }.takeIf { it >= 0 }
        index(WKT)?.let { return Found(null, it, geographic = false) }
        val height = index(HEIGHT)
        val lat = index(LAT)
        val lon = index(LON)
        if (lat != null && lon != null) return Found(CsvColumns(lon, lat, height), null, geographic = true)
        val x = index(X)
        val y = index(Y)
        if (x != null && y != null) return Found(CsvColumns(x, y, height), null, geographic = false)
        return null
    }

    /** Lower case letters and digits; units in brackets dropped. */
    private fun normal(s: String) = s.replace(Regex("[(\\[][^)\\]]*[)\\]]"), "").lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
}

internal object Numbers {
    /** Degrees[ minutes[ seconds]] with optional signs and hemisphere, English or Indonesian (LU/LS, BT/BB). */
    private val DMS = Regex(
        "^(LU|LS|BT|BB|[NSEW])?\\s*([+-]?)(\\d{1,3}(?:[.,]\\d+)?)\\s*[°º˚:]?\\s*(?:(\\d{1,2}(?:[.,]\\d+)?)\\s*['’′:]?\\s*)?" +
            "(?:(\\d{1,2}(?:[.,]\\d+)?)\\s*(?:[\"”″]|'')?\\s*)?(LU|LS|BT|BB|[NSEW])?$",
        RegexOption.IGNORE_CASE,
    )

    fun coordinate(text: String): Double? = parse(text) ?: dms(text)

    /** A number with a decimal point or comma, thousands separators allowed when they cannot be mistaken. */
    fun parse(text: String): Double? {
        var t = text.trim().filter { it != ' ' && it != '\u00A0' && it != '\u202F' }
        if (t.isEmpty() || t.length > 40 || text.trim().contains(' ') && !GROUPED.matches(text.trim())) return null
        val commas = t.count { it == ',' }
        val dots = t.count { it == '.' }
        t = when {
            commas > 0 && dots > 0 -> if (t.lastIndexOf(',') > t.lastIndexOf('.')) t.replace(".", "").replace(',', '.') else t.replace(",", "")
            commas > 1 -> t.replace(",", "")
            commas == 1 -> t.replace(',', '.')
            dots > 1 -> t.replace(".", "")
            else -> t
        }
        // toDouble would also take "1d", "0x1p3" or "NaN".
        if (t.any { !it.isDigit() && it !in "+-.eE" }) return null
        return t.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    private val GROUPED = Regex("[+-]?\\d{1,3}([ \\u00A0\\u202F]\\d{3})+([.,]\\d+)?")

    private fun dms(text: String): Double? {
        val t = text.trim()
        if (t.length > 40) return null
        val m = DMS.matchEntire(t)?.groupValues ?: return null
        fun part(s: String) = if (s.isEmpty()) 0.0 else s.replace(',', '.').toDouble()
        val minutes = part(m[4])
        val seconds = part(m[5])
        if (minutes >= 60 || seconds > 60) return null
        val value = part(m[3]) + minutes / 60 + seconds / 3600
        val negative = m[2] == "-" || listOf(m[1], m[6]).any { it.uppercase() in setOf("S", "LS", "W", "BB") }
        return if (negative) -value else value
    }
}

/** How the numbers of one column are written; only a column that is consistent is changed. */
internal enum class NumberColumn {
    AS_IS, DECIMAL_COMMA, COMMA_THOUSANDS;

    fun tidy(cell: String): String = when (this) {
        AS_IS -> cell
        DECIMAL_COMMA -> cell.replace(".", "").replace(',', '.')
        COMMA_THOUSANDS -> cell.replace(",", "")
    }

    companion object {
        private val COMMA = Regex("[+-]?(\\d{1,3}(\\.\\d{3})+|\\d+)(,\\d+)?")
        private val POINT = Regex("[+-]?(\\d{1,3}(,\\d{3})+|\\d+)(\\.\\d+)?")
        private val AMBIGUOUS = Regex("[+-]?\\d{1,3},\\d{3}")

        fun of(cells: Sequence<String>, delimiter: Char): NumberColumn {
            var comma = true
            var point = true
            var anyComma = false
            var clear = false // some value shows what the comma means
            for (c in cells) {
                if (c.isEmpty()) continue
                if (c.length > 40) return AS_IS
                comma = comma && COMMA.matches(c)
                point = point && POINT.matches(c)
                if (!comma && !point) return AS_IS
                if (c.contains(',')) {
                    anyComma = true
                    if (!AMBIGUOUS.matches(c)) clear = true
                }
            }
            if (!anyComma) return AS_IS
            return when {
                comma && point -> if (delimiter != ',') DECIMAL_COMMA else AS_IS // 1,234 in a comma file: cannot tell
                comma && (clear || delimiter != ',') -> DECIMAL_COMMA
                point && clear -> COMMA_THOUSANDS
                else -> AS_IS
            }
        }
    }
}

internal object Delimiters {
    class Found(val char: Char)

    private val CANDIDATES = listOf(';', '\t', '|', ',')
    private const val ROWS = 20

    /** The delimiter that splits the first rows evenly, else the one that splits the first row most. */
    fun detect(head: String): Found {
        val text = head.trimStart('\uFEFF', '\r', '\n', ' ')
        if (text.startsWith("sep=", ignoreCase = true) && text.length > 4) return Found(text[4])
        val split = CANDIDATES.associateWith { counts(text, it) }
        for ((c, n) in split) if (n.isNotEmpty() && n[0] > 1 && n.all { it == n[0] }) return Found(c)
        return Found(split.maxByOrNull { it.value.firstOrNull() ?: 0 }?.key ?: ',')
    }

    private fun counts(text: String, delimiter: Char): List<Int> {
        val out = ArrayList<Int>()
        try {
            val parser = CsvParser(StringReader(text), delimiter)
            while (out.size < ROWS) {
                val row = parser.next() ?: break
                if (row.any { it.isNotBlank() }) out += row.size
            }
        } catch (_: ImportException) {
            return out // a quoted cell was cut at the end of the sample
        }
        // The last row of a sample may be cut.
        return if (out.size in 2 until ROWS && text.length > 60_000) out.dropLast(1) else out
    }
}

/** RFC 4180 with tolerance: quotes count only at the start of a cell; CR, LF and CRLF end rows. */
internal class CsvParser(private val reader: Reader, private val delimiter: Char) {
    private val buf = CharArray(32 * 1024)
    private var pos = 0
    private var end = 0

    private fun peek(): Int {
        if (pos == end) {
            end = reader.read(buf, 0, buf.size)
            pos = 0
            if (end <= 0) {
                end = 0
                return -1
            }
        }
        return buf[pos].code
    }

    private fun read(): Int = peek().also { if (it >= 0) pos++ }

    /** Null at the end of the file. */
    fun next(): List<String>? {
        if (peek() < 0) return null
        val row = ArrayList<String>()
        val cell = StringBuilder()
        while (true) {
            var c = read()
            if (c == '"'.code && cell.isEmpty()) {
                quoted(cell)
                c = read()
                // Text after the closing quote belongs to the cell.
                while (c >= 0 && c != delimiter.code && c != '\n'.code && c != '\r'.code) {
                    append(cell, c)
                    c = read()
                }
            }
            when (c) {
                delimiter.code -> {
                    row += cell.toString()
                    cell.setLength(0)
                }
                -1, '\n'.code, '\r'.code -> {
                    if (c == '\r'.code && peek() == '\n'.code) read()
                    row += cell.toString()
                    return row
                }
                else -> append(cell, c)
            }
        }
    }

    private fun quoted(cell: StringBuilder) {
        while (true) {
            val c = read()
            if (c < 0) corrupt("unclosed quote")
            if (c == '"'.code) {
                if (peek() != '"'.code) return
                read()
            }
            append(cell, c)
        }
    }

    private fun append(cell: StringBuilder, c: Int) {
        if (cell.length >= MAX_CELL) corrupt("cell too long")
        cell.append(c.toChar())
    }

    private companion object {
        const val MAX_CELL = 20_000_000
    }
}
