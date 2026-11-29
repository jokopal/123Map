package app.map123.core.raster

import app.map123.core.raster.tiff.GeoTiff
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Every compression and layout of the GDAL fixtures (scripts/make_raster_fixtures.py) decodes to the pixels written. */
@RunWith(RobolectricTestRunner::class)
class TiffPixelsTest {
    private val w = 64
    private val h = 48

    private fun rgb(x: Int, y: Int) = argb(255, 4 * x and 255, 5 * y and 255, x + y and 255)
    private fun greyValue(x: Int, y: Int) = 3 * x + y and 255
    private fun grey(v: Int) = argb(255, v, v, v)

    private fun read(file: File, width: Int = w, height: Int = h, level: Int = 0): IntArray = GeoTiff.open(file).use {
        assertEquals(LevelSize(width, height), it.levels[level])
        IntArray(width * height).also { out -> it.read(level, 0, 0, width, height, out) }
    }

    private fun check(name: String, tolerance: Int = 0, file: File = fixture("raster/$name.tif"), expected: (Int, Int) -> Int) {
        val px = read(file)
        for (y in 0 until h) for (x in 0 until w) {
            if (a(expected(x, y)) == 0) assertEquals("$name alpha at $x,$y", 0, a(px[y * w + x])) else assertColour("$name at $x,$y", expected(x, y), px[y * w + x], tolerance)
        }
    }

    @Test fun uncompressedStrips() = check("rgb_none", expected = ::rgb)
    @Test fun uncompressedSingleStrip() = check("rgb_none_onestrip", expected = ::rgb)
    @Test fun lzw() = check("rgb_lzw", expected = ::rgb)
    @Test fun lzwPredictor2Tiled() = check("rgb_lzw_pred2_tiled", expected = ::rgb)
    @Test fun deflate() = check("rgb_deflate", expected = ::rgb)
    @Test fun deflatePredictor2Tiled() = check("rgb_deflate_pred2_tiled", expected = ::rgb)
    @Test fun packBits() = check("rgb_packbits", expected = ::rgb)
    @Test fun planarConfig2() = check("rgb_planar2", expected = ::rgb)
    @Test fun bigTiff() = check("rgb_bigtiff", expected = ::rgb)
    @Test fun bigEndian() = check("rgb_bigendian", expected = ::rgb)

    /** GDAL cannot write the old code, so the Compression tag of a fixture is patched from 8 to 32946. */
    @Test fun oldDeflateCode() {
        val bytes = fixture("raster/rgb_deflate.tif").readBytes()
        val tag = byteArrayOf(3, 1, 3, 0, 1, 0, 0, 0, 8, 0)
        val at = (0 until bytes.size - 12).first { i -> tag.indices.all { bytes[i + it] == tag[it] } }
        bytes[at + 8] = (32946 and 255).toByte()
        bytes[at + 9] = (32946 shr 8).toByte()
        check("32946", file = File.createTempFile("old", ".tif").apply { writeBytes(bytes) }, expected = ::rgb)
    }

    @Test fun jpegYCbCrWithTables() = check("rgb_jpeg_ycbcr", 16, expected = ::rgb)
    @Test fun jpegRgb() = check("rgb_jpeg_rgb", 12, expected = ::rgb)
    @Test fun jpegGrey() = check("grey_jpeg", 6) { x, y -> grey(greyValue(x, y)) }

    @Test fun alpha() = check("rgba") { x, y -> (rgb(x, y) and 0xFFFFFF) or (alphaAt(y) shl 24) }
    @Test fun premultipliedAlpha() = check("rgba_premultiplied", 2) { x, y -> (rgb(x, y) and 0xFFFFFF) or (alphaAt(y) shl 24) }
    @Test fun greyAlpha() = check("grey_alpha") { x, y -> (grey(greyValue(x, y)) and 0xFFFFFF) or (alphaAt(y) shl 24) }
    private fun alphaAt(y: Int) = if (y < 12) 0 else if (y < 24) 128 else 255

    @Test fun nodataRgb() = check("rgb_nodata0") { x, y -> if (rgb(x, y) and 0xFFFFFF == 0) 0 else rgb(x, y) }
    @Test fun internalMask() = check("rgb_mask") { x, y -> if (x < 16) 0 else rgb(x, y) }
    @Test fun multiBandWithoutPhotometricIsShownAsRgb() = check("multiband_grey", expected = ::rgb)

    @Test fun grey8() = check("grey") { x, y -> grey(greyValue(x, y)) }
    @Test fun whiteIsZero() = check("grey_whiteiszero") { x, y -> grey(255 - greyValue(x, y)) }
    @Test fun oneBit() = check("grey_1bit") { x, y -> grey(if (greyValue(x, y) >= 128) 255 else 0) }
    @Test fun fourBit() = check("grey_4bit") { x, y -> grey(greyValue(x, y) / 16 * 17) }
    @Test fun palette() = check("palette") { x, y -> greyValue(x, y).let { argb(255, 255 - it, it, 7 * it and 255) } }

    /** The 2nd percentile is black, the 98th white, linear between, clamped outside. */
    @Test fun sixteenBitStretch() = stretched("u16_nodata", transparent = { x, y -> y == 0 && x < 8 })
    @Test fun sixteenBitBigEndianPredictor() = stretched("u16_bigendian_pred2")
    @Test fun signed16() = stretched("i16_negative")
    @Test fun float32WithNodataAndNaN() = stretched("f32_nodata", transparent = { x, y -> y < 2 && x < 8 })
    @Test fun float32Predictor3() = stretched("f32_pred3")
    @Test fun float64() = stretched("f64")

    private fun stretched(name: String, transparent: (Int, Int) -> Boolean = { _, _ -> false }) {
        val all = (0 until w * h).filterNot { transparent(it % w, it / w) }.map { 1000 + 10 * (it % w) + it / w }.sorted()
        val lo = all[(all.size * 0.02).toInt()]
        val hi = all[(all.size * 0.98).toInt()]
        check(name, 2) { x, y ->
            if (transparent(x, y)) 0 else grey(((1000 + 10 * x + y - lo) * 255.0 / (hi - lo)).coerceIn(0.0, 255.0).toInt())
        }
    }

    @Test fun sixteenBitRgbIsStretchedJointly() {
        val px = read(fixture("raster/u16_rgb.tif"))
        assertTrue(r(px[60]) > r(px[10]))
        assertEquals(0, g(px[60])) // row 0: green is 0 everywhere
    }

    @Test fun sparseBlocksAreTransparent() {
        val px = read(fixture("raster/sparse.tif"), 64, 64)
        assertEquals(grey(90), px[0])
        assertEquals(0, a(px[63]))
        assertEquals(0, a(px[64 * 63]))
    }

    @Test fun overviewsAreLevels() {
        val f = fixture("raster/overviews.tif")
        assertEquals(grey(200), read(f, 256, 256)[0])
        assertEquals(grey(100), read(f, 128, 128, 1)[0])
        assertEquals(grey(50), read(f, 64, 64, 2)[0])
    }

    @Test fun windowReadMatchesFullRead() {
        for (name in listOf("rgb_lzw_pred2_tiled", "rgb_planar2", "rgb_none_onestrip", "rgb_mask", "grey_1bit")) {
            val full = read(fixture("raster/$name.tif"))
            GeoTiff.open(fixture("raster/$name.tif")).use { t ->
                val out = IntArray(21 * 19)
                t.read(0, 30, 13, 21, 19, out)
                assertArrayEquals(name, IntArray(21 * 19) { full[(13 + it / 21) * w + 30 + it % 21] }, out)
            }
        }
    }

    @Test fun unsupportedEncodingsAreTyped() {
        for ((name, word) in listOf("rgb_zstd" to "ZSTD", "cmyk" to "CMYK", "rgba_jpeg" to "JPEG")) {
            val e = rasterError(RasterError.UNSUPPORTED_COMPRESSION) { read(fixture("raster/$name.tif")) }
            assertTrue("$name: ${e.detail}", e.detail.contains(word))
        }
    }
}
