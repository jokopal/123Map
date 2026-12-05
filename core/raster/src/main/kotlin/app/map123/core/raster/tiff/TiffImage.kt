package app.map123.core.raster.tiff

import app.map123.core.raster.BlockCache
import app.map123.core.raster.Memory
import app.map123.core.raster.RasterError
import app.map123.core.raster.RasterException
import app.map123.core.raster.corrupt
import app.map123.core.raster.unsupported

/** Layout and block access of one IFD. Blocks are cached decoded but not yet coloured (smaller than ARGB). */
internal class TiffImage(private val src: ByteSource, ifd: Ifd, private val id: Int, private val cache: BlockCache<ByteArray>) {
    val width = dimension(ifd, 256, "ImageWidth")
    val height = dimension(ifd, 257, "ImageLength")
    val spp = ifd.int(277, 1)
    val bits = ifd.int(258, 1)
    /** 1 unsigned, 2 signed, 3 float. */
    val format = ifd.int(339, 1).let { if (it == 4) 1 else it }
    val photometric = ifd.int(262, 1)
    val extras: IntArray = ifd[338]?.ints() ?: IntArray(0)
    val palette: IntArray? = ifd[320]?.ints()
    private val compression = ifd.int(259, 1)
    private val predictor = ifd.int(317, 1)
    private val planar = ifd.int(284, 1) == 2 && spp > 1
    private val tiled = 324 in ifd.tags || 322 in ifd.tags
    private val fillOrder = ifd.int(266, 1)
    private val jpegTables = ifd[347]?.bytes()
    private val offsets = ifd[if (tiled) 324 else 273] ?: corrupt("no block offsets")
    private val counts = ifd[if (tiled) 325 else 279]

    /** True when multi-byte samples of a decoded block are big-endian. */
    val samplesBigEndian: Boolean get() = predictor == 3 || src.bigEndian
    /** Samples per pixel inside one block. */
    val stride = if (planar) 1 else spp
    val planes = if (planar) spp else 1

    private val blockW: Int
    /** Rows of a stored block. */
    private val storedH: Int
    /** Rows of a read block: long uncompressed strips are read in slices. */
    private val sliceH: Int
    private val across: Int
    private val down: Int
    private val rowBytes: Int

    init {
        if (spp !in 1..64) corrupt("$spp samples per pixel")
        ifd[258]?.let { if (it.count > 1 && (0 until minOf(it.count, spp.toLong())).any { i -> it.int(i) != bits }) unsupported("bands of different depth") }
        TiffCodecs.requireSupported(compression)
        when (photometric) {
            0, 1, 2, 3, 4 -> Unit
            5 -> unsupported("CMYK colours")
            6 -> if (compression != TiffCodecs.JPEG || planar || spp != 3) unsupported("YCbCr colours without JPEG")
            8, 9, 10 -> unsupported("CIELab colours")
            else -> unsupported("photometric interpretation $photometric")
        }
        when {
            format == 3 && bits != 32 && bits != 64 -> unsupported("$bits-bit float samples")
            format !in 1..3 -> unsupported("sample format $format")
            bits !in setOf(8, 16, 32, 64) && !(bits in setOf(1, 2, 4) && spp == 1 && format == 1) -> unsupported("$bits-bit samples")
        }
        when (predictor) {
            1 -> Unit
            2 -> if (bits < 8) unsupported("predictor 2 with $bits-bit samples")
            3 -> if (format != 3) unsupported("predictor 3 without float samples")
            else -> unsupported("predictor $predictor")
        }
        if (bits < 8 && fillOrder != 1 && fillOrder != 2) corrupt("FillOrder $fillOrder")
        if (compression == TiffCodecs.JPEG) {
            if (bits != 8 || format != 1) unsupported("$bits-bit JPEG")
            if (!planar && spp != 1 && spp != 3) unsupported("JPEG with $spp bands")
            if (predictor != 1) unsupported("JPEG with predictor $predictor")
        }
        if (tiled) {
            blockW = dimension(ifd, 322, "TileWidth")
            storedH = dimension(ifd, 323, "TileLength")
        } else {
            blockW = width
            storedH = (ifd[278]?.takeIf { it.count > 0 }?.long() ?: height.toLong()).coerceIn(0, height.toLong()).toInt()
            if (storedH == 0) corrupt("RowsPerStrip 0")
        }
        sliceH = if (!tiled && compression == TiffCodecs.NONE) minOf(storedH, SLICE) else storedH
        val row = (blockW.toLong() * stride * bits + 7) / 8
        if (row * sliceH > Memory.maxBlockBytes) {
            throw RasterException(RasterError.TOO_LARGE, "${if (tiled) "tiles" else "strips"} of ${row * sliceH shr 20} MB (limit ${Memory.maxBlockBytes shr 20} MB); save the image tiled")
        }
        rowBytes = row.toInt()
        across = ceilDiv(width, blockW)
        down = ceilDiv(height, storedH)
        if (offsets.count < across.toLong() * down * planes) corrupt("${offsets.count} block offsets, ${across.toLong() * down * planes} blocks")
    }

    /** A decoded block: [data] has rows of [rowBytes] from pixel ([x], [y]); it covers [w] x [h] pixels of the image. */
    class Block(val x: Int, val y: Int, val w: Int, val h: Int, val rowBytes: Int, val data: Array<ByteArray?>)

    /** Calls [use] for every block that touches the window. With planar layout, data has one array per band in [bands], else one. */
    inline fun blocks(x: Int, y: Int, w: Int, h: Int, bands: IntArray, use: (Block) -> Unit) {
        var by = y
        while (by < y + h) {
            var b: Block? = null
            var bx = x
            while (bx < x + w) {
                b = blockAt(bx, by, bands)
                use(b)
                bx = b.x + b.w
            }
            by = b!!.y + b.h
        }
    }

    fun blockAt(px: Int, py: Int, bands: IntArray): Block {
        val col = px / blockW
        val row = py / storedH
        val slice = (py % storedH) / sliceH
        val y0 = row * storedH + slice * sliceH
        val h = minOf(sliceH, storedH - slice * sliceH, height - y0)
        val data = Array(if (planar) bands.size else 1) { i ->
            val index = row.toLong() * across + col + if (planar) bands[i].toLong() * across * down else 0L
            // 12 bits of image, 32 of block, 20 of slice: above what the size limits allow.
            cache.get((id.toLong() shl 52) or (index shl 20) or slice.toLong()) { load(index, row, slice, h) }
        }
        return Block(col * blockW, y0, minOf(blockW, width - col * blockW), h, rowBytes, data)
    }

    /** null = absent block of a sparse file. */
    private fun load(index: Long, row: Int, slice: Int, h: Int): ByteArray? {
        val offset = offsets.long(index)
        val stored = counts?.takeIf { index < it.count }?.long(index)
        if (offset == 0L || (stored == 0L && compression != TiffCodecs.NONE)) return null
        val rows = if (tiled) sliceH else h
        val size = rowBytes * rows
        if (compression == TiffCodecs.NONE) {
            return finish(src.bytes(Math.addExact(offset, slice.toLong() * sliceH * rowBytes), size))
        }
        val n = stored ?: corrupt("no block byte counts")
        // No codec makes data much larger than raw; more is either garbage or an attack.
        if (n < 0 || n > src.length) corrupt("block of $n bytes")
        val raw = src.bytes(offset, minOf(n, size * 2L + (1 shl 20)).toInt())
        if (compression == TiffCodecs.JPEG) {
            val minRows = minOf(rows, height - row * storedH)
            return TiffCodecs.jpeg(raw, jpegTables, blockW, minRows, if (tiled) rows else storedH, stride, photometric == 2)
        }
        return finish(TiffCodecs.decode(compression, raw, size))
    }

    private fun finish(data: ByteArray): ByteArray {
        if (bits < 8 && fillOrder == 2) for (i in data.indices) data[i] = (Integer.reverse(data[i].toInt()) ushr 24).toByte()
        when (predictor) {
            2 -> TiffCodecs.predictor2(data, rowBytes, bits, stride, src.bigEndian)
            3 -> TiffCodecs.predictor3(data, rowBytes, bits, stride)
        }
        return data
    }

    /** Sample at byte offset [at] of a block with 8-bit or wider samples. */
    fun value(data: ByteArray, at: Int): Double {
        var v = 0L
        val n = bits / 8
        if (samplesBigEndian) for (k in 0 until n) v = (v shl 8) or (data[at + k].toLong() and 255)
        else for (k in n - 1 downTo 0) v = (v shl 8) or (data[at + k].toLong() and 255)
        return when {
            format == 3 && bits == 32 -> Float.fromBits(v.toInt()).toDouble()
            format == 3 -> Double.fromBits(v)
            format == 2 -> (v shl (64 - bits) shr (64 - bits)).toDouble()
            else -> if (v >= 0) v.toDouble() else v.toULong().toDouble()
        }
    }

    private companion object {
        const val SLICE = 64

        fun dimension(ifd: Ifd, tag: Int, name: String): Int {
            val v = ifd[tag]?.takeIf { it.count > 0 }?.long() ?: corrupt("no $name tag")
            return if (v in 1..(1L shl 26)) v.toInt() else corrupt("$name $v")
        }

        fun ceilDiv(a: Int, b: Int) = ((a.toLong() + b - 1) / b).toInt()
    }
}
