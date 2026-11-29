package app.map123.core.raster.pdf

import app.map123.core.raster.Mbtiles
import app.map123.core.raster.Pt
import app.map123.core.raster.RasterError
import app.map123.core.raster.RasterException
import app.map123.core.raster.RasterImporter
import app.map123.core.raster.RasterOptions
import app.map123.core.raster.TestCrs
import app.map123.core.raster.a
import app.map123.core.raster.argb
import app.map123.core.raster.assertColour
import app.map123.core.raster.fixture
import app.map123.core.raster.pdf.PdfBuilder.GPTS
import app.map123.core.raster.pdf.PdfBuilder.build
import app.map123.core.raster.pdf.PdfBuilder.catalog
import app.map123.core.raster.pdf.PdfBuilder.page
import app.map123.core.raster.pdf.PdfBuilder.viewport
import app.map123.core.raster.rasterError
import app.map123.core.raster.requireImportable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Georeferencing against the GDAL-written fixtures, and the page geometry with a fake renderer. */
@RunWith(RobolectricTestRunner::class)
class GeoPdfRasterTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dest by lazy { File(tmp.root, "out.mbtiles") }

    private fun choose(file: File, epsg: Int? = null): Triple<GeoRef, GeoPdfRaster.Place, List<String>> {
        val w = ArrayList<String>()
        val page = GeoPdfRaster.read(file, 0)
        val (f, p) = GeoPdfRaster.choose(page, TestCrs, epsg, w)
        return Triple(f, p, page.warnings + w)
    }

    private fun chooseCrafted(vp: String, epsg: Int? = null, more: String = "/MediaBox [0 0 100 100]") = choose(PdfBuilder.file(build(catalog + page(vp, more))), epsg)

    private fun checkBox(name: String, epsg: Int, x0: Double, y0: Double, x1: Double, y1: Double, tolerance: Double) {
        val (f, p, _) = choose(fixture("geopdf/$name.pdf"))
        assertEquals(name, epsg, p.epsg)
        val c = f.neatline.map { p.toCrs.apply(it) }
        for ((want, got) in listOf(x0 to c.minOf { it.x }, y0 to c.minOf { it.y }, x1 to c.maxOf { it.x }, y1 to c.maxOf { it.y })) assertEquals(name, want, got, tolerance)
    }

    /** The map area GDAL was given: 1024 x 768 pixels of 10 m, and 0.2 x 0.15 degrees. Tolerance: a tenth of a pixel. */
    @Test fun gdalFilesAreWhereGdalPutThem() {
        for (name in listOf("iso", "ogc", "iso_margin", "ogc_margin", "iso_dpi300", "ogc_dpi300", "both")) checkBox(name, 32750, 700000.0, 9312320.0, 710240.0, 9320000.0, 1.0)
        for (name in listOf("iso_4326", "ogc_4326")) checkBox(name, 4326, 107.5, -6.95, 107.7, -6.8, 0.00002)
    }

    @Test fun largestFrameIsUsedWhereverItIsAndTheOthersAreReported() {
        val inset = viewport("0 0 20 20", "-1 100 -2 100 -2 101 -1 101", more = "/Name (Inset)")
        val (f, _, warnings) = chooseCrafted("[$inset ${viewport("10 10 90 90", GPTS, more = "/Name (Utama)")} $inset]")
        assertEquals("Utama", f.name)
        assertEquals(2, warnings.count { it.contains("Inset") })
    }

    @Test fun esriBoxOrderIsKept() {
        // BBox written top first: the frame is upside down unless the order is kept.
        val (_, p, _) = chooseCrafted("[" + viewport("10 90 90 10", GPTS, lpts = "0 0 0 1 1 1 1 0") + "]")
        val top = p.toCrs.apply(Pt(10.0, 90.0))
        assertEquals(107.5, top.x, 1e-9)
        assertEquals(-6.8, top.y, 1e-9)
    }

    @Test fun brokenFrameIsReportedAndTheOtherUsed() {
        val (_, _, warnings) = chooseCrafted("[" + viewport("0 0 100 100", GPTS.replace("-6.8 107.5", "-6.8 /Foo")) + viewport("10 10 90 90", GPTS) + "]")
        assertTrue("$warnings", warnings.any { it.contains("GPTS") })
    }

    @Test fun noFrameIsTyped() {
        rasterError(RasterError.NO_GEOREF) { chooseCrafted("[]") }
        assertTrue(rasterError(RasterError.NO_GEOREF) { chooseCrafted("[" + viewport("0 0 100 100", "1 2 3 4") + "]") }.detail.contains("control points"))
    }

    @Test fun unknownCrsFallsBackToOneThatFits() {
        // Control points of a UTM 13N grid with an ESRI name only (as in USGS files).
        val corners = listOf(0.0 to 1.0, 0.0 to 0.0, 1.0 to 0.0, 1.0 to 1.0).map { (u, v) -> TestCrs.toWgs84(32613, 470000 + u * 10000, 4420000 + v * 13000)!! }
        val gpts = corners.joinToString(" ") { "${it.lat} ${it.lon}" }
        val (_, p, warnings) = chooseCrafted("[" + viewport("0 0 100 130", gpts, "/WKT (PROJCS[\"GCS North American 1983 UTM Zone 13N\\(Calculated\\)\"])") + "]")
        assertEquals(32613, p.epsg)
        assertTrue("$warnings", warnings.any { it.contains("32613") })
        // EPSG:26913 is not known either, but fits the same zone.
        assertEquals(32613, chooseCrafted("[" + viewport("0 0 100 130", gpts, "/EPSG 26913") + "]").second.epsg)
    }

    @Test fun crsThatFitsNothingIsTyped() {
        // A sheared grid is affine in no conformal CRS.
        val bent = "-6.8 107.5 -6.9 107.5 -6.9 107.6 -6.75 107.6"
        rasterError(RasterError.CRS_NEEDED) { chooseCrafted("[" + viewport("0 0 100 100", bent, "") + "]") }
        rasterError(RasterError.CRS_UNSUPPORTED) { chooseCrafted("[" + viewport("0 0 100 100", bent, "/EPSG 2154") + "]") }
        rasterError(RasterError.CRS_UNSUPPORTED) { chooseCrafted("[" + viewport("0 0 100 100", GPTS) + "]", epsg = 2154) }
    }

    @Test fun emptyNeatlineWarnsAndImportsThePage() {
        val vp = "[" + viewport("0 0 100 100", GPTS, measure = "/Bounds []") + "]"
        val r = GeoPdfRaster.open(PdfBuilder.file(build(catalog + page(vp))), RasterOptions(), TestCrs, Fake(100.0, 100.0))
        assertTrue("${r.warnings}", r.warnings.any { it.contains("outline") })
        assertEquals(listOf(0.0, 0.0, 417.0, 417.0), r.valid.toList())
    }

    // ---------------------------------------------------------------- page geometry

    /** Page whose colour tells the fraction of the displayed page: red to the right, green down. */
    private class Fake(override val width: Double, override val height: Double) : PdfPageRenderer, PdfRendererFactory {
        override fun open(file: File, page: Int): PdfPageRenderer = this
        override fun render(sx: Double, sy: Double, x: Int, y: Int, w: Int, h: Int, out: IntArray) {
            for (j in 0 until h) for (i in 0 until w) {
                val u = (x + i + 0.5) / (sx * width)
                val v = (y + j + 0.5) / (sy * height)
                out[j * w + i] = argb(255, (u * 250).toInt(), (v * 250).toInt(), 100)
            }
        }
        override fun close() = Unit
    }

    /**
     * Converts a page whose frame fills user space 20..120 x 30..80 (degrees: longitude 107.5 + x/1000, latitude
     * -6.8 + y/1000) and checks that the colour at positions inside is that of the displayed page there.
     * [display] = user space to fraction of the displayed page, as the PDF specification defines it.
     */
    private fun checkPage(attributes: String, size: Pair<Double, Double>, display: (Double, Double) -> Pair<Double, Double>) {
        fun deg(x: Double, y: Double) = "${-6.8 + y / 1000} ${107.5 + x / 1000}"
        val vp = "[" + viewport("20 30 120 80", listOf(deg(20.0, 80.0), deg(20.0, 30.0), deg(120.0, 30.0), deg(120.0, 80.0)).joinToString(" ")) + "]"
        val pdf = PdfBuilder.file(build(catalog + page(vp, attributes)))
        // PdfRenderer reports whole points.
        val fake = Fake(Math.floor(size.first), Math.floor(size.second))
        val r = RasterImporter(TestCrs, fake).toMbtiles(pdf, "p", dest, RasterOptions(maxZoom = 15), {}, { false })
        Mbtiles(dest).use { m ->
            m.requireImportable(r)
            for (x in 25..115 step 10) for (y in 35..75 step 10) {
                val (u, v) = display(x.toDouble(), y.toDouble())
                assertColour("$attributes $x,$y", argb(255, (u * 250).toInt(), (v * 250).toInt(), 100), m.colourAt(-6.8 + y / 1000.0, 107.5 + x / 1000.0, r.maxZoom), 2)
            }
            for ((x, y) in listOf(15.0 to 50.0, 125.0 to 50.0, 70.0 to 25.0, 70.0 to 85.0)) {
                assertEquals("outside the neatline", 0, a(m.colourAt(-6.8 + y / 1000, 107.5 + x / 1000, r.maxZoom)))
            }
        }
    }

    @Test fun plainPage() = checkPage("/MediaBox [0 0 150.6 100.4]", 150.6 to 100.4) { x, y -> x / 150.6 to 1 - y / 100.4 }
    @Test fun rotate90() = checkPage("/MediaBox [0 0 150.6 100.4] /Rotate 90", 100.4 to 150.6) { x, y -> y / 100.4 to x / 150.6 }
    @Test fun rotate180() = checkPage("/MediaBox [0 0 150.6 100.4] /Rotate 180", 150.6 to 100.4) { x, y -> 1 - x / 150.6 to y / 100.4 }
    @Test fun rotate270() = checkPage("/MediaBox [0 0 150.6 100.4] /Rotate -90", 100.4 to 150.6) { x, y -> 1 - y / 100.4 to 1 - x / 150.6 }
    @Test fun cropBox() = checkPage("/MediaBox [0 0 200 200] /CropBox [10 20 130 90]", 120.0 to 70.0) { x, y -> (x - 10) / 120 to (90 - y) / 70 }
    @Test fun cropBoxLargerThanMediaBox() = checkPage("/MediaBox [10 20 130 90] /CropBox [0 0 500 500]", 120.0 to 70.0) { x, y -> (x - 10) / 120 to (90 - y) / 70 }
    @Test fun cropBoxRotated() = checkPage("/MediaBox [0 0 200 200] /CropBox [10 20 130 90] /Rotate 90", 70.0 to 120.0) { x, y -> (y - 20) / 70 to (x - 10) / 120 }
    @Test fun userUnit() = checkPage("/MediaBox [0 0 150.6 100.4] /UserUnit 2", 150.6 to 100.4) { x, y -> x / 150.6 to 1 - y / 100.4 }

    @Test fun userUnitRaisesTheResolution() {
        fun side(more: String) = GeoPdfRaster.open(PdfBuilder.file(build(catalog + page(PdfBuilder.goodVp, more))), RasterOptions(), TestCrs, Fake(100.0, 100.0)).source.levels[0].width
        assertEquals(417, side("/MediaBox [0 0 100 100]"))
        assertEquals(833, side("/MediaBox [0 0 100 100] /UserUnit 2"))
        assertEquals("capped", 16384, side("/MediaBox [0 0 14400 14400]"))
        assertEquals("nonsense", 417, side("/MediaBox [0 0 100 100] /UserUnit -5"))
    }

    @Test fun neatlinePolygonClips() {
        // A triangle: lower left half of the frame.
        val vp = "[" + viewport("0 0 100 100", GPTS, measure = "/Bounds [0 0 0 1 1 0]") + "]"
        val r = RasterImporter(TestCrs, Fake(100.0, 100.0)).toMbtiles(PdfBuilder.file(build(catalog + page(vp))), "p", dest, RasterOptions(), {}, { false })
        Mbtiles(dest).use { m ->
            assertEquals(255, a(m.colourAt(-6.87, 107.52, r.maxZoom)))
            assertEquals(0, a(m.colourAt(-6.83, 107.58, r.maxZoom)))
        }
    }

    @Test fun blocksAreDrawnOnceWhileCachedAndStayBounded() {
        var pixels = 0L
        var largest = 0
        val fake = object : PdfPageRenderer {
            override val width = 2000.0
            override val height = 1500.0
            override fun render(sx: Double, sy: Double, x: Int, y: Int, w: Int, h: Int, out: IntArray) {
                pixels += w.toLong() * h
                largest = maxOf(largest, w * h)
                out.fill(-1)
            }
            override fun close() = Unit
        }
        val vp = "[" + viewport("0 0 2000 1500", GPTS) + "]"
        RasterImporter(TestCrs) { _, _ -> fake }.toMbtiles(PdfBuilder.file(build(catalog + page(vp, "/MediaBox [0 0 2000 1500]"))), "p", dest, RasterOptions(maxZoom = 14), {}, { false })
        assertTrue("$largest", largest <= 512 * 512)
        // The level below the chosen resolution, not the 8333 x 6250 page.
        assertTrue("$pixels", pixels < 4L * 2100 * 1600)
    }

    @Test fun rendererFailureIsTyped() {
        val broken = object : PdfPageRenderer {
            override val width = 100.0
            override val height = 100.0
            override fun render(sx: Double, sy: Double, x: Int, y: Int, w: Int, h: Int, out: IntArray) = throw IllegalStateException("native")
            override fun close() = Unit
        }
        rasterError(RasterError.CORRUPT) { RasterImporter(TestCrs) { _, _ -> broken }.toMbtiles(PdfBuilder.file(build(catalog + page(PdfBuilder.goodVp))), "p", dest, RasterOptions(), {}, { false }) }
        assertTrue(!dest.exists())
        val e = runCatching { RasterImporter(TestCrs) { _, _ -> throw RasterException(RasterError.ENCRYPTED) }.toMbtiles(PdfBuilder.file(build(catalog + page(PdfBuilder.goodVp))), "p", dest, RasterOptions(), {}, { false }) }.exceptionOrNull()
        assertEquals(RasterError.ENCRYPTED, (e as RasterException).error)
    }
}
