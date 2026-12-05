package app.map123.core.raster.tiff

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.map123.core.raster.corrupt
import app.map123.core.raster.unsupported
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** Block decoders. All stop at the expected output size, so a compressed bomb cannot grow the output. */
internal object TiffCodecs {
    const val NONE = 1
    const val LZW = 5
    const val JPEG = 7
    const val DEFLATE = 8
    const val PACKBITS = 32773
    const val OLD_DEFLATE = 32946

    private val names = mapOf(
        2 to "CCITT RLE", 3 to "CCITT Group 3", 4 to "CCITT Group 4", 6 to "old-style JPEG", 34661 to "JBIG", 34712 to "JPEG 2000", 34887 to "LERC",
        34925 to "LZMA", 50000 to "ZSTD", 50001 to "WebP", 50002 to "JPEG XL", 52546 to "JPEG XL",
    )

    fun requireSupported(compression: Int) {
        if (compression !in setOf(NONE, LZW, JPEG, DEFLATE, PACKBITS, OLD_DEFLATE)) {
            unsupported("${names[compression] ?: "unknown"} compression ($compression)")
        }
    }

    /** Anything but JPEG, to exactly [size] bytes. */
    fun decode(compression: Int, data: ByteArray, size: Int): ByteArray = when (compression) {
        NONE -> if (data.size == size) data else if (data.size > size) data.copyOf(size) else corrupt("block has ${data.size} of $size bytes")
        LZW -> lzw(data, size)
        DEFLATE, OLD_DEFLATE -> inflate(data, size)
        PACKBITS -> packBits(data, size)
        else -> unsupported("compression $compression")
    }

    private fun inflate(data: ByteArray, size: Int): ByteArray {
        val out = ByteArray(size)
        val inf = Inflater()
        try {
            inf.setInput(data)
            var n = 0
            while (n < size) {
                val k = inf.inflate(out, n, size - n)
                if (k == 0 && (inf.finished() || inf.needsInput() || inf.needsDictionary())) corrupt("deflate block has $n of $size bytes")
                n += k
            }
        } catch (e: DataFormatException) {
            corrupt("deflate: ${e.message}", e)
        } finally {
            inf.end()
        }
        return out
    }

    private fun packBits(data: ByteArray, size: Int): ByteArray {
        val out = ByteArray(size)
        var n = 0
        var p = 0
        while (n < size) {
            if (p >= data.size) corrupt("PackBits block has $n of $size bytes")
            val c = data[p++].toInt()
            if (c >= 0) {
                val k = minOf(c + 1, size - n)
                if (p + k > data.size) corrupt("PackBits block is cut off")
                System.arraycopy(data, p, out, n, k)
                p += c + 1
                n += k
            } else if (c != -128) {
                if (p >= data.size) corrupt("PackBits block is cut off")
                val k = minOf(1 - c, size - n)
                out.fill(data[p++], n, n + k)
                n += k
            }
        }
        return out
    }

    /** TIFF LZW: MSB first, code width grows one code early. */
    private fun lzw(data: ByteArray, size: Int): ByteArray {
        if (data.size >= 2 && data[0].toInt() == 0 && data[1].toInt() and 1 == 1) unsupported("old-style (LSB) LZW")
        val out = ByteArray(size)
        val prefix = IntArray(4096)
        val last = ByteArray(4096) { it.toByte() }
        val len = IntArray(4096) { 1 }
        var next = 258
        var width = 9
        var prev = -1
        var bits = 0
        var nBits = 0
        var p = 0
        var n = 0
        while (n < size) {
            while (nBits < width) {
                if (p >= data.size) corrupt("LZW block has $n of $size bytes")
                bits = (bits shl 8) or (data[p++].toInt() and 255)
                nBits += 8
            }
            val code = (bits ushr (nBits - width)) and ((1 shl width) - 1)
            nBits -= width
            bits = bits and ((1 shl nBits) - 1)
            if (code == 256) {
                next = 258
                width = 9
                prev = -1
                continue
            }
            if (code == 257) corrupt("LZW block ends after $n of $size bytes")
            if (code > next || (prev < 0 && code > 255) || (code == next && prev < 0)) corrupt("bad LZW code $code")
            // The string for `code`: its own chain, or the previous string plus its first byte.
            val chain = if (code < next) code else prev
            val total = len[chain] + if (code < next) 0 else 1
            var c = chain
            var at = n + len[chain] - 1
            while (true) {
                if (at < size) out[at] = last[c]
                if (len[c] == 1) break
                c = prefix[c]
                at--
            }
            val first = last[c]
            if (code == next && n + total - 1 < size) out[n + total - 1] = first
            if (prev >= 0 && next < 4096) {
                prefix[next] = prev
                last[next] = first
                len[next] = len[prev] + 1
                next++
                if (next >= (1 shl width) - 1 && width < 12) width++
            }
            n += total
            prev = code
        }
        return out
    }

    /** Undoes horizontal differencing on rows of [rowBytes]; [stride] = samples per pixel in the block. */
    fun predictor2(data: ByteArray, rowBytes: Int, bits: Int, stride: Int, bigEndian: Boolean) {
        val step = bits / 8
        val back = stride * step
        for (row in 0 until data.size / rowBytes) {
            val start = row * rowBytes
            if (step == 1) {
                for (i in start + back until start + rowBytes) data[i] = (data[i] + data[i - back]).toByte()
            } else {
                var i = start + back
                while (i + step <= start + rowBytes) {
                    var carry = 0
                    for (k in 0 until step) {
                        val at = if (bigEndian) i + step - 1 - k else i + k
                        val v = (data[at].toInt() and 255) + (data[at - back].toInt() and 255) + carry
                        data[at] = v.toByte()
                        carry = v ushr 8
                    }
                    i += step
                }
            }
        }
    }

    /** Undoes the floating-point predictor; the result is big-endian whatever the file order is. */
    fun predictor3(data: ByteArray, rowBytes: Int, bits: Int, stride: Int) {
        val step = bits / 8
        val tmp = ByteArray(rowBytes)
        val samples = rowBytes / step
        for (row in 0 until data.size / rowBytes) {
            val start = row * rowBytes
            for (i in start + stride until start + rowBytes) data[i] = (data[i] + data[i - stride]).toByte()
            System.arraycopy(data, start, tmp, 0, rowBytes)
            for (i in 0 until samples) for (k in 0 until step) data[start + i * step + k] = tmp[k * samples + i]
        }
    }

    /**
     * One JPEG tile or strip to interleaved [channels] (1 or 3). [tables] is the JPEGTables tag. [rgb] = the components
     * are RGB, which only an Adobe marker tells the platform decoder (it assumes YCbCr otherwise).
     */
    fun jpeg(data: ByteArray, tables: ByteArray?, width: Int, minRows: Int, rows: Int, channels: Int, rgb: Boolean): ByteArray {
        val jpeg = assemble(data, tables, rgb && channels == 3)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, o)
        if (o.outWidth != width || o.outHeight !in minRows..rows) corrupt("JPEG block is ${o.outWidth} x ${o.outHeight}, expected $width x $rows")
        o.inJustDecodeBounds = false
        o.inPreferredConfig = Bitmap.Config.ARGB_8888
        val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, o) ?: corrupt("JPEG block does not decode")
        val out = ByteArray(width * rows * channels)
        val line = IntArray(width)
        var n = 0
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(line, 0, width, 0, y, width, 1)
            for (c in line) {
                if (channels == 1) {
                    out[n++] = (c shr 8).toByte()
                } else {
                    out[n++] = (c shr 16).toByte()
                    out[n++] = (c shr 8).toByte()
                    out[n++] = c.toByte()
                }
            }
        }
        bitmap.recycle()
        return out
    }

    /** SOI + Adobe marker when needed + tables without SOI/EOI + data without SOI. */
    private fun assemble(data: ByteArray, tables: ByteArray?, rgb: Boolean): ByteArray {
        fun soi(b: ByteArray) = b.size >= 4 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()
        if (!soi(data)) corrupt("JPEG block without SOI")
        val t = tables?.takeIf { soi(it) }
        val tEnd = t?.let { if (it[it.size - 2] == 0xFF.toByte() && it[it.size - 1] == 0xD9.toByte()) it.size - 2 else it.size } ?: 0
        val adobe = if (rgb && !hasAdobe(data) && (t == null || !hasAdobe(t))) ADOBE_RGB else ByteArray(0)
        val out = ByteArray(2 + adobe.size + maxOf(0, tEnd - 2) + data.size - 2)
        out[0] = 0xFF.toByte()
        out[1] = 0xD8.toByte()
        adobe.copyInto(out, 2)
        var n = 2 + adobe.size
        if (t != null) {
            t.copyInto(out, n, 2, tEnd)
            n += tEnd - 2
        }
        data.copyInto(out, n, 2)
        return out
    }

    private val ADOBE_RGB = byteArrayOf(0xFF.toByte(), 0xEE.toByte(), 0, 14, 'A'.code.toByte(), 'd'.code.toByte(), 'o'.code.toByte(), 'b'.code.toByte(), 'e'.code.toByte(), 0, 100, 0, 0, 0, 0, 0)

    /** Walks the markers before the scan data. */
    private fun hasAdobe(b: ByteArray): Boolean {
        var p = 2
        while (p + 4 <= b.size && b[p] == 0xFF.toByte()) {
            val marker = b[p + 1].toInt() and 255
            if (marker == 0xEE) return true
            if (marker == 0xDA || marker == 0xD9) return false
            p += 2 + ((b[p + 2].toInt() and 255) shl 8 or (b[p + 3].toInt() and 255))
        }
        return false
    }
}
