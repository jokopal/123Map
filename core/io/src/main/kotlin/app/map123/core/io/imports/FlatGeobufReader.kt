package app.map123.core.io.imports

import app.map123.core.io.plain
import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * FlatGeobuf (I-08): the header, the spatial index skipped, then size-prefixed features. Only the FlatBuffers needed
 * for the published schema (Header, Column, Crs, Feature, Geometry) are read; everything is bounds-checked.
 */
internal class FlatGeobufReader(private val ctx: ImportContext) {

    fun read(file: File, base: String): List<RawLayer> {
        val bytes = file.readBytes()
        if (!isFlatGeobuf(bytes, bytes.size)) corrupt("not FlatGeobuf")
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val headerSize = u32(buf, 8)
        val headerStart = 12
        if (headerSize <= 0 || headerStart + headerSize > bytes.size) corrupt("header size")
        val header = Fb(buf, headerStart, headerStart + headerSize).root()
        val name = header.string(0)?.takeIf { it.isNotBlank() } ?: base
        val headerType = header.ubyte(2)
        val columns = header.tables(7).map { Column(it.string(0) ?: "", it.ubyte(1)) }
        val count = header.ulong(8)
        val nodeSize = header.ushort(9, 16)
        val crs = header.table(10)?.let(::crs) ?: CrsWkt.None

        var pos = headerStart + headerSize
        if (nodeSize > 0 && count > 0) pos += indexSize(count, nodeSize)
        val features = ArrayList<RawFeature>()
        while (pos + 4 <= bytes.size) {
            val size = u32(buf, pos)
            pos += 4
            if (size <= 0 || pos + size > bytes.size) corrupt("feature size")
            val f = Fb(buf, pos, pos + size).root()
            val geometries = f.table(0)?.let { geometry(it, headerType) }.orEmpty()
            val own = f.tables(2).map { Column(it.string(0) ?: "", it.ubyte(1)) }.ifEmpty { columns }
            features += rawFeature(ctx, properties(f.bytes(1), own), geometries)
            pos += size
        }
        val kind = when (headerType) {
            LINE, MULTI_LINE -> GeometryType.LINE
            POLYGON, MULTI_POLYGON -> GeometryType.POLYGON
            else -> GeometryType.POINT
        }
        val fields = columns.filter { !NameFields.isName(it.name) && !NameFields.isRemarks(it.name) }
            .map { ImportedField(it.name, if (it.type in NUMERIC) AttributeType.NUMERIC else AttributeType.TEXT) }
        val text = columns.filter { it.type == STRING }.map { it.name }.toSet()
        return listOf(RawLayer(name, crs, features, fields.takeIf { columns.isNotEmpty() }, kind, textFields = text))
    }

    private class Column(val name: String, val type: Int)

    private fun crs(c: Fb.Table): CrsWkt.Result {
        val wkt = c.string(4)
        if (!wkt.isNullOrBlank()) CrsWkt.parse(wkt).let { if (it !is CrsWkt.None) return it }
        val org = c.string(0).orEmpty()
        val code = c.int(1)
        return when {
            code <= 0 -> CrsWkt.None
            org.isBlank() || org.equals("EPSG", true) -> CrsWkt.byCode(code).let { if (it is CrsWkt.Unsupported) CrsWkt.Unsupported("EPSG:$code") else it }
            else -> CrsWkt.Unsupported("$org:$code")
        }
    }

    private fun geometry(g: Fb.Table, headerType: Int): List<ImportedGeometry> {
        val type = g.ubyte(6).takeIf { it != 0 } ?: headerType
        if (type == MULTI_POLYGON || type == COLLECTION) {
            return g.tables(7).flatMap { geometry(it, if (type == MULTI_POLYGON) POLYGON else 0) }
                .let { parts -> if (type == MULTI_POLYGON) listOf(ImportedGeometry.Polygons(parts.flatMap { (it as ImportedGeometry.Polygons).polygons })) else parts }
        }
        val xy = g.doubles(1)
        val z = g.doubles(2)
        if (xy.size % 2 != 0) corrupt("xy")
        val n = xy.size / 2
        ctx.meter.vertices(n)
        val points = List(n) { i -> ImportedPoint(xy[2 * i + 1], xy[2 * i], z.getOrNull(i)?.takeIf { it.isFinite() }) }
        if (points.isEmpty()) return emptyList()
        val ends = g.uints(0).map { it.toInt() }.ifEmpty { listOf(n) }
        val parts = ArrayList<List<ImportedPoint>>()
        var start = 0
        for (e in ends) {
            if (e < start || e > n) corrupt("ends")
            parts += points.subList(start, e)
            start = e
        }
        return when (type) {
            POINT, MULTI_POINT -> listOf(ImportedGeometry.Points(points))
            LINE, MULTI_LINE -> listOf(ImportedGeometry.Lines(parts))
            POLYGON -> listOf(ImportedGeometry.Polygons(listOf(parts.map { r -> if (r.size > 1 && r.first() == r.last()) r.dropLast(1) else r })))
            else -> {
                ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, "FlatGeobuf geometry $type")
                emptyList()
            }
        }
    }

    private fun properties(p: ByteBuffer?, columns: List<Column>): List<Pair<String, String?>> {
        val out = columns.map { it.name to null as String? }.toMutableList()
        p ?: return out
        p.order(ByteOrder.LITTLE_ENDIAN)
        while (p.remaining() >= 2) {
            val i = p.short.toInt() and 0xFFFF
            val col = columns.getOrNull(i) ?: corrupt("property column $i")
            fun need(k: Int) { if (p.remaining() < k) corrupt("property ${col.name}") }
            val v: String? = when (col.type) {
                BYTE -> { need(1); p.get().toString() }
                UBYTE -> { need(1); (p.get().toInt() and 0xFF).toString() }
                BOOL -> { need(1); if (p.get().toInt() != 0) "true" else "false" }
                SHORT -> { need(2); p.short.toString() }
                USHORT -> { need(2); (p.short.toInt() and 0xFFFF).toString() }
                INT -> { need(4); p.int.toString() }
                UINT -> { need(4); (p.int.toLong() and 0xFFFFFFFFL).toString() }
                LONG -> { need(8); p.long.toString() }
                ULONG -> { need(8); java.lang.Long.toUnsignedString(p.long) }
                FLOAT -> { need(4); plain(p.float.toDouble()) }
                DOUBLE -> { need(8); plain(p.double) }
                STRING, JSON, DATETIME, BINARY -> {
                    need(4)
                    val len = p.int
                    if (len < 0) corrupt("property length")
                    need(len)
                    val raw = ByteArray(len).also { p.get(it) }
                    if (col.type == BINARY) null.also { ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, col.name) } else String(raw, Charsets.UTF_8)
                }
                else -> corrupt("property type ${col.type}")
            }
            out[i] = col.name to v
        }
        return out
    }

    /** Minimal FlatBuffers access over [buf] between [start] and [end]. */
    private class Fb(val buf: ByteBuffer, val start: Int, val end: Int) {
        fun check(pos: Int, size: Int) { if (pos < start || size < 0 || pos.toLong() + size > end) corrupt("flatbuffer offset") }
        fun i32(pos: Int): Int { check(pos, 4); return buf.getInt(pos) }
        fun root() = Table(this, start + i32(start))

        class Table(val fb: Fb, val pos: Int) {
            private val vt: Int = pos - fb.i32(pos)
            private val vtSize: Int = fb.run { check(vt, 2); buf.getShort(vt).toInt() and 0xFFFF }

            private fun field(i: Int): Int {
                val o = 4 + 2 * i
                if (o + 2 > vtSize) return 0
                fb.check(vt + o, 2)
                val off = fb.buf.getShort(vt + o).toInt() and 0xFFFF
                return if (off == 0) 0 else pos + off
            }

            fun ubyte(i: Int): Int = field(i).let { if (it == 0) 0 else { fb.check(it, 1); fb.buf.get(it).toInt() and 0xFF } }
            fun ushort(i: Int, default: Int): Int = field(i).let { if (it == 0) default else { fb.check(it, 2); fb.buf.getShort(it).toInt() and 0xFFFF } }
            fun int(i: Int): Int = field(i).let { if (it == 0) 0 else fb.i32(it) }
            fun ulong(i: Int): Long = field(i).let { if (it == 0) 0 else { fb.check(it, 8); fb.buf.getLong(it) } }
            private fun indirect(i: Int): Int = field(i).let { if (it == 0) 0 else it + fb.i32(it) }

            /** Vector start and length, or null. */
            private fun vector(i: Int, elementSize: Int): Pair<Int, Int>? {
                val v = indirect(i).takeIf { it != 0 } ?: return null
                val n = fb.i32(v)
                if (n < 0) corrupt("vector length")
                fb.check(v + 4, n.toLong().times(elementSize).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                return v + 4 to n
            }

            fun string(i: Int): String? = vector(i, 1)?.let { (s, n) -> String(fb.buf.array(), fb.buf.arrayOffset() + s, n, Charsets.UTF_8) }
            fun bytes(i: Int): ByteBuffer? = vector(i, 1)?.let { (s, n) -> ByteBuffer.wrap(fb.buf.array(), fb.buf.arrayOffset() + s, n).slice() }
            fun table(i: Int): Table? = indirect(i).takeIf { it != 0 }?.let { Table(fb, it) }
            fun tables(i: Int): List<Table> = vector(i, 4)?.let { (s, n) -> List(n) { k -> (s + 4 * k).let { e -> Table(fb, e + fb.i32(e)) } } }.orEmpty()
            fun doubles(i: Int): DoubleArray = vector(i, 8)?.let { (s, n) -> DoubleArray(n) { k -> fb.buf.getDouble(s + 8 * k) } } ?: DoubleArray(0)
            fun uints(i: Int): LongArray = vector(i, 4)?.let { (s, n) -> LongArray(n) { k -> fb.buf.getInt(s + 4 * k).toLong() and 0xFFFFFFFFL } } ?: LongArray(0)
        }
    }

    companion object {
        private val MAGIC = byteArrayOf(0x66, 0x67, 0x62, 0x03, 0x66, 0x67, 0x62)

        /** "fgb", major version 3, "fgb", any patch byte. */
        fun isFlatGeobuf(head: ByteArray, n: Int) = n >= 8 && (0 until 7).all { head[it] == MAGIC[it] }

        private fun u32(buf: ByteBuffer, pos: Int): Int {
            if (pos + 4 > buf.limit()) corrupt("truncated")
            return buf.getInt(pos).toLong().and(0xFFFFFFFFL).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }

        /** Bytes of the packed Hilbert R-tree: 40 per node over all levels. */
        internal fun indexSize(count: Long, nodeSize: Int): Int {
            val size = nodeSize.coerceAtLeast(2)
            var n = count
            var nodes = n
            while (n > 1) {
                n = (n + size - 1) / size
                nodes += n
            }
            val bytes = nodes * 40
            if (bytes > Int.MAX_VALUE) corrupt("index size")
            return bytes.toInt()
        }

        private const val POINT = 1
        private const val LINE = 2
        private const val POLYGON = 3
        private const val MULTI_POINT = 4
        private const val MULTI_LINE = 5
        private const val MULTI_POLYGON = 6
        private const val COLLECTION = 7

        private const val BYTE = 0
        private const val UBYTE = 1
        private const val BOOL = 2
        private const val SHORT = 3
        private const val USHORT = 4
        private const val INT = 5
        private const val UINT = 6
        private const val LONG = 7
        private const val ULONG = 8
        private const val FLOAT = 9
        private const val DOUBLE = 10
        private const val STRING = 11
        private const val JSON = 12
        private const val DATETIME = 13
        private const val BINARY = 14
        private val NUMERIC = setOf(BYTE, UBYTE, SHORT, USHORT, INT, UINT, LONG, ULONG, FLOAT, DOUBLE)
    }
}
