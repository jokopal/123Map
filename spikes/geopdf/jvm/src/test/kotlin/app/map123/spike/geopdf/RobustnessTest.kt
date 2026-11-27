package app.map123.spike.geopdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater

/**
 * Malformed input must end in a clear PdfException (or a recovered read), never an Error, crash or hang.
 * Also covers broken-xref recovery: the same georef must come out of the full-scan reconstruction.
 */
class RobustnessTest {
    private val data = File(System.getProperty("geopdf.data") ?: "../data")
    private val iso = Charsets.ISO_8859_1

    // ---------------------------------------------------------------- broken xref / offsets

    private fun breakStartxref(bytes: ByteArray): ByteArray {
        val s = String(bytes, iso)
        val i = s.lastIndexOf("startxref")
        val j = s.indexOf("%%EOF", i)
        return (s.substring(0, i) + "startxref\n999999999\n" + s.substring(j)).toByteArray(iso)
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
        assertThrows(PdfException::class.java) { PdfFile.of("hello world, not a pdf".toByteArray()) }
    }

    private fun assertSameCorners(orig: GeoPage, got: GeoPage) {
        val a = orig.iso!!; val b = got.iso!!
        assertEquals(a.gcps, b.gcps)
        assertEquals(a.neatline, b.neatline)
        assertEquals(orig.mediaBox.toList(), got.mediaBox.toList())
    }

    /** Junk before %PDF shifts every offset (startxref included). Corners must still equal the original. */
    @Test fun junkPrefixBeforeHeader() {
        val f = File(data, "synthetic/iso.pdf")
        val junk = ByteArray(1000) { 'X'.code.toByte() }
        PdfFile.of(junk + f.readBytes()).use { pdf ->
            assertSameCorners(GeoPdfReader.read(f), GeoPdfReader.read(pdf))
            assertTrue(pdf.reconstructed)
        }
    }

    /** xref table itself is found (startxref patched) but every object offset is stale -> lazy rebuild on first lookup. */
    @Test fun staleObjectOffsetsTriggerLazyReconstruction() {
        val f = File(data, "synthetic/iso.pdf")
        val s = String(f.readBytes(), iso)
        val hdrEnd = s.indexOf('\n', s.indexOf('\n') + 1) + 1 // after "%PDF-1.6\n%....\n"
        val junk = "X".repeat(500) + "\n"
        var t = s.substring(0, hdrEnd) + junk + s.substring(hdrEnd)
        val i = t.lastIndexOf("startxref")
        val old = Regex("startxref\\s+(\\d+)").find(t, i)!!.groupValues[1].toInt()
        t = t.substring(0, i) + "startxref\n${old + junk.length}\n%%EOF\n"
        PdfFile.of(t.toByteArray(iso)).use { pdf ->
            assertTrue("xref should parse; rebuild must be lazy", !pdf.reconstructed)
            assertSameCorners(GeoPdfReader.read(f), GeoPdfReader.read(pdf))
            assertTrue("lazy reconstruction expected", pdf.reconstructed)
        }
    }

    // ---------------------------------------------------------------- crafted malformed files

    private fun b(s: String) = s.toByteArray(iso)
    private fun stream(dict: String, body: ByteArray) = b("<< $dict /Length ${body.size} >>\nstream\n") + body + b("\nendstream")

    private val catalog = mapOf(
        1 to b("<< /Type /Catalog /Pages 2 0 R >>"),
        2 to b("<< /Type /Pages /Kids [3 0 R] /Count 1 >>"),
    )
    private fun page(vp: String) = 3 to b("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 100 100] /VP $vp >>")
    private val goodVp = "[<< /Type /Viewport /BBox [0 0 100 100] /Measure << /Type /Measure /Subtype /GEO " +
        "/GPTS [-6.8 107.5 -6.9 107.5 -6.9 107.6 -6.8 107.6] /LPTS [0 1 0 0 1 0 1 1] /GCS << /Type /GEOGCS /EPSG 4326 >> >> >>]"

    /**
     * Builds a PDF with an uncompressed xref stream. [inStream] adds type-2 entries (object -> (ObjStm, index));
     * [wDict] overrides the /W array written in the dictionary (the data always uses W [1 4 2]).
     */
    private fun build(objs: Map<Int, ByteArray>, inStream: Map<Int, Pair<Int, Int>> = emptyMap(), wDict: String = "[1 4 2]"): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(b("%PDF-1.7\n%âãÏÓ\n"))
        val off = HashMap<Int, Int>()
        for ((n, body) in objs.toSortedMap()) {
            off[n] = out.size()
            out.write(b("$n 0 obj\n")); out.write(body); out.write(b("\nendobj\n"))
        }
        val x = maxOf(objs.keys.maxOrNull() ?: 0, inStream.keys.maxOrNull() ?: 0) + 1
        off[x] = out.size()
        val rows = ByteArrayOutputStream()
        fun row(t: Int, f2: Int, f3: Int) {
            rows.write(t); for (k in 3 downTo 0) rows.write((f2 shr (8 * k)) and 0xFF); rows.write((f3 shr 8) and 0xFF); rows.write(f3 and 0xFF)
        }
        for (n in 0..x) {
            val ins = inStream[n]
            when {
                ins != null -> row(2, ins.first, ins.second)
                off[n] != null -> row(1, off[n]!!, 0)
                else -> row(0, 0, 0)
            }
        }
        out.write(b("$x 0 obj\n"))
        out.write(stream("/Type /XRef /Size ${x + 1} /W $wDict /Root 1 0 R", rows.toByteArray()))
        out.write(b("\nendobj\nstartxref\n${off[x]}\n%%EOF\n"))
        return out.toByteArray()
    }

    private fun readCrafted(bytes: ByteArray): GeoPage = PdfFile.of(bytes).use { GeoPdfReader.read(it) }

    @Test fun builderSanity() {
        PdfFile.of(build(catalog + page(goodVp))).use { pdf ->
            val p = GeoPdfReader.read(pdf)
            assertTrue("crafted file should parse through its xref stream", !pdf.reconstructed)
            assertNotNull(p.iso)
            assertEquals(4, p.iso!!.gcps.size)
        }
    }

    /** ObjStm 4's own xref entry points into itself: was StackOverflowError. */
    @Test fun selfReferencingObjectStream() {
        val objs = catalog + page("5 0 R") + (4 to stream("/Type /ObjStm /N 1 /First 4", b("5 0 [ ]")))
        val e = assertThrows(PdfException::class.java) { readCrafted(build(objs, inStream = mapOf(4 to (4 to 0), 5 to (4 to 0)))) }
        println("self-referencing ObjStm -> ${e.message}")
    }

    /** /N = 2e9: was OutOfMemoryError from IntArray(2*n). */
    @Test fun hugeObjStmN() {
        val objs = catalog + page("5 0 R") + (4 to stream("/Type /ObjStm /N 2000000000 /First 4", b("5 0 [ ]")))
        val e = assertThrows(PdfException::class.java) { readCrafted(build(objs, inStream = mapOf(5 to (4 to 0)))) }
        assertTrue(e.message!!, e.message!!.contains("/N"))
        println("huge /N -> ${e.message}")
    }

    /** ~100 MB of zeros deflated to ~100 KB inside an ObjStm: was unbounded heap growth. */
    @Test fun zipBombStream() {
        val def = Deflater(Deflater.BEST_COMPRESSION)
        val comp = ByteArrayOutputStream()
        val buf = ByteArray(1 shl 16)
        fun feed(input: ByteArray) {
            def.setInput(input)
            while (!def.needsInput()) { val n = def.deflate(buf); comp.write(buf, 0, n) }
        }
        feed(b("5 0 [ ]"))
        val zeros = ByteArray(1 shl 20)
        repeat(100) { feed(zeros) }
        def.finish()
        while (!def.finished()) { val n = def.deflate(buf); comp.write(buf, 0, n) }
        def.end()
        val objs = catalog + page("5 0 R") + (4 to stream("/Type /ObjStm /N 1 /First 4 /Filter /FlateDecode", comp.toByteArray()))
        val e = assertThrows(PdfException::class.java) { readCrafted(build(objs, inStream = mapOf(5 to (4 to 0)))) }
        assertTrue(e.message!!, e.message!!.contains("exceeds"))
        println("zip bomb (${comp.size() / 1024} KB compressed) -> ${e.message}")
    }

    /** 10 000 nested arrays: was StackOverflowError in readObject. */
    @Test fun deeplyNestedArray() {
        val deep = "[".repeat(10_000) + "]".repeat(10_000)
        val objs = catalog + page("5 0 R") + (5 to b(deep))
        val e = assertThrows(PdfException::class.java) { readCrafted(build(objs)) }
        assertTrue(e.message!!, e.message!!.contains("nesting"))
        println("10k-deep array -> ${e.message}")
    }

    /** A non-number inside /GPTS: the frame is skipped with a clear warning, no exception, no bogus georef. */
    @Test fun badTypedGpts() {
        val p = readCrafted(build(catalog + page(goodVp.replace("[-6.8 107.5", "[-6.8 /Foo"))))
        assertNull(p.iso)
        assertTrue(p.warnings.toString(), p.warnings.any { it.contains("GPTS") })
        println("bad /GPTS -> warnings ${p.warnings}")
    }

    /** /W with 2 entries: was IndexOutOfBounds. Now rejected as a bad xref and recovered by the full scan. */
    @Test fun xrefStreamWithTwoWEntries() {
        PdfFile.of(build(catalog + page(goodVp), wDict = "[1 4]")).use { pdf ->
            val p = GeoPdfReader.read(pdf)
            assertTrue("bad /W must force reconstruction", pdf.reconstructed)
            assertNotNull(p.iso)
        }
    }

    /** /W with 2 entries and no usable catalog behind /Root: clear PdfException when reading. */
    @Test fun xrefStreamWithTwoWEntriesUnrecoverable() {
        val objs = mapOf(1 to b("<< /Foo 1 >>"))
        val e = assertThrows(PdfException::class.java) { readCrafted(build(objs, wDict = "[1 4]")) }
        println("bad /W, no catalog -> ${e.message}")
    }

    /** Huge digit runs used to throw NumberFormatException from toInt(). */
    @Test fun hugeDigitRunInReference() {
        val p = readCrafted(build(catalog + page("99999999999999999999 0 R")))
        assertTrue(p.georefs.isEmpty())
    }

    /** /Kids not an array: was ClassCastException. */
    @Test fun kidsNotAnArray() {
        val objs = mapOf(1 to b("<< /Type /Catalog /Pages 2 0 R >>"), 2 to b("<< /Type /Pages /Kids 7 /Count 1 >>"))
        val e = assertThrows(PdfException::class.java) { readCrafted(build(objs)) }
        println("bad /Kids -> ${e.message}")
    }
}
