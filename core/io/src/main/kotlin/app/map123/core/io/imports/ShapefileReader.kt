package app.map123.core.io.imports

import app.map123.core.model.GeometryType
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ESRI Shapefile (1998 technical description): a .shp with its .dbf, .prj and .cpg next to it, or a zip holding one
 * or more. Records are read in file order, so the .shx is not needed. MultiPatch shapes are not read.
 */
internal class ShapefileReader(private val ctx: ImportContext) {
    fun readZip(file: File): List<RawLayer> = ZipArchive(file, ctx.limits).use { zip ->
        val shapes = zip.entries.filter { it.extension == "shp" }
        if (shapes.size > ctx.limits.maxLayers) tooLarge("layers")
        shapes.map { shp ->
            val base = shp.path.dropLast(4)
            fun sidecar(ext: String) = zip.entries.firstOrNull { it.path.equals("$base.$ext", ignoreCase = true) }
            TempDir().use { tmp ->
                fun extract(e: ZipArchive.Entry?) = e?.let { x -> tmp.file("bin").also { zip.extract(x, it) } }
                read(extract(shp)!!, extract(sidecar("dbf")), extract(sidecar("prj")), extract(sidecar("cpg")), base.substringAfterLast('/'))
            }
        }
    }

    /** Sidecars are looked up next to [file], under its own name and under [baseName], ignoring case. */
    fun readLoose(file: File, baseName: String): List<RawLayer> {
        val siblings = file.absoluteFile.parentFile?.listFiles().orEmpty().filter { it.isFile }
        fun sidecar(ext: String) = listOf(file.name.substringBeforeLast('.'), baseName)
            .firstNotNullOfOrNull { base -> siblings.firstOrNull { it.name.equals("$base.$ext", ignoreCase = true) } }
        return listOf(read(file, sidecar("dbf"), sidecar("prj"), sidecar("cpg"), baseName))
    }

    private fun read(shp: File, dbf: File?, prj: File?, cpg: File?, name: String): RawLayer {
        if (dbf != null && dbf.length() > ctx.limits.maxBytes) tooLarge("bytes")
        val crs = prj?.let { CrsWkt.parse(TextFiles.head(it)) }
        val features = ArrayList<RawFeature>()
        val table = dbf?.let { DbfReader(it, cpg?.let { c -> TextFiles.head(c, 100) }, ctx) }
        table.use {
            ShpFile(shp, ctx).use { shapes ->
                while (true) {
                    val shape = shapes.next()
                    val row = table?.next()
                    if (shape == null && row == null) break
                    if (row != null && row.deleted) continue
                    features += rawFeature(ctx, row?.values.orEmpty(), listOfNotNull(shape?.geometry))
                }
                return RawLayer(name, crs, features, table?.importedFields, shapes.kind)
            }
        }
    }
}

private class ShpFile(file: File, private val ctx: ImportContext) : Closeable {
    class Shape(val geometry: ImportedGeometry?)

    private val input = DataInputStream(BufferedInputStream(file.inputStream(), 64 * 1024))
    private var remaining: Long
    val kind: GeometryType

    init {
        try {
            if (file.length() < HEADER) corrupt("shp header")
            val head = ByteArray(HEADER)
            input.readFully(head)
            val b = ByteBuffer.wrap(head)
            if (b.getInt(0) != 9994) corrupt("shp header")
            val stated = 2 * (b.getInt(24).toLong() and 0xFFFFFFFFL)
            if (stated > file.length()) corrupt("shp is shorter than its header says")
            remaining = (if (stated >= HEADER) stated else file.length()) - HEADER
            val type = b.order(ByteOrder.LITTLE_ENDIAN).getInt(32)
            kind = kind(type) ?: if (type == NULL) GeometryType.POINT else corrupt("shape type $type")
        } catch (t: Throwable) {
            input.close()
            throw t
        }
    }

    private fun kind(type: Int) = when (type) {
        1, 11, 21, 8, 18, 28 -> GeometryType.POINT
        3, 13, 23 -> GeometryType.LINE
        5, 15, 25, MULTIPATCH -> GeometryType.POLYGON
        else -> null
    }

    /** Null at the end. */
    fun next(): Shape? {
        if (remaining < 8) return null
        val content = try {
            input.readInt() // record number
            val length = 2L * input.readInt()
            remaining -= 8
            if (length < 4 || length > remaining) corrupt("shp record length")
            remaining -= length
            ByteArray(length.toInt()).also { input.readFully(it) }
        } catch (e: EOFException) {
            corrupt("shp ends early", e)
        }
        return Shape(shape(ByteBuffer.wrap(content).order(ByteOrder.LITTLE_ENDIAN)))
    }

    private fun shape(b: ByteBuffer): ImportedGeometry? {
        val type = b.getInt(0)
        return when (type) {
            NULL -> null
            1, 11, 21 -> point(b, hasZ = type == 11)
            8, 18, 28 -> multipoint(b, hasZ = type == 18)
            3, 13, 23 -> ImportedGeometry.Lines(parts(b, hasZ = type == 13))
            5, 15, 25 -> ImportedGeometry.Polygons(Rings.polygons(parts(b, hasZ = type == 15)))
            MULTIPATCH -> {
                ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, "MultiPatch")
                null
            }
            else -> corrupt("shape type $type")
        }
    }

    private fun point(b: ByteBuffer, hasZ: Boolean): ImportedGeometry {
        if (b.capacity() < if (hasZ) 28 else 20) corrupt("shp point")
        ctx.meter.vertices(1)
        return ImportedGeometry.Points(listOf(ImportedPoint(b.getDouble(12), b.getDouble(4), if (hasZ) height(b.getDouble(20)) else null)))
    }

    private fun multipoint(b: ByteBuffer, hasZ: Boolean): ImportedGeometry? {
        if (b.capacity() < 40) corrupt("shp multipoint")
        val n = b.getInt(36)
        check(b, n, 40, hasZ)
        val points = points(b, 40, n, hasZ)
        return if (points.isEmpty()) null else ImportedGeometry.Points(points)
    }

    private fun parts(b: ByteBuffer, hasZ: Boolean): List<List<ImportedPoint>> {
        if (b.capacity() < 44) corrupt("shp parts")
        val parts = b.getInt(36)
        val n = b.getInt(40)
        if (parts < 0 || parts.toLong() * 4 + 44 > b.capacity()) corrupt("shp parts")
        val start = 44 + 4 * parts
        check(b, n, start, hasZ)
        val all = points(b, start, n, hasZ)
        val out = ArrayList<List<ImportedPoint>>(parts)
        for (i in 0 until parts) {
            val from = b.getInt(44 + 4 * i)
            val to = if (i + 1 < parts) b.getInt(44 + 4 * (i + 1)) else n
            if (from < 0 || to < from || to > n) corrupt("shp part index")
            if (to > from) out += all.subList(from, to).toList()
        }
        return out
    }

    private fun check(b: ByteBuffer, n: Int, start: Int, hasZ: Boolean) {
        val need = start + 16L * n + if (hasZ) 16 + 8L * n else 0
        if (n < 0 || need > b.capacity()) corrupt("shp point count")
        ctx.meter.vertices(n)
    }

    private fun points(b: ByteBuffer, start: Int, n: Int, hasZ: Boolean): List<ImportedPoint> {
        val z = start + 16 * n + 16
        return List(n) { i ->
            ImportedPoint(b.getDouble(start + 16 * i + 8), b.getDouble(start + 16 * i), if (hasZ) height(b.getDouble(z + 8 * i)) else null)
        }
    }

    /** Values below -1e38 mean "no data". */
    private fun height(z: Double) = z.takeIf { it.isFinite() && it > -1e38 }

    override fun close() = input.close()

    private companion object {
        const val HEADER = 100
        const val NULL = 0
        const val MULTIPATCH = 31
    }
}

/** Groups shapefile rings: clockwise rings are outer, the others are holes of the outer ring around them. */
internal object Rings {
    /** Edge and box tests per shape before ring grouping stops being exact. */
    private const val MAX_WORK = 400_000_000L

    private class Outer(val ring: List<ImportedPoint>) {
        val minX = ring.minOf { it.lon }
        val maxX = ring.maxOf { it.lon }
        val minY = ring.minOf { it.lat }
        val maxY = ring.maxOf { it.lat }
        val size = -signedArea(ring)
        val holes = ArrayList<List<ImportedPoint>>()

        fun boxHolds(p: ImportedPoint) = p.lon in minX..maxX && p.lat in minY..maxY
    }

    fun polygons(rings: List<List<ImportedPoint>>): List<List<List<ImportedPoint>>> {
        if (rings.size <= 1) return rings.map { listOf(it) }
        val (outerRings, holes) = rings.partition { signedArea(it) <= 0 }
        // Some programs write every ring the wrong way round: then they are all outer rings.
        if (outerRings.isEmpty()) return rings.map { listOf(it) }
        val outers = outerRings.map { Outer(it) }
        val lone = ArrayList<List<ImportedPoint>>()
        var work = 0L
        for (h in holes) {
            var best: Outer? = null
            var byBox: Outer? = null
            for (o in outers) {
                if (++work > MAX_WORK) break
                if (!o.boxHolds(h[0])) continue
                // The smallest ring around a hole is its own (islands in lakes).
                if (byBox == null || o.size < byBox.size) byBox = o
                if (best != null && o.size >= best.size) continue
                work += 5L * o.ring.size
                if (outers.size == 1 || (work <= MAX_WORK && holds(o.ring, h))) best = o
            }
            // Past the work limit the box decides. Otherwise a "hole" in no ring is an outer ring written the wrong way round.
            val owner = best ?: if (work > MAX_WORK) byBox ?: outers.last() else null
            if (owner != null) owner.holes += h else lone += h
        }
        return outers.map { o -> listOf(o.ring) + o.holes } + lone.map { listOf(it) }
    }

    /** A hole may touch its outer ring, so several of its vertices vote. */
    private fun holds(ring: List<ImportedPoint>, hole: List<ImportedPoint>): Boolean {
        val step = maxOf(1, hole.size / 5)
        var inside = 0
        var n = 0
        for (i in hole.indices step step) {
            n++
            if (inside(ring, hole[i])) inside++
        }
        return inside * 2 >= n
    }

    private fun inside(ring: List<ImportedPoint>, p: ImportedPoint): Boolean {
        var result = false
        var j = ring.size - 1
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[j]
            if ((a.lat > p.lat) != (b.lat > p.lat) && p.lon < (b.lon - a.lon) * (p.lat - a.lat) / (b.lat - a.lat) + a.lon) result = !result
            j = i
        }
        return result
    }

    /** Positive when counterclockwise. Relative to the first point, so large coordinates keep their precision. */
    fun signedArea(ring: List<ImportedPoint>): Double {
        val x0 = ring[0].lon
        val y0 = ring[0].lat
        var s = 0.0
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            s += (a.lon - x0) * (b.lat - y0) - (b.lon - x0) * (a.lat - y0)
        }
        return s / 2
    }
}
