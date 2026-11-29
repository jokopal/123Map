package app.map123.core.raster

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class RasterImporterTest {
    @get:Rule val tmp = TemporaryFolder()
    private val importer = RasterImporter(TestCrs)
    private val dest by lazy { File(tmp.root, "out.mbtiles") }

    private fun convert(name: String, options: RasterOptions = RasterOptions(), progress: (Float) -> Unit = {}, cancelled: () -> Boolean = { false }) =
        importer.toMbtiles(fixture("raster/$name.tif"), "Peta $name", dest, options, progress, cancelled)

    private val noLeftovers get() = tmp.root.listFiles()!!.filter { it != dest }.map { it.name }

    @Test fun kindComesFromTheContent() {
        assertEquals(RasterKind.GEOTIFF, importer.canRead(fixture("raster/rgb_none.tif")))
        assertEquals(RasterKind.GEOTIFF, importer.canRead(fixture("raster/rgb_bigtiff.tif")))
        assertEquals(RasterKind.GEOTIFF, importer.canRead(fixture("raster/rgb_bigendian.tif")))
        assertEquals(RasterKind.GEOPDF, importer.canRead(fixture("geopdf/iso.pdf")))
        assertNull(importer.canRead(tmp.newFile("empty.tif")))
        assertNull(importer.canRead(tmp.newFile("x.pdf").apply { writeText("hello") }))
        rasterError(RasterError.UNKNOWN_FORMAT) { importer.toMbtiles(tmp.newFile("y.tif").apply { writeText("hello world") }, "x", dest, RasterOptions(), {}, { false }) }
    }

    /** Every source pixel centre, sent through the CRS, must land on its colour. 10 m pixels at zoom 14 (9.5 m). */
    @Test fun pixelsLandOnTheirCoordinates() {
        val r = convert("rgb_lzw_pred2_tiled")
        assertEquals(14, r.maxZoom)
        Mbtiles(dest).use { m ->
            m.requireImportable(r)
            assertEquals("Peta rgb_lzw_pred2_tiled", m.metadata["name"])
            for (y in 2 until 46 step 3) for (x in 2 until 62 step 3) {
                val p = TestCrs.toWgs84(32750, 700000 + (x + 0.5) * 10, 9320000 - (y + 0.5) * 10)!!
                // Half a pixel of rounding is at most 2.5 + 2.5 levels of the gradients (4 and 5 per pixel).
                assertColour("$x,$y", argb(255, 4 * x, 5 * y, x + y), m.colourAt(p.lat, p.lon, r.maxZoom), 5)
            }
        }
        assertEquals(emptyList<String>(), noLeftovers)
    }

    /** The ramps are linear, so bilinear sampling has an exact answer at every output pixel: a shift of 0.3 pixel fails. */
    @Test fun subPixelPosition() {
        val r = convert("rgb_lzw_pred2_tiled")
        var checked = 0
        Mbtiles(dest).use { m ->
            val n = 256.0 * (1 shl r.maxZoom)
            for ((_, tx, ty) in m.tiles.filter { it.first == r.maxZoom }) for (j in 0 until 256 step 3) for (i in 0 until 256 step 3) {
                val lat = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * (ty * 256 + j + 0.5) / n))))
                val p = TestCrs.fromWgs84(32750, lat, (tx * 256 + i + 0.5) / n * 360 - 180)!!
                val x = (p[0] - 700000) / 10 - 0.5
                val y = (9320000 - p[1]) / 10 - 0.5
                if (x < 1 || y < 1 || x > 62 || y > 46) continue
                assertColour("$x,$y", argb(255, Math.round(4 * x).toInt(), Math.round(5 * y).toInt(), Math.round(x + y).toInt()), m.bitmap(r.maxZoom, tx, ty)!!.getPixel(i, j), 1)
                checked++
            }
        }
        assertTrue("$checked", checked > 200)
    }

    @Test fun rotatedAndGeographicAndMercatorSources() {
        val cases = mapOf<String, (Double, Double) -> app.map123.core.model.LatLon>(
            "rotated" to { x, y -> TestCrs.toWgs84(32750, 700000 + 8 * x + 3 * y, 9320000 + 3 * x - 8 * y)!! },
            "geo_4326" to { x, y -> TestCrs.toWgs84(4326, 107.5 + 0.001 * x, -6.8 - 0.001 * y)!! },
            "merc_3857" to { x, y -> TestCrs.toWgs84(3857, 11967000 + 5 * x, -760000 - 5 * y)!! },
        )
        for ((name, at) in cases) {
            val r = convert(name)
            Mbtiles(dest).use { m ->
                m.requireImportable(r)
                for (y in 2 until 46 step 5) for (x in 2 until 62 step 5) {
                    val p = at(x + 0.5, y + 0.5)
                    assertColour("$name $x,$y", argb(255, 4 * x, 5 * y, x + y), m.colourAt(p.lat, p.lon, r.maxZoom), 6)
                }
                assertEquals("$name outside", 0, a(at(-3.0, -3.0).let { m.colourAt(it.lat, it.lon, r.maxZoom) }))
            }
        }
    }

    @Test fun boundsCoverTheCorners() {
        val r = convert("rgb_none")
        val corners = listOf(0 to 0, 640 to 0, 0 to 480, 640 to 480).map { (x, y) -> TestCrs.toWgs84(32750, 700000.0 + x, 9320000.0 - y)!! }
        assertEquals(corners.minOf { it.lon }, r.west, 1e-9)
        assertEquals(corners.maxOf { it.lon }, r.east, 1e-9)
        assertEquals(corners.minOf { it.lat }, r.south, 1e-9)
        assertEquals(corners.maxOf { it.lat }, r.north, 1e-9)
    }

    @Test fun transparencyIsKept() {
        val r = convert("rgb_mask")
        Mbtiles(dest).use { m ->
            for ((x, opaque) in listOf(5 to false, 12 to false, 20 to true, 50 to true)) {
                val p = TestCrs.toWgs84(32750, 700000 + (x + 0.5) * 10, 9320000 - 245.0)!!
                assertEquals("column $x", if (opaque) 255 else 0, a(m.colourAt(p.lat, p.lon, r.maxZoom)))
            }
            // Edge tiles have transparent pixels, so they must be PNG.
            for ((z, x, y) in m.tiles) assertEquals('P'.code.toByte(), m.bytes(z, x, y)!![1])
        }
    }

    @Test fun pyramidAveragesTheNativeLevel() {
        // 256 px of 10 m: 2560 m, spread over several tiles at zoom 14 and down to one or a few at the lowest.
        val r = convert("overviews")
        assertTrue("$r", r.minZoom < r.maxZoom)
        Mbtiles(dest).use { m ->
            val centre = TestCrs.toWgs84(32750, 701280.0, 9318720.0)!!
            for (z in r.minZoom..r.maxZoom) assertColour("zoom $z", argb(255, 200, 200, 200), m.colourAt(centre.lat, centre.lon, z), 2)
            assertTrue(m.tiles.count { it.first == r.minZoom } <= 4)
        }
    }

    @Test fun opaqueTilesAreWebp() {
        val w = 1200
        val f = GreyTiff.write(tmp.newFile("big.tif"), w, w, 1.0) { x, y -> (x * 7 + y * 3) / 8 and 255 }
        val r = importer.toMbtiles(f, "big", dest, RasterOptions(), {}, { false })
        Mbtiles(dest).use { m ->
            assertTrue(m.tiles.any { (z, x, y) -> z == r.maxZoom && String(m.bytes(z, x, y)!!, 8, 4, Charsets.ISO_8859_1) == "WEBP" })
            for (y in 300 until 900 step 50) for (x in 300 until 900 step 50) {
                val v = (x * 7 + y * 3) / 8 and 255
                if (v in 20..235) TestCrs.toWgs84(32750, 700000 + x + 0.5, 9320000 - y - 0.5)!!.let { p ->
                    assertColour("$x,$y", argb(255, v, v, v), m.colourAt(p.lat, p.lon, r.maxZoom), 8)
                }
            }
        }
    }

    /** The overviews fixture holds another colour per level. */
    @Test fun overviewsAreReadWhenZoomedOut() {
        val centre = TestCrs.toWgs84(32750, 701280.0, 9318720.0)!!
        for ((zoom, value) in listOf(14 to 200, 13 to 100, 12 to 50, 11 to 50)) {
            val r = convert("overviews", RasterOptions(maxZoom = zoom))
            assertEquals(zoom, r.maxZoom)
            Mbtiles(dest).use { m -> assertColour("zoom $zoom", argb(255, value, value, value), m.colourAt(centre.lat, centre.lon, zoom), 1) }
        }
    }

    /** Without overviews a zoomed-out read averages: a fine black and white checkerboard becomes grey. */
    @Test fun reducedReadsAverageAllPixels() {
        val f = GreyTiff.write(tmp.newFile("check.tif"), 512, 512, 1.0) { x, y -> if ((x + y) and 1 == 0) 255 else 0 }
        val r = importer.toMbtiles(f, "check", dest, RasterOptions(maxZoom = 14), {}, { false })
        Mbtiles(dest).use { m ->
            val p = TestCrs.toWgs84(32750, 700256.0, 9319744.0)!!
            assertColour("centre", argb(255, 127, 127, 127), m.colourAt(p.lat, p.lon, r.maxZoom), 4)
        }
    }

    /** 576 million pixels, more than the heap of the test: only windows may be held. */
    @Test(timeout = 120_000)
    fun bigImageIsReadInWindows() {
        val f = GreyTiff.claim(tmp.newFile("big.tif"), 24_000, 24_000)
        val start = System.nanoTime()
        val r = importer.toMbtiles(f, "big", dest, RasterOptions(maxZoom = 11), {}, { false })
        println("576 Mpx reduced in ${(System.nanoTime() - start) / 1_000_000} ms")
        Mbtiles(dest).use { m -> m.requireImportable(r) }
    }

    @Test fun progressIsMonotonicFromZeroToOne() {
        val seen = ArrayList<Float>()
        convert("overviews", progress = { seen += it })
        assertTrue(seen.zipWithNext().all { (p, q) -> q >= p } && seen.all { it in 0f..1f })
        assertEquals(1f, seen.last())
        assertTrue(seen.size > 3)
    }

    @Test fun cancellingRemovesThePartialFileAndKeepsTheOld() {
        dest.writeText("old")
        var calls = 0
        rasterError(RasterError.CANCELLED) { convert("overviews", cancelled = { ++calls > 3 }) }
        assertEquals("old", dest.readText())
        assertEquals(emptyList<String>(), noLeftovers)
    }

    @Test fun exceptionFromACallbackPassesThroughAndCleansUp() {
        val thrown = runCatching { convert("overviews", progress = { if (it > 0.2f) throw IllegalStateException("stop") }) }.exceptionOrNull()
        assertTrue("$thrown", thrown is IllegalStateException)
        assertFalse(dest.exists())
        assertEquals(emptyList<String>(), noLeftovers)
    }

    @Test fun corruptTailLeavesNothing() {
        val cut = tmp.newFile("cut.tif").apply { writeBytes(fixture("raster/rgb_none.tif").readBytes()) }
        // The data comes after the directory in this fixture.
        cut.writeBytes(cut.readBytes().copyOf(cut.length().toInt() / 2))
        rasterError(RasterError.CORRUPT) { importer.toMbtiles(cut, "cut", dest, RasterOptions(), {}, { false }) }
        assertFalse(dest.exists())
        assertEquals(listOf("cut.tif"), noLeftovers)
    }

    @Test fun successReplacesAnOldFile() {
        dest.writeText("old")
        convert("rgb_none")
        Mbtiles(dest).use { assertTrue(it.tiles.isNotEmpty()) }
    }

    @Test fun tooManyTilesIsTyped() {
        // One strip per row claims 100 000 x 100 000 pixels of 1 m: over the output limit, found before any pixel is read.
        val e = rasterError(RasterError.TOO_LARGE) { importer.toMbtiles(GreyTiff.claim(tmp.newFile("huge.tif"), 100_000, 100_000), "huge", dest, RasterOptions(), {}, { false }) }
        assertTrue(e.detail, e.detail.contains("zoom"))
    }

    @Test fun footprintOutsideTheCrsIsTyped() {
        val f = GreyTiff.write(tmp.newFile("far.tif"), 16, 16, 10.0, east = 9.0e7) { _, _ -> 1 }
        rasterError(RasterError.CRS_UNSUPPORTED) { importer.toMbtiles(f, "far", dest, RasterOptions(), {}, { false }) }
    }

    @Test fun zoomIsCappedAt22() {
        val f = GreyTiff.write(tmp.newFile("fine.tif"), 64, 64, 0.001) { x, _ -> x * 4 }
        val r = importer.toMbtiles(f, "fine", dest, RasterOptions(), {}, { false })
        assertEquals(22, r.maxZoom)
    }

    @Test fun zoomFollowsThePixelSize() {
        for ((pixel, zoom) in listOf(10.0 to 14, 9.0 to 14, 4.8 to 15, 1.0 to 17, 0.1 to 21)) {
            val f = GreyTiff.write(tmp.newFile("z$zoom-$pixel.tif"), 64, 64, pixel) { x, _ -> x * 4 }
            val r = importer.toMbtiles(f, "z", dest, RasterOptions(), {}, { false })
            assertEquals("pixel $pixel", zoom, r.maxZoom)
            val mercator = 156543.033928 / (1 shl zoom)
            assertTrue("output pixel $mercator for $pixel", mercator <= pixel * 1.25 && abs(mercator) > pixel * 0.55)
        }
    }

    @Test fun warningsReachTheResult() {
        assertTrue(convert("multiband_grey").warnings.any { it.contains("first three") })
    }
}
