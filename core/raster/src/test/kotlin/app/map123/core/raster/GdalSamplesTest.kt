package app.map123.core.raster

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Converts the samples of scripts/verify-raster.sh, which then compares the output with GDAL. */
@RunWith(RobolectricTestRunner::class)
class GdalSamplesTest {
    @Test fun convertSamples() {
        val dir = System.getenv("RASTER_SAMPLES")?.let { File(it) }
        assumeTrue("run scripts/verify-raster.sh", dir != null)
        val samples = dir!!.listFiles { f -> f.extension == "tif" }!!.sorted()
        assertTrue("no samples in $dir", samples.isNotEmpty())
        val importer = RasterImporter(TestCrs)
        fun convert(f: File, dest: String, options: RasterOptions) {
            val start = System.nanoTime()
            val r = importer.toMbtiles(f, f.nameWithoutExtension, File(dir, dest), options, {}, { false })
            println("$dest: zoom ${r.minZoom}..${r.maxZoom}, ${(System.nanoTime() - start) / 1_000_000} ms, ${r.warnings}")
        }
        for (f in samples) {
            convert(f, f.nameWithoutExtension + ".mbtiles", RasterOptions())
            // Zoomed out: the COG through its overviews, the plain strips by averaging.
            if (f.nameWithoutExtension in setOf("cog", "none_strip", "nodata")) convert(f, f.nameWithoutExtension + "__reduced.mbtiles", RasterOptions(maxZoom = 14))
        }
    }
}
