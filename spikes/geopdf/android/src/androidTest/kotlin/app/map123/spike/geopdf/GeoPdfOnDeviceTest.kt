package app.map123.spike.geopdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

/**
 * T3 gate harness (spike R-2). NOT run in the spike (no emulator on the build host).
 *  1. The georef parser runs unchanged on ART.
 *  2. PdfRenderer tile rendering: time and peak process memory (VmHWM) for an A1 page at 300 dpi.
 * Results go to logcat tag "GeoPdfSpike". Methods run in name order, lowest memory first,
 * because VmHWM only grows.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class GeoPdfOnDeviceTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().context
    private val tag = "GeoPdfSpike"

    private fun asset(name: String): File? {
        val out = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, name)
        if (!out.exists()) {
            try { ctx.assets.open(name).use { i -> out.outputStream().use { i.copyTo(it) } } } catch (_: Exception) { return null }
        }
        return out
    }

    private fun vmKb(key: String): Long =
        File("/proc/self/status").readLines().first { it.startsWith("$key:") }.split(Regex("\\s+"))[1].toLong()

    @Test
    fun a_parserOnArt() {
        val ogc = GeoPdfReader.read(asset("ogc.pdf")!!).ogc
        assertNotNull(ogc)
        val ll = ogc!!.transform.apply(Pt(0.0, 0.0))
        assertEquals(700000.0, ll.x, 1e-6); assertEquals(9312320.0, ll.y, 1e-6)
        assertEquals(32750, ogc.crs.epsg)
        val iso = GeoPdfReader.read(asset("iso.pdf")!!).iso
        assertNotNull(iso)
        assertEquals(4, iso!!.gcps.size)
        assertEquals(-6.14887909624942, iso.gcps[0].lat, 1e-12)
        assertEquals(32750, iso.crs.epsg)
        asset("CO_Boulder_20220325_TM_geo.pdf")?.let { f ->
            val t0 = System.nanoTime()
            val p = GeoPdfReader.read(f)
            Log.i(tag, "real GeoPDF parsed on device in ${(System.nanoTime() - t0) / 1_000_000} ms, ${p.georefs.size} frames")
            assertEquals(3, p.georefs.size)
        }
    }

    private fun bench(file: String, dpi: Int, tiles: Int = 6) {
        val f = asset(file)
        assumeTrue("$file not packaged", f != null)
        val hwm0 = vmKb("VmHWM")
        val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        PdfRenderer(pfd).use { r ->
            r.openPage(0).use { page ->
                // NB: Page.width/height are INT points. Georef math must use the parser's MediaBox.
                val s = dpi / 72f
                val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
                val times = ArrayList<Long>()
                val tilePt = 512 / s
                for (gy in 0 until tiles) for (gx in 0 until tiles) {
                    val x0 = (page.width - tilePt) * gx / (tiles - 1)
                    val y0 = (page.height - tilePt) * gy / (tiles - 1)
                    bmp.eraseColor(Color.WHITE) // PdfRenderer leaves the background transparent
                    val m = Matrix().apply { setScale(s, s); postTranslate(-x0 * s, -y0 * s) }
                    val t0 = System.nanoTime()
                    page.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    times += (System.nanoTime() - t0) / 1_000_000
                }
                bmp.recycle()
                times.sort()
                val hwm = vmKb("VmHWM")
                Log.i(tag, "$file tiles@$dpi: n=${times.size} median=${times[times.size / 2]} ms max=${times.last()} ms " +
                    "VmHWM=${hwm / 1024} MiB (+${(hwm - hwm0) / 1024} MiB) page=${page.width}x${page.height}pt")
                assertTrue("peak RSS over 256 MiB", hwm < 256 * 1024)
            }
        }
    }

    private fun overview(file: String) {
        val f = asset(file)
        assumeTrue("$file not packaged", f != null)
        val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        PdfRenderer(pfd).use { r ->
            r.openPage(0).use { page ->
                val s = 2048f / maxOf(page.width, page.height)
                val bmp = Bitmap.createBitmap((page.width * s).toInt(), (page.height * s).toInt(), Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                val t0 = System.nanoTime()
                page.render(bmp, null, Matrix().apply { setScale(s, s) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val ms = (System.nanoTime() - t0) / 1_000_000
                bmp.recycle()
                val hwm = vmKb("VmHWM")
                Log.i(tag, "$file overview 2048px: $ms ms VmHWM=${hwm / 1024} MiB")
                assertTrue("peak RSS over 256 MiB", hwm < 256 * 1024)
            }
        }
    }

    @Test fun b_rasterTiles300() = bench("a1_raster.pdf", 300)
    @Test fun c_rasterTiles75() = bench("a1_raster.pdf", 75)
    @Test fun d_realTiles300() = bench("CO_Boulder_20220325_TM_geo.pdf", 300)
    @Test fun e_realTiles75() = bench("CO_Boulder_20220325_TM_geo.pdf", 75)
    @Test fun f_rasterOverview() = overview("a1_raster.pdf")
    @Test fun g_realOverview() = overview("CO_Boulder_20220325_TM_geo.pdf")
}
