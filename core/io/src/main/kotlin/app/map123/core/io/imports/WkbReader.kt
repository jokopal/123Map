package app.map123.core.io.imports

import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** GeoPackage geometry blobs: OGC and ISO WKB, EWKB flags, 2D/Z/M. Curves are not read. */
internal class WkbReader(private val ctx: ImportContext) {
    private class UnsupportedType(val type: Int) : Exception()

    /** Empty for an empty or unsupported geometry; x is in lon and y in lat. */
    fun readGpkg(blob: ByteArray): List<ImportedGeometry> {
        if (blob.size < 8 || blob[0] != 'G'.code.toByte() || blob[1] != 'P'.code.toByte()) corrupt("geometry header")
        val flags = blob[3].toInt()
        val envelope = when ((flags shr 1) and 7) {
            0 -> 0
            1 -> 32
            2, 3 -> 48
            4 -> 64
            else -> corrupt("geometry envelope")
        }
        if (flags and 0x20 != 0) { // extended geometry type
            ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, "extended geometry")
            return emptyList()
        }
        if (flags and 0x10 != 0) return emptyList()
        if (blob.size < 8 + envelope) corrupt("geometry header")
        val out = ArrayList<ImportedGeometry>()
        try {
            read(ByteBuffer.wrap(blob, 8 + envelope, blob.size - 8 - envelope), 0, out)
        } catch (e: BufferUnderflowException) {
            corrupt("geometry ends early", e)
        } catch (e: UnsupportedType) {
            ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, "WKB ${e.type}")
            return emptyList()
        }
        return out
    }

    private fun read(b: ByteBuffer, depth: Int, out: MutableList<ImportedGeometry>) {
        if (depth > MAX_DEPTH) corrupt("geometry nesting")
        b.order(if (b.get().toInt() == 0) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN)
        val raw = b.getInt()
        val base = raw and 0x0FFFFFFF
        val iso = base / 1000
        if (iso > 3) throw UnsupportedType(raw)
        val hasZ = raw and 0x80000000.toInt() != 0 || iso == 1 || iso == 3
        val hasM = raw and 0x40000000 != 0 || iso >= 2
        if (raw and 0x20000000 != 0) b.getInt() // SRID
        when (val type = base % 1000) {
            1 -> point(b, hasZ, hasM).let { if (!it.lon.isNaN() || !it.lat.isNaN()) out += ImportedGeometry.Points(listOf(it)) }
            2 -> line(b, hasZ, hasM).let { if (it.isNotEmpty()) out += ImportedGeometry.Lines(listOf(it)) }
            3 -> rings(b, hasZ, hasM).let { if (it.isNotEmpty() && it[0].isNotEmpty()) out += ImportedGeometry.Polygons(listOf(it)) }
            4, 5, 6, 7 -> {
                val n = count(b, 5)
                val parts = ArrayList<ImportedGeometry>()
                repeat(n) { read(b, depth + 1, parts) }
                if (parts.isEmpty()) return
                when (type) {
                    4 -> out += ImportedGeometry.Points(parts.filterIsInstance<ImportedGeometry.Points>().flatMap { it.points })
                    5 -> out += ImportedGeometry.Lines(parts.filterIsInstance<ImportedGeometry.Lines>().flatMap { it.lines })
                    6 -> out += ImportedGeometry.Polygons(parts.filterIsInstance<ImportedGeometry.Polygons>().flatMap { it.polygons })
                    else -> out += parts
                }
            }
            else -> throw UnsupportedType(type)
        }
    }

    /** A count that cannot fit in what is left is refused before anything is allocated. */
    private fun count(b: ByteBuffer, minBytes: Int): Int {
        val n = b.getInt()
        if (n < 0 || n.toLong() * minBytes > b.remaining()) corrupt("geometry count")
        return n
    }

    private fun size(hasZ: Boolean, hasM: Boolean) = 16 + (if (hasZ) 8 else 0) + if (hasM) 8 else 0

    private fun point(b: ByteBuffer, hasZ: Boolean, hasM: Boolean): ImportedPoint {
        ctx.meter.vertices(1)
        return coordinate(b, hasZ, hasM)
    }

    private fun coordinate(b: ByteBuffer, hasZ: Boolean, hasM: Boolean): ImportedPoint {
        val x = b.getDouble()
        val y = b.getDouble()
        val z = if (hasZ) b.getDouble().takeIf { it.isFinite() } else null
        if (hasM) b.getDouble()
        return ImportedPoint(y, x, z)
    }

    private fun line(b: ByteBuffer, hasZ: Boolean, hasM: Boolean): List<ImportedPoint> {
        val n = count(b, size(hasZ, hasM))
        ctx.meter.vertices(n)
        return List(n) { coordinate(b, hasZ, hasM) }
    }

    private fun rings(b: ByteBuffer, hasZ: Boolean, hasM: Boolean): List<List<ImportedPoint>> = List(count(b, 4)) { line(b, hasZ, hasM) }

    private companion object {
        const val MAX_DEPTH = 8
    }
}
