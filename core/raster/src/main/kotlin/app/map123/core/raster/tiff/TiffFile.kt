package app.map123.core.raster.tiff

import app.map123.core.raster.RasterError
import app.map123.core.raster.RasterException
import app.map123.core.raster.corrupt
import java.io.Closeable
import java.io.File

/** One IFD entry; values are read on demand from [pos]. */
internal class TiffTag(private val src: ByteSource, val type: Int, val count: Long, private val pos: Long) {
    private val size = sizeOf(type)

    fun long(i: Long = 0): Long {
        if (i < 0 || i >= count) corrupt("tag value $i of $count")
        val p = pos + i * size
        return when (type) {
            1, 2, 7 -> src.u8(p).toLong()
            6 -> src.u8(p).toByte().toLong()
            3 -> src.u16(p).toLong()
            8 -> src.u16(p).toShort().toLong()
            4, 13 -> src.u32(p)
            9 -> src.u32(p).toInt().toLong()
            16, 17, 18 -> src.u64(p).also { if (type != 17 && it < 0) corrupt("tag value out of range") }
            else -> corrupt("integer tag has type $type")
        }
    }

    fun int(i: Long = 0): Int = long(i).let { if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else corrupt("tag value $it out of range") }

    fun double(i: Long): Double = when (type) {
        12 -> Double.fromBits(src.u64(checked(i)))
        11 -> Float.fromBits(src.u32(checked(i)).toInt()).toDouble()
        5 -> src.u32(checked(i)).toDouble() / src.u32(checked(i) + 4)
        else -> long(i).toDouble()
    }

    private fun checked(i: Long): Long = if (i in 0 until count) pos + i * size else corrupt("tag value $i of $count")

    fun doubles(): DoubleArray = DoubleArray(small()) { double(it.toLong()) }
    fun ints(): IntArray = IntArray(small()) { int(it.toLong()) }
    fun bytes(): ByteArray = src.bytes(pos, Math.multiplyExact(small(), size))
    fun ascii(): String = String(bytes(), Charsets.UTF_8).substringBefore('\u0000')

    /** For tags read whole (GeoKeys, palette, JPEG tables): none is legitimately longer. */
    private fun small(): Int = if (count <= MAX_VALUES) count.toInt() else corrupt("tag with $count values")

    companion object {
        private const val MAX_VALUES = 1 shl 18

        /** 0 = unknown type. */
        fun sizeOf(type: Int) = when (type) {
            1, 2, 6, 7 -> 1
            3, 8 -> 2
            4, 9, 11, 13 -> 4
            5, 10, 12, 16, 17, 18 -> 8
            else -> 0
        }
    }
}

internal class Ifd(val tags: Map<Int, TiffTag>) {
    operator fun get(id: Int): TiffTag? = tags[id]
    fun int(id: Int, default: Int): Int = tags[id]?.takeIf { it.count > 0 }?.int() ?: default
    fun required(id: Int, name: String): Int = tags[id]?.takeIf { it.count > 0 }?.int() ?: corrupt("no $name tag")
}

/** Classic TIFF or BigTIFF: header and IFD chain. */
internal class TiffFile private constructor(val src: ByteSource, val ifds: List<Ifd>) : Closeable {
    override fun close() = src.close()

    companion object {
        private const val MAX_IFDS = 4096
        private const val MAX_TAGS = 4096L

        fun isTiff(head: ByteArray): Boolean {
            if (head.size < 4) return false
            val le = head[0] == 'I'.code.toByte() && head[1] == 'I'.code.toByte()
            val be = head[0] == 'M'.code.toByte() && head[1] == 'M'.code.toByte()
            val lo = head[if (le) 2 else 3].toInt()
            return (le || be) && head[if (le) 3 else 2].toInt() == 0 && (lo == 42 || lo == 43)
        }

        fun open(file: File): TiffFile {
            val src = ByteSource(file)
            try {
                if (src.length < 8 || !isTiff(src.bytes(0, 4))) throw RasterException(RasterError.UNKNOWN_FORMAT, "not a TIFF file")
                return TiffFile(src, readChain(src))
            } catch (e: Throwable) {
                src.close()
                throw e
            }
        }

        private fun readChain(src: ByteSource): List<Ifd> {
            src.bigEndian = src.u8(0) == 'M'.code
            val big = src.u16(2) == 43
            if (big && (src.u16(4) != 8 || src.u16(6) != 0)) corrupt("BigTIFF offset size ${src.u16(4)}")
            var pos = if (big) src.u64(8) else src.u32(4)
            val out = ArrayList<Ifd>()
            val seen = HashSet<Long>()
            while (pos != 0L) {
                if (!seen.add(pos)) corrupt("IFD chain loops at $pos")
                if (out.size >= MAX_IFDS) corrupt("more than $MAX_IFDS images")
                if (pos < 0 || pos >= src.length) {
                    if (out.isEmpty()) corrupt("IFD at $pos is outside the file")
                    break // a truncated chain still has its first images
                }
                val n = if (big) src.u64(pos) else src.u16(pos).toLong()
                if (n !in 1..MAX_TAGS) corrupt("IFD with $n tags")
                val entry = if (big) 20 else 12
                val first = pos + if (big) 8 else 2
                val tags = HashMap<Int, TiffTag>()
                for (i in 0 until n) {
                    val p = first + i * entry
                    val type = src.u16(p + 2)
                    val size = TiffTag.sizeOf(type)
                    if (size == 0) continue
                    val count = if (big) src.u64(p + 4) else src.u32(p + 4)
                    if (count < 0 || count > src.length / size) corrupt("tag ${src.u16(p)} with $count values in a file of ${src.length} bytes")
                    val inline = if (big) 8 else 4
                    val at = p + if (big) 12 else 8
                    val value = if (count * size <= inline) at else if (big) src.u64(at) else src.u32(at)
                    if (value < 0 || value > src.length - count * size) corrupt("tag ${src.u16(p)} points outside the file")
                    tags[src.u16(p)] = TiffTag(src, type, count, value)
                }
                out += Ifd(tags)
                val next = first + n * entry
                pos = if (next + (if (big) 8 else 4) > src.length) 0 else if (big) src.u64(next) else src.u32(next)
            }
            if (out.isEmpty()) corrupt("no image")
            return out
        }
    }
}
