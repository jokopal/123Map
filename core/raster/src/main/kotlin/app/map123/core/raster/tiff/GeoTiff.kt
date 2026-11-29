package app.map123.core.raster.tiff

import app.map123.core.raster.BlockCache
import app.map123.core.raster.LevelSize
import app.map123.core.raster.Memory
import app.map123.core.raster.RasterSource
import app.map123.core.raster.corrupt
import app.map123.core.raster.guarded
import app.map123.core.raster.unsupported
import java.io.File
import kotlin.math.abs

/** An open TIFF page: the full image, its overviews and masks, as ARGB. */
internal class GeoTiff private constructor(private val file: TiffFile, val ifd: Ifd, private val layers: List<Layer>, val warnings: List<String>) : RasterSource {
    private class Layer(val image: TiffImage, val mask: TiffImage?)

    private val main = layers[0].image
    private val nodata: Double? = ifd[42113]?.ascii()?.trim()?.let { if (it.equals("nan", true)) Double.NaN else it.toDoubleOrNull() }
    override val levels = layers.map { LevelSize(it.image.width, it.image.height) }

    /** Colour bands: one (grey, palette) or three. */
    private val colour: IntArray
    private val alpha: Int?
    private val premultiplied: Boolean
    private val bands: IntArray
    /** ARGB of every value of a single band of at most 8 bits. */
    private val lut: IntArray?
    private val stretch: Stretch?

    init {
        val notes = warnings as MutableList
        val rgbLike = main.photometric == 2 || main.photometric == 6
        val extraBands = main.spp - if (rgbLike) 3 else 1
        if (rgbLike && main.spp < 3) corrupt("RGB with ${main.spp} bands")
        val firstExtra = main.spp - minOf(extraBands, main.extras.size)
        val alphaExtra = main.extras.take(maxOf(0, extraBands)).indexOfFirst { it == 1 || it == 2 }
        alpha = if (alphaExtra >= 0) firstExtra + alphaExtra else null
        premultiplied = alphaExtra >= 0 && main.extras[alphaExtra] == 1
        val multiBand = !rgbLike && main.photometric <= 1 && (0 until main.spp).count { it != alpha } >= 3
        if (multiBand) notes += "${main.spp} bands without a colour model: the first three are shown as red, green, blue"
        colour = if (rgbLike || multiBand) intArrayOf(0, 1, 2) else intArrayOf(0)
        bands = if (alpha != null) colour + alpha else colour
        if (main.photometric == 3 && (main.bits > 8 || main.palette == null)) unsupported("palette with ${main.bits}-bit index")
        val small = main.bits <= 8 && main.format == 1
        lut = if (colour.size == 1 && small) table() else null
        stretch = if (small) null else sampleStretch()
    }

    private fun table(): IntArray {
        val n = 1 shl main.bits
        val palette = main.palette
        val out = IntArray(n)
        if (main.photometric == 3) {
            if (palette == null || palette.size < 3 * n) corrupt("palette with ${palette?.size} entries")
            // The spec says 16 bits; some writers store 8.
            val shift = if (palette.any { it > 255 }) 8 else 0
            for (i in 0 until n) out[i] = opaque(palette[i] shr shift and 255, palette[n + i] shr shift and 255, palette[2 * n + i] shr shift and 255)
        } else {
            for (i in 0 until n) (i * 255 / (n - 1)).let { v -> if (main.photometric == 0) 255 - v else v }.let { out[i] = opaque(it, it, it) }
        }
        nodata?.let { if (it == Math.floor(it) && it >= 0 && it < n) out[it.toInt()] = 0 }
        return out
    }

    private class Stretch(val lo: Double, val scale: Double) {
        fun at(v: Double): Int = ((v - lo) * scale).coerceIn(0.0, 255.0).toInt()
    }

    /** Black and white points: 2nd and 98th percentile of a bounded sample of the colour bands. */
    private fun sampleStretch(): Stretch {
        val image = (layers.lastOrNull { it.image.width.toLong() * it.image.height >= MIN_STAT_PIXELS } ?: layers[0]).image
        val values = DoubleArray(MAX_STAT_VALUES)
        var n = 0
        val first = image.blockAt(0, 0, colour)
        val cols = (image.width + first.w - 1) / first.w
        val rows = (image.height + first.h - 1) / first.h
        val total = cols.toLong() * rows
        val take = minOf(total, STAT_BLOCKS.toLong())
        for (i in 0 until take) {
            val k = i * total / take
            val b = if (k == 0L) first else image.blockAt((k % cols).toInt() * first.w, minOf((k / cols) * first.h, image.height - 1L).toInt(), colour)
            val px = b.w.toLong() * b.h
            val step = maxOf(1, px / (MAX_STAT_VALUES / STAT_BLOCKS / colour.size))
            for (p in 0 until px step step) for ((ci, band) in colour.withIndex()) {
                val data = (if (image.planes > 1) b.data[ci] else b.data[0]) ?: continue
                val at = (p / b.w).toInt() * b.rowBytes + ((p % b.w).toInt() * image.stride + if (image.planes > 1) 0 else band) * (image.bits / 8)
                val v = image.value(data, at)
                if (v.isFinite() && !isNodata(v) && n < values.size) values[n++] = v
            }
        }
        if (n == 0) return Stretch(0.0, 1.0)
        values.sort(0, n)
        val lo = values[(n * 0.02).toInt()]
        var hi = values[(n * 0.98).toInt().coerceAtMost(n - 1)]
        if (hi <= lo) hi = values[n - 1]
        return Stretch(lo, if (hi > lo) 255.0 / (hi - lo) else 1.0)
    }

    private fun isNodata(v: Double): Boolean {
        val nd = nodata ?: return false
        return v == nd || (main.format == 3 && main.bits == 32 && v.toFloat() == nd.toFloat())
    }

    override fun read(level: Int, x: Int, y: Int, w: Int, h: Int, out: IntArray) = guarded("TIFF") {
        val layer = layers[level]
        val size = levels[level]
        require(x >= 0 && y >= 0 && w > 0 && h > 0 && x <= size.width - w && y <= size.height - h) { "window $x,$y $w x $h" }
        val image = layer.image
        image.blocks(x, y, w, h, bands) { b ->
            val x0 = maxOf(x, b.x)
            val x1 = minOf(x + w, b.x + b.w)
            for (py in maxOf(y, b.y) until minOf(y + h, b.y + b.h)) {
                val row = (py - b.y) * b.rowBytes
                val o = (py - y) * w + x0 - x
                if (b.data.any { it == null }) out.fill(0, o, o + x1 - x0)
                else if (lut != null) indexRow(image, b, row, x0 - b.x, x1 - x0, out, o)
                else if (stretch != null) stretchRow(image, b, row, x0 - b.x, x1 - x0, out, o)
                else rgbRow(image, b, row, x0 - b.x, x1 - x0, out, o)
            }
        }
        layer.mask?.let { mask ->
            mask.blocks(x, y, w, h, intArrayOf(0)) { b ->
                val x0 = maxOf(x, b.x)
                for (py in maxOf(y, b.y) until minOf(y + h, b.y + b.h)) for (px in x0 until minOf(x + w, b.x + b.w)) {
                    val on = b.data[0]?.let { index(mask, it, (py - b.y) * b.rowBytes, px - b.x) != 0 } ?: false
                    if (!on) out[(py - y) * w + px - x] = 0
                }
            }
        }
        Unit
    }

    /** Raw value of a single-band sample of at most 8 bits. */
    private fun index(image: TiffImage, data: ByteArray, row: Int, x: Int): Int {
        if (image.bits == 8) return data[row + x * image.stride].toInt() and 255
        val bit = x * image.bits
        return data[row + (bit shr 3)].toInt() shr (8 - image.bits - (bit and 7)) and ((1 shl image.bits) - 1)
    }

    private fun indexRow(image: TiffImage, b: TiffImage.Block, row: Int, from: Int, n: Int, out: IntArray, o: Int) {
        val data = b.data[0]!!
        val lut = lut!!
        for (i in 0 until n) {
            val c = lut[index(image, data, row, from + i)]
            out[o + i] = if (alpha == null) c else withAlpha(c, alpha8(image, b, row, from + i))
        }
    }

    private fun rgbRow(image: TiffImage, b: TiffImage.Block, row: Int, from: Int, n: Int, out: IntArray, o: Int) {
        val planar = image.planes > 1
        val d0 = b.data[0]!!
        val d1 = if (planar) b.data[1]!! else d0
        val d2 = if (planar) b.data[2]!! else d0
        val g = if (planar) 0 else 1
        val bl = if (planar) 0 else 2
        var p = row + from * image.stride
        for (i in 0 until n) {
            val red = d0[p].toInt() and 255
            val green = d1[p + g].toInt() and 255
            val blue = d2[p + bl].toInt() and 255
            var c = opaque(red, green, blue)
            if (nodata != null && red.toDouble() == nodata && green.toDouble() == nodata && blue.toDouble() == nodata) c = 0
            else if (alpha != null) c = withAlpha(c, alpha8(image, b, row, from + i))
            out[o + i] = c
            p += image.stride
        }
    }

    private fun stretchRow(image: TiffImage, b: TiffImage.Block, row: Int, from: Int, n: Int, out: IntArray, o: Int) {
        val s = stretch!!
        val planar = image.planes > 1
        val bytes = image.bits / 8
        for (i in 0 until n) {
            var c = 255
            var blank = true
            for ((ci, band) in colour.withIndex()) {
                val v = image.value(b.data[if (planar) ci else 0]!!, row + ((from + i) * image.stride + if (planar) 0 else band) * bytes)
                val ok = !v.isNaN() && !isNodata(v)
                if (ok) blank = false
                var q = if (ok) s.at(v) else 0
                if (main.photometric == 0) q = 255 - q
                c = (c shl 8) or q
            }
            if (colour.size == 1) c = opaque(c and 255, c and 255, c and 255)
            out[o + i] = if (blank) 0 else if (alpha == null) c else withAlpha(c, alpha8(image, b, row, from + i))
        }
    }

    private fun alpha8(image: TiffImage, b: TiffImage.Block, row: Int, x: Int): Int {
        val planar = image.planes > 1
        val data = b.data[if (planar) bands.size - 1 else 0]!!
        val at = row + (x * image.stride + if (planar) 0 else alpha!!) * (image.bits / 8)
        if (image.bits == 8) return data[at].toInt() and 255
        val v = image.value(data, at)
        return when {
            image.format != 1 -> if (v > 0) 255 else 0
            else -> (v / (if (image.bits == 16) 65535.0 else 4294967295.0) * 255).toInt().coerceIn(0, 255)
        }
    }

    private fun withAlpha(c: Int, a: Int): Int {
        if (a == 0 || c == 0) return 0
        if (!premultiplied || a == 255) return (c and 0xFFFFFF) or (a shl 24)
        fun un(v: Int) = minOf(255, (v * 255 + a / 2) / a)
        return (a shl 24) or (un(c shr 16 and 255) shl 16) or (un(c shr 8 and 255) shl 8) or un(c and 255)
    }

    private fun opaque(r: Int, g: Int, b: Int) = (255 shl 24) or (r shl 16) or (g shl 8) or b

    override fun close() = file.close()

    companion object {
        private const val MAX_STAT_VALUES = 1 shl 18
        private const val STAT_BLOCKS = 64
        private const val MIN_STAT_PIXELS = 1L shl 18

        fun open(path: File, page: Int = 0): GeoTiff {
            val file = guarded("TIFF") { TiffFile.open(path) }
            try {
                return guarded("TIFF") { build(file, page) }
            } catch (e: Throwable) {
                file.close()
                throw e
            }
        }

        /** NewSubfileType bits, with the older SubfileType as fallback: 1 = reduced, 4 = mask. */
        private fun kind(ifd: Ifd): Int = ifd[254]?.int() ?: if (ifd.int(255, 1) == 2) 1 else 0

        private fun build(file: TiffFile, page: Int): GeoTiff {
            val pages = file.ifds.indices.filter { kind(file.ifds[it]) and 5 == 0 }
            val at = pages.getOrNull(page) ?: corrupt("page $page of ${pages.size}")
            val warnings = ArrayList<String>()
            if (pages.size > 1) warnings += "the file has ${pages.size} images; image ${page + 1} is used"
            // Overviews and masks follow their image.
            val end = pages.getOrNull(page + 1) ?: file.ifds.size
            val cache = BlockCache<ByteArray>(Memory.cacheBytes) { it.size.toLong() }
            fun image(i: Int) = TiffImage(file.src, file.ifds[i], i, cache)
            val main = image(at)
            val images = arrayListOf(main)
            val masks = ArrayList<TiffImage>()
            for (i in at + 1 until end) {
                val k = kind(file.ifds[i])
                val img = runCatching { image(i) }.getOrNull() ?: continue
                if (k and 4 != 0) {
                    if (img.spp == 1 && img.format == 1 && img.bits <= 8) masks += img
                } else if (img.spp == main.spp && img.bits == main.bits && img.format == main.format && img.planes == main.planes && sameShape(main, img)) {
                    images += img
                }
            }
            images.sortByDescending { it.width }
            fun maskOf(i: TiffImage) = masks.firstOrNull { it.width == i.width && it.height == i.height }
            val mainMask = maskOf(main)
            // An overview without its mask would show what the mask hides.
            val layers = images.map { Layer(it, maskOf(it)) }.filter { it.image === main || (it.mask == null) == (mainMask == null) }
            return GeoTiff(file, file.ifds[at], layers, warnings)
        }

        /** A smaller image of the same area (each side within a pixel of the common scale). */
        private fun sameShape(main: TiffImage, o: TiffImage): Boolean {
            if (o.width >= main.width && o.height >= main.height) return false
            val scale = maxOf(main.width.toDouble() / o.width, main.height.toDouble() / o.height)
            return scale >= 1 && abs(main.width / scale - o.width) <= 1.01 && abs(main.height / scale - o.height) <= 1.01
        }
    }
}
