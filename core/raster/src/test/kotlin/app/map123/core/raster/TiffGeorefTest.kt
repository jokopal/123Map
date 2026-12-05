package app.map123.core.raster

import app.map123.core.raster.tiff.GeoTiffRef
import app.map123.core.raster.tiff.GeoTiff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TiffGeorefTest {
    private fun read(name: String, epsg: Int? = null): GeoRaster = GeoTiff.open(fixture("raster/$name.tif")).use { GeoTiffRef.locate(it, TestCrs, epsg) }

    private fun check(r: GeoRaster, epsg: Int, vararg gt: Double) {
        assertEquals(epsg, r.epsg)
        for ((px, py) in listOf(0.0 to 0.0, 64.0 to 0.0, 0.0 to 48.0, 64.0 to 48.0)) {
            assertEquals(gt[0] + px * gt[1] + py * gt[2], r.toCrs.x(px, py), 1e-6)
            assertEquals(gt[3] + px * gt[4] + py * gt[5], r.toCrs.y(px, py), 1e-6)
        }
    }

    private val utm = doubleArrayOf(700000.0, 10.0, 0.0, 9320000.0, 0.0, -10.0)

    @Test fun tiepointAndScale() = check(read("rgb_none"), 32750, *utm)
    @Test fun bigTiff() = check(read("rgb_bigtiff"), 32750, *utm)
    @Test fun bigEndian() = check(read("rgb_bigendian"), 32750, *utm)
    @Test fun geographic() = check(read("geo_4326"), 4326, 107.5, 0.001, 0.0, -6.8, 0.0, -0.001)
    @Test fun webMercator() = check(read("merc_3857"), 3857, 11967000.0, 5.0, 0.0, -760000.0, 0.0, -5.0)

    /** GDAL keeps the corner geotransform it was given; the file stores the centre of pixel (0, 0). */
    @Test fun pixelIsPoint() = check(read("geo_4326_point"), 4326, 107.5, 0.001, 0.0, -6.8, 0.0, -0.001)
    @Test fun modelTransformation() = check(read("rotated"), 32750, 700000.0, 8.0, 3.0, 9320000.0, 3.0, -8.0)
    @Test fun controlPoints() = check(read("gcps"), 32750, *utm)

    @Test fun userDefinedUtmIsRecognised() = check(read("custom_utm"), 32750, *utm)

    @Test fun noGeorefIsTyped() {
        rasterError(RasterError.NO_GEOREF) { read("no_georef") }
    }

    @Test fun missingCrsAsksForIt() {
        rasterError(RasterError.CRS_NEEDED) { read("no_crs") }
        check(read("no_crs", 32750), 32750, *utm)
    }

    @Test fun unknownCrsIsTypedWithItsCode() {
        assertTrue(rasterError(RasterError.CRS_UNSUPPORTED) { read("lambert") }.detail.contains("2154"))
        rasterError(RasterError.CRS_UNSUPPORTED) { read("no_crs", 2154) }
    }

    @Test fun chosenCrsWinsOverTheFile() = check(read("rgb_none", 32749), 32749, *utm)
}
