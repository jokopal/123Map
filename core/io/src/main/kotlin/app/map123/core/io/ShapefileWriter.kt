package app.map123.core.io

import app.map123.core.geo.Crs
import app.map123.core.geo.XY
import app.map123.core.model.GeometryType
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * ESRI Shapefile (per the 1998 ESRI technical description) for one table, zipped: .shp/.shx (2D Point, PolyLine or
 * Polygon; incomplete geometries are Null shapes), .dbf (dBASE III, UTF-8 text, field names cut to 10 characters
 * and made unique), .prj (ESRI WKT) and .cpg (UTF-8).
 */
internal object ShapefileWriter {
    private const val NULL_SHAPE = 0

    fun writeZip(table: ExportTable, baseName: String, dest: File) {
        val (shp, shx) = shapes(table)
        ZipOutputStream(dest.outputStream().buffered()).use { zip ->
            fun entry(ext: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry("$baseName.$ext"))
                zip.write(bytes)
                zip.closeEntry()
            }
            entry("shp", shp)
            entry("shx", shx)
            entry("dbf", dbf(table))
            entry("prj", Crs.esriWkt(table.epsg).toByteArray(Charsets.US_ASCII))
            entry("cpg", "UTF-8".toByteArray(Charsets.US_ASCII))
        }
    }

    private fun shapeType(type: GeometryType) = when (type) {
        GeometryType.POINT -> 1
        GeometryType.LINE -> 3
        GeometryType.POLYGON -> 5
    }

    /** Builds .shp and .shx together. Big-endian for file/record headers, little-endian for shape content. */
    internal fun shapes(table: ExportTable): Pair<ByteArray, ByteArray> {
        val type = shapeType(table.geometryType)
        val shapes = table.rows.map { row -> table.geometry(row)?.map(table::xy) }
        val contents = shapes.map { content(table.geometryType, type, it) }
        val all = shapes.filterNotNull().flatten()
        val shpLength = 100 + contents.sumOf { 8 + it.size }
        val shxLength = 100 + 8 * contents.size
        val shp = ByteBuffer.allocate(shpLength)
        val shx = ByteBuffer.allocate(shxLength)
        header(shp, shpLength, type, all)
        header(shx, shxLength, type, all)
        contents.forEachIndexed { i, c ->
            shx.order(ByteOrder.BIG_ENDIAN).putInt(shp.position() / 2).putInt(c.size / 2)
            shp.order(ByteOrder.BIG_ENDIAN).putInt(i + 1).putInt(c.size / 2)
            shp.put(c)
        }
        return shp.array() to shx.array()
    }

    private fun header(b: ByteBuffer, length: Int, type: Int, all: List<XY>) {
        b.order(ByteOrder.BIG_ENDIAN).putInt(9994)
        repeat(5) { b.putInt(0) }
        b.putInt(length / 2)
        b.order(ByteOrder.LITTLE_ENDIAN).putInt(1000).putInt(type)
        if (all.isEmpty()) repeat(4) { b.putDouble(0.0) } else {
            b.putDouble(all.minOf { it.x }).putDouble(all.minOf { it.y }).putDouble(all.maxOf { it.x }).putDouble(all.maxOf { it.y })
        }
        repeat(4) { b.putDouble(0.0) } // Z and M ranges unused
    }

    private fun content(geometry: GeometryType, type: Int, g: List<XY>?): ByteArray {
        if (g == null) return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(NULL_SHAPE).array()
        if (geometry == GeometryType.POINT) {
            return ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).putInt(type).putDouble(g[0].x).putDouble(g[0].y).array()
        }
        // Polygon: one closed ring, clockwise (outer ring rule of the shapefile spec).
        val points = if (geometry == GeometryType.POLYGON) {
            val ring = if (signedArea(g) > 0) g.reversed() else g
            ring + ring.first()
        } else {
            g
        }
        val b = ByteBuffer.allocate(4 + 32 + 4 + 4 + 4 + 16 * points.size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(type)
        b.putDouble(points.minOf { it.x }).putDouble(points.minOf { it.y }).putDouble(points.maxOf { it.x }).putDouble(points.maxOf { it.y })
        b.putInt(1).putInt(points.size).putInt(0)
        points.forEach { b.putDouble(it.x).putDouble(it.y) }
        return b.array()
    }

    /** Positive when counterclockwise. Relative to the first point: projected coordinates are too large for their products. */
    private fun signedArea(ring: List<XY>): Double {
        val o = ring[0]
        var s = 0.0
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            s += (a.x - o.x) * (b.y - o.y) - (b.x - o.x) * (a.y - o.y)
        }
        return s / 2
    }

    // ---- dBASE III ----

    private class DbfField(val name: String, val type: Char, val length: Int, val decimals: Int, val format: (Any?) -> String)

    /** dBASE field names: ASCII, at most 10 characters, unique ignoring case. */
    internal fun dbfNames(names: List<String>): List<String> {
        val used = mutableSetOf<String>()
        return names.map { n ->
            val ascii = n.map { if (it.code in 33..126 && (it.isLetterOrDigit() || it == '_')) it else '_' }.joinToString("").ifEmpty { "field" }
            uniqueIn(ascii, used, maxLength = 10)
        }
    }

    internal fun dbf(table: ExportTable): ByteArray {
        val names = dbfNames(table.columns.map { it.name })
        val fields = table.columns.mapIndexed { i, c ->
            when (c.kind) {
                Kind.TEXT -> {
                    val width = table.rows.maxOfOrNull { utf8Prefix(text(it.values[i]), 254).size }?.coerceAtLeast(1) ?: 1
                    DbfField(names[i], 'C', width, 0) { text(it) }
                }
                Kind.REAL -> DbfField(names[i], 'N', 20, c.decimals) { v ->
                    (v as? Number)?.toDouble()?.takeIf { it.isFinite() }?.let { String.format(Locale.ROOT, "%.${c.decimals}f", it) } ?: ""
                }
                Kind.INT -> DbfField(names[i], 'N', 10, 0) { v -> (v as? Number)?.toLong()?.toString() ?: "" }
            }
        }
        val headerLength = 32 + 32 * fields.size + 1
        val recordLength = 1 + fields.sumOf { it.length }
        val out = ByteArrayOutputStream()
        val head = ByteBuffer.allocate(headerLength).order(ByteOrder.LITTLE_ENDIAN)
        val now = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        head.put(0x03).put((now.get(Calendar.YEAR) - 1900).toByte()).put((now.get(Calendar.MONTH) + 1).toByte()).put(now.get(Calendar.DAY_OF_MONTH).toByte())
        head.putInt(table.rows.size).putShort(headerLength.toShort()).putShort(recordLength.toShort())
        head.put(ByteArray(20))
        for (f in fields) {
            val name = f.name.toByteArray(Charsets.US_ASCII)
            head.put(name).put(ByteArray(11 - name.size))
            head.put(f.type.code.toByte()).put(ByteArray(4)).put(f.length.toByte()).put(f.decimals.toByte()).put(ByteArray(14))
        }
        head.put(0x0D)
        out.write(head.array())
        for (row in table.rows) {
            out.write(' '.code)
            fields.forEachIndexed { i, f ->
                val raw = f.format(row.values[i])
                val cell = if (f.type == 'C') {
                    val bytes = utf8Prefix(raw, f.length)
                    bytes + ByteArray(f.length - bytes.size) { ' '.code.toByte() }
                } else {
                    // Numbers are right-aligned; a value too wide for the field is left empty rather than corrupted.
                    (if (raw.length <= f.length) raw.padStart(f.length) else " ".repeat(f.length)).toByteArray(Charsets.US_ASCII)
                }
                out.write(cell)
            }
        }
        out.write(0x1A)
        return out.toByteArray()
    }

    /** UTF-8 bytes of [s], cut to at most [max] bytes without splitting a character. */
    internal fun utf8Prefix(s: String, max: Int): ByteArray {
        val bytes = s.toByteArray(Charsets.UTF_8)
        if (bytes.size <= max) return bytes
        var end = max
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end--
        return bytes.copyOf(end)
    }
}
