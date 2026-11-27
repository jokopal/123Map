package app.map123.spike.geopdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Broken-xref recovery: same georef must come out of the full-scan reconstruction. */
class RobustnessTest {
    private val data = File(System.getProperty("geopdf.data") ?: "../data")

    private fun breakStartxref(bytes: ByteArray): ByteArray {
        val s = String(bytes, Charsets.ISO_8859_1)
        val i = s.lastIndexOf("startxref")
        val j = s.indexOf("%%EOF", i)
        val broken = s.substring(0, i) + "startxref\n999999999\n" + s.substring(j)
        return broken.toByteArray(Charsets.ISO_8859_1)
    }

    private fun check(f: File) {
        val good = GeoPdfReader.read(f)
        PdfFile.of(breakStartxref(f.readBytes())).use { pdf ->
            val bad = GeoPdfReader.read(pdf)
            assertTrue("${f.name}: reconstruction path not taken", pdf.reconstructed)
            assertEquals("${f.name}: georef count", good.georefs.size, bad.georefs.size)
            good.iso?.let { assertEquals(it.gcps, bad.iso!!.gcps) }
            good.ogc?.let { assertEquals(it.ctm, bad.ogc!!.ctm) }
            println("${f.name}: reconstructed OK (${bad.georefs.size} georef)")
        }
    }

    @Test fun isoClassicXref() = check(File(data, "synthetic/iso.pdf"))
    @Test fun ogcClassicXref() = check(File(data, "synthetic/ogc.pdf"))

    /** Real file: xref streams + object streams + linearization, found only by scanning. */
    @Test fun realXrefStreamsAndObjectStreams() {
        val f = File(data, "real").listFiles { x -> x.name.endsWith(".pdf") }?.firstOrNull()
        assumeTrue("real GeoPDF not downloaded (run.sh fetch-real)", f != null)
        val t0 = System.nanoTime()
        check(f!!)
        println("  full-scan reconstruction of ${f.length() / 1_000_000} MB: ${(System.nanoTime() - t0) / 1_000_000} ms")
    }

    @Test fun notAPdf() {
        val r = runCatching { PdfFile.of("hello world, not a pdf".toByteArray()) }
        assertTrue(r.isFailure)
    }
}
