package app.map123.core.geo

import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.floor

/**
 * A grid of geoid undulations (K-03): `.gtx` (NOAA VDatum, as PROJ uses) or `.pgm` (GeographicLib). Values are read
 * from the file as they are needed, a few hundred kilobytes are kept. Thread-safe. Close it when done.
 */
class GeoidGrid private constructor(val name: String, private val grid: Grid, private val source: Source) : Closeable {
    /** Undulation in metres, bilinear between grid points (N, so that orthometric = ellipsoidal − N); null outside the grid, without data or when the file cannot be read. */
    fun undulation(lat: Double, lon: Double): Double? {
        if (!lat.isFinite() || !lon.isFinite() || abs(lat) > 90) return null
        val row = grid.index((lat - grid.lat0) / grid.dLat, grid.rows - 1) ?: return null
        var turn = (lon - grid.lon0) % 360
        if (turn < 0) turn += 360
        val col = if (grid.wraps) {
            turn / grid.dLon
        } else {
            // A hair west of the first column comes out as almost 360.
            grid.index(turn / grid.dLon, grid.cols - 1) ?: grid.index((turn - 360) / grid.dLon, grid.cols - 1) ?: return null
        }
        val r0 = floor(row).toInt().coerceAtMost(grid.rows - 1)
        val c0 = floor(col).toInt()
        var sum = 0.0
        try {
            for (i in 0..1) for (j in 0..1) {
                val weight = (if (i == 0) 1 - (row - r0) else row - r0) * (if (j == 0) 1 - (col - c0) else col - c0)
                if (weight != 0.0) sum += weight * (value(r0 + i, (c0 + j) % grid.cols) ?: return null)
            }
        } catch (_: IOException) {
            return null
        }
        return sum
    }

    private fun value(row: Int, col: Int): Double? {
        val bytes = if (grid.float) 4 else 2
        val raw = source.read(grid.start + bytes * (row.toLong() * grid.cols + col), bytes)
        if (!grid.float) return grid.offset + grid.scale * (raw and 0xFFFF)
        val v = Float.fromBits(raw)
        return if (!v.isFinite() || abs(v - GTX_NODATA) < 1e-4f) null else v.toDouble()
    }

    internal val cachedBytes: Int get() = source.cachedBytes

    override fun close() = source.close()

    /** [lat0], [lon0]: the first value; [dLat] is negative when rows run south. */
    private class Grid(
        val lat0: Double, val lon0: Double, val dLat: Double, val dLon: Double, val rows: Int, val cols: Int,
        val start: Long, val float: Boolean, val offset: Double = 0.0, val scale: Double = 1.0,
    ) {
        val wraps = abs(cols * dLon - 360) < 1e-6

        /** [v] when it is within 0..[last], allowing for rounding. */
        fun index(v: Double, last: Int): Double? = if (v >= -EPS && v <= last + EPS) v.coerceIn(0.0, last.toDouble()) else null
    }

    private interface Source : Closeable {
        /** [bytes] (2 or 4) big-endian bytes at [pos]. */
        fun read(pos: Long, bytes: Int): Int
        val cachedBytes: Int
    }

    private class Memory(private val data: ByteArray) : Source {
        override fun read(pos: Long, bytes: Int): Int {
            var v = 0
            for (i in 0 until bytes) v = (v shl 8) or (data[(pos + i).toInt()].toInt() and 0xFF)
            return v
        }

        override val cachedBytes get() = data.size
        override fun close() = Unit
    }

    /** Keeps the last [MAX_BLOCKS] blocks used. */
    private class Blocks(private val file: RandomAccessFile) : Source {
        private val length = file.length()
        private var closed = false
        private val blocks = object : LinkedHashMap<Long, ByteArray>(MAX_BLOCKS, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?) = size > MAX_BLOCKS
        }

        @Synchronized override fun read(pos: Long, bytes: Int): Int {
            if (closed) throw IOException("closed")
            var v = 0
            for (i in 0 until bytes) {
                val at = pos + i
                val block = blocks[at / BLOCK] ?: load(at / BLOCK)
                val o = (at % BLOCK).toInt()
                if (o >= block.size) throw EOFException()
                v = (v shl 8) or (block[o].toInt() and 0xFF)
            }
            return v
        }

        private fun load(n: Long): ByteArray {
            val start = n * BLOCK
            val data = ByteArray(minOf(BLOCK.toLong(), length - start).coerceAtLeast(0).toInt())
            file.seek(start)
            file.readFully(data)
            blocks[n] = data
            return data
        }

        override val cachedBytes: Int @Synchronized get() = blocks.values.sumOf { it.size }

        @Synchronized override fun close() {
            closed = true
            blocks.clear()
            file.close()
        }
    }

    companion object {
        private const val GTX_NODATA = -88.8888f
        private const val GTX_HEADER = 40
        private const val EPS = 1e-9
        private const val BLOCK = 8192
        private const val MAX_BLOCKS = 64
        private const val MAX_PGM_HEADER = 16 * 1024
        private const val EGM96 = "egm96-15.pgm"

        /** The format is told by the content. Anything that is not a complete grid of either kind gives an [IOException]. */
        fun read(file: File): GeoidGrid {
            if (!file.isFile) throw FileNotFoundException("no such file: ${file.name}")
            val raf = RandomAccessFile(file, "r")
            try {
                val head = ByteArray(minOf(raf.length(), MAX_PGM_HEADER.toLong()).toInt())
                raf.readFully(head)
                return if (head.size >= 2 && head[0] == 'P'.code.toByte() && head[1].toInt().toChar().isDigit()) {
                    val (description, grid) = pgm(head, raf.length())
                    GeoidGrid(description ?: file.nameWithoutExtension, grid, Blocks(raf))
                } else {
                    GeoidGrid(file.nameWithoutExtension, gtx(head, raf.length()), Blocks(raf))
                }
            } catch (e: Throwable) {
                raf.close()
                throw e
            }
        }

        /** The grid that comes with the app: EGM96, 15' (2 MB, held in memory). */
        fun egm96(): GeoidGrid {
            val data = GeoidGrid::class.java.getResourceAsStream(EGM96)?.use { it.readBytes() } ?: throw FileNotFoundException(EGM96)
            val (description, grid) = pgm(data.copyOf(minOf(data.size, MAX_PGM_HEADER)), data.size.toLong())
            return GeoidGrid(description ?: EGM96, grid, Memory(data))
        }

        private fun bad(what: String): Nothing = throw IOException("geoid grid: $what")

        private fun gtx(head: ByteArray, length: Long): Grid {
            if (head.size < GTX_HEADER) bad("too short")
            val b = ByteBuffer.wrap(head)
            val lat0 = b.double
            val lon0 = b.double
            val dLat = b.double
            val dLon = b.double
            val rows = b.int
            val cols = b.int
            fun ok(v: Double, range: ClosedFloatingPointRange<Double>) = v in range // false for NaN
            if (!ok(lat0, -90.0 - EPS..90.0) || !ok(lon0, -360.0..360.0) || !ok(dLat, 1e-6..90.0) || !ok(dLon, 1e-6..180.0)) bad("header")
            if (rows < 2 || cols < 2) bad("$rows x $cols")
            if (lat0 + (rows - 1) * dLat > 90 + 1e-6 || (cols - 1) * dLon > 360 + 1e-6) bad("larger than the earth")
            if (length != GTX_HEADER + 4L * rows * cols) bad("$length bytes for $rows x $cols")
            return Grid(lat0, lon0, dLat, dLon, rows, cols, GTX_HEADER.toLong(), float = true)
        }

        /** The description and the grid. */
        private fun pgm(head: ByteArray, length: Long): Pair<String?, Grid> {
            var pos = 0
            fun line(): String {
                val end = (pos until head.size).firstOrNull { head[it] == '\n'.code.toByte() } ?: bad("header")
                return String(head, pos, end - pos, Charsets.ISO_8859_1).trim().also { pos = end + 1 }
            }
            if (line() != "P5") bad("not a binary PGM")
            val info = HashMap<String, String>()
            val numbers = ArrayList<Int>()
            while (numbers.size < 3) {
                val l = line()
                if (l.startsWith("#")) {
                    val (key, value) = (l.drop(1).trim() + " ").split(' ', limit = 2)
                    info.putIfAbsent(key, value.trim())
                } else {
                    l.split(Regex("\\s+")).filter { it.isNotEmpty() }.forEach { numbers += it.toIntOrNull() ?: bad("size") }
                }
            }
            val (cols, rows, max) = numbers
            val offset = info["Offset"]?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: bad("no offset")
            val scale = info["Scale"]?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: bad("no scale")
            if (info["Origin"] != "90N 0E") bad("origin")
            if (numbers.size != 3 || max != 65535 || cols < 2 || rows < 3 || cols % 2 != 0 || rows % 2 == 0) bad("$cols x $rows, $max")
            if (length != pos + 2L * cols * rows) bad("$length bytes for $cols x $rows")
            return info["Description"]?.takeIf { it.isNotEmpty() } to
                Grid(90.0, 0.0, -180.0 / (rows - 1), 360.0 / cols, rows, cols, pos.toLong(), float = false, offset = offset, scale = scale)
        }
    }
}
