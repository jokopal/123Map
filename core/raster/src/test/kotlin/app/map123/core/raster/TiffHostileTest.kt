package app.map123.core.raster

import app.map123.core.raster.tiff.GeoTiff
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import java.util.zip.Deflater

/** Malformed or hostile files end in a [RasterException], quickly and within the heap. */
@RunWith(RobolectricTestRunner::class)
class TiffHostileTest {
    /** Little-endian single-image TIFF; every tag is LONG (or the raw type 3 for SHORT lists). Data starts at 8. */
    private fun tiff(tags: Map<Int, List<Long>>, data: ByteArray = ByteArray(0), next: Long = 0): File {
        val sorted = tags.toSortedMap()
        val ifd = 8 + data.size
        val extra = ifd + 2 + 12 * sorted.size + 4
        val out = ByteBuffer.allocate(extra + sorted.values.sumOf { if (it.size > 1) it.size * 4 else 0 }).order(ByteOrder.LITTLE_ENDIAN)
        out.put("II".toByteArray()).putShort(42).putInt(ifd).put(data).putShort(sorted.size.toShort())
        var at = extra
        for ((id, v) in sorted) {
            out.putShort(id.toShort()).putShort(4).putInt(v.size)
            if (v.size == 1) out.putInt(v[0].toInt()) else out.putInt(at).also { at += v.size * 4 }
        }
        out.putInt(if (next == -1L) ifd else next.toInt())
        for (v in sorted.values) if (v.size > 1) v.forEach { out.putInt(it.toInt()) }
        return file(out.array())
    }

    private fun file(b: ByteArray) = File.createTempFile("hostile", ".tif").apply { writeBytes(b); deleteOnExit() }

    private fun grey(w: Long, h: Long, vararg more: Pair<Int, List<Long>>) =
        mapOf(256 to listOf(w), 257 to listOf(h), 258 to listOf(8L), 259 to listOf(1L), 262 to listOf(1L), 273 to listOf(8L), 278 to listOf(h), 279 to listOf(w * h)) + more

    private fun readAll(f: File) = GeoTiff.open(f).use { t ->
        val (w, h) = t.levels[0]
        val out = IntArray(w)
        for (y in 0 until h) t.read(0, 0, y, w, 1, out)
    }

    @Test fun builderSanity() = readAll(tiff(grey(4, 4), ByteArray(16)))

    @Test fun ifdLoop() {
        assertTrue(rasterError(RasterError.CORRUPT) { readAll(tiff(grey(4, 4), ByteArray(16), next = -1)) }.detail.contains("loop"))
    }

    @Test fun offsetsOutsideTheFile() {
        rasterError(RasterError.CORRUPT) { readAll(tiff(grey(4, 4, 273 to listOf(1_000_000L)), ByteArray(16))) }
        rasterError(RasterError.CORRUPT) { readAll(tiff(grey(4, 4, 259 to listOf(8L), 279 to listOf(4_000_000_000L)), ByteArray(16))) }
        rasterError(RasterError.CORRUPT) { readAll(file("II*\u0000ÿÿÿ\u007F".toByteArray(Charsets.ISO_8859_1))) }
    }

    @Test fun hugeDimensions() {
        rasterError(RasterError.CORRUPT) { readAll(tiff(grey(0xFFFFFFFFL, 0xFFFFFFFFL), ByteArray(16))) }
        rasterError(RasterError.CORRUPT) { readAll(tiff(grey(0, 4), ByteArray(16))) }
        // One compressed strip of 50 000 x 50 000.
        rasterError(RasterError.TOO_LARGE) { readAll(tiff(grey(50_000, 50_000, 259 to listOf(8L)), ByteArray(16))) }
        // Claims more blocks than it has offsets for.
        rasterError(RasterError.CORRUPT) { readAll(tiff(grey(50_000, 50_000, 278 to listOf(1L)), ByteArray(16))) }
        rasterError(RasterError.CORRUPT) { readAll(tiff(grey(4, 4, 278 to listOf(0L)), ByteArray(16))) }
        rasterError(RasterError.CORRUPT) { readAll(tiff(grey(4, 4, 277 to listOf(1_000_000L)), ByteArray(16))) }
    }

    @Test fun decompressionBombIsCutAtTheBlockSize() {
        val d = Deflater(9)
        d.setInput(ByteArray(50_000_000))
        d.finish()
        val bomb = ByteArrayOutputStream().also { o -> val b = ByteArray(65536); while (!d.finished()) o.write(b, 0, d.deflate(b)) }.toByteArray()
        readAll(tiff(grey(16, 16, 259 to listOf(8L), 279 to listOf(bomb.size.toLong())), bomb))
    }

    @Test fun truncatedStreams() {
        for (compression in listOf(5L, 7L, 8L, 32773L)) {
            rasterError(RasterError.CORRUPT) { readAll(tiff(grey(64, 64, 259 to listOf(compression), 279 to listOf(6L)), byteArrayOf(-128, 8, 4, 2, 1, 0))) }
        }
    }

    @Test fun jpegOfAnotherSizeIsRejected() {
        // A 32 x 32 tile stream inside a file that claims 4096 x 4096 tiles.
        val jpeg = fixture("raster/grey_jpeg.tif").readBytes().let { b -> b.copyOfRange((0 until b.size - 2).first { b[it] == 0xFF.toByte() && b[it + 1] == 0xD8.toByte() }, b.size) }
        rasterError(RasterError.CORRUPT) { readAll(tiff(grey(4096, 4096, 259 to listOf(7L), 279 to listOf(jpeg.size.toLong())), jpeg)) }
    }

    @Test fun hugeTagCount() {
        rasterError(RasterError.CORRUPT) {
            val f = tiff(grey(4, 4), ByteArray(16))
            val b = f.readBytes()
            ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).putInt(8 + 16 + 2 + 4, Int.MAX_VALUE) // count of the first tag
            readAll(file(b))
        }
    }

    /** Random damage to valid files: any outcome but an unexpected exception or error. */
    @Test(timeout = 120_000)
    fun fuzz() {
        val names = listOf("rgb_lzw_pred2_tiled", "rgb_deflate", "rgb_packbits", "rgb_jpeg_ycbcr", "palette", "f32_pred3", "rgb_mask", "rgb_bigtiff", "rgba", "gcps")
        val random = Random(1)
        var read = 0
        for (name in names) {
            val good = fixture("raster/$name.tif").readBytes()
            repeat(120) {
                val bad = good.copyOf(if (random.nextInt(4) == 0) random.nextInt(good.size) + 1 else good.size)
                repeat(1 + random.nextInt(8)) {
                    // Half of the hits land in the header and tags.
                    val at = if (random.nextBoolean()) random.nextInt(minOf(400, bad.size)) else random.nextInt(bad.size)
                    bad[at] = random.nextInt(256).toByte()
                }
                val f = file(bad)
                try {
                    GeoTiff.open(f).use { t ->
                        val (w, h) = t.levels[0]
                        val out = IntArray(minOf(w, 200) * minOf(h, 200))
                        t.read(0, 0, 0, minOf(w, 200), minOf(h, 200), out)
                        app.map123.core.raster.tiff.GeoTiffRef.locate(t, TestCrs, null)
                    }
                    read++
                } catch (_: RasterException) {
                } finally {
                    f.delete()
                }
            }
        }
        println("fuzz: $read of ${names.size * 120} damaged files still readable")
        assertTrue(read > 0)
    }
}
