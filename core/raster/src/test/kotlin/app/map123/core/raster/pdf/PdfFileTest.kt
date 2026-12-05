package app.map123.core.raster.pdf

import app.map123.core.raster.RasterError
import app.map123.core.raster.TestCrs
import app.map123.core.raster.fixture
import app.map123.core.raster.pdf.PdfBuilder.GPTS
import app.map123.core.raster.pdf.PdfBuilder.b
import app.map123.core.raster.pdf.PdfBuilder.breakStartxref
import app.map123.core.raster.pdf.PdfBuilder.build
import app.map123.core.raster.pdf.PdfBuilder.catalog
import app.map123.core.raster.pdf.PdfBuilder.classic
import app.map123.core.raster.pdf.PdfBuilder.deflate
import app.map123.core.raster.pdf.PdfBuilder.goodVp
import app.map123.core.raster.pdf.PdfBuilder.page
import app.map123.core.raster.pdf.PdfBuilder.stream
import app.map123.core.raster.pdf.PdfBuilder.update
import app.map123.core.raster.pdf.PdfBuilder.viewport
import app.map123.core.raster.rasterError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

/** PDF structure: updates, recovery, and malformed input that must end in [PdfException] (never an Error or a hang). */
class PdfFileTest {
    private fun read(pdf: ByteArray): GeoPage = PdfFile.of(pdf).use { GeoPdfReader.read(it, 0) }
    private fun iso(p: GeoPage) = p.frames.filterIsInstance<GeoRef.Iso32000>().single()
    private fun lat(p: GeoPage) = iso(p).gcps[0].lat
    private fun vpAt(lat: Int) = "[" + viewport("0 0 100 100", GPTS.replace("-6.8 ", "-6.$lat ")) + "]"
    private fun fails(pdf: ByteArray): PdfException = assertThrows(PdfException::class.java) { read(pdf) }

    @Test fun xrefStreamAndClassicTable() {
        assertEquals(-6.8, lat(read(build(catalog + page(goodVp)))), 0.0)
        assertEquals(-6.8, lat(read(classic(catalog + page(goodVp)))), 0.0)
    }

    @Test fun newestRevisionWins() {
        val old = classic(catalog + page(vpAt(5)))
        assertEquals(-6.7, lat(read(update(old, mapOf(page(vpAt(7)))))), 0.0)
        assertEquals("after a rebuild too", -6.7, lat(read(breakStartxref(update(old, mapOf(page(vpAt(7))))))), 0.0)
    }

    /** An update that frees an object hides its older definition. */
    @Test fun freeEntryHidesTheOldObject() {
        val base = classic(catalog + page("5 0 R") + (5 to b(goodVp)))
        assertEquals(1, read(base).frames.size)
        assertEquals(0, read(update(base, emptyMap(), freed = listOf(5))).frames.size)
    }

    /** A hybrid file lists the objects of its /XRefStm as free in the table. */
    @Test fun hybridFileIsNotHiddenByItsOwnFreeEntries() {
        val objs = catalog + page("5 0 R") + (4 to stream("/Type /ObjStm /N 1 /First 4", b("5 0 $goodVp")))
        val withStream = build(objs, inStream = mapOf(5 to (4 to 0)))
        val hybrid = update(withStream, mapOf(page("5 0 R")), prev = PdfBuilder.startxref(withStream), freed = listOf(5), xrefStm = PdfBuilder.startxref(withStream))
        assertEquals(1, read(hybrid).frames.size)
    }

    @Test fun rebuildTakesTheLastDefinitionWhereverItIs() {
        fun objStm(vp: String) = stream("/Type /ObjStm /N 1 /First 4", b("5 0 $vp"))
        val one = classic(catalog + page("5 0 R") + (5 to b(vpAt(5))))
        // Direct first, then in an object stream.
        assertEquals(-6.7, lat(read(breakStartxref(one + b("6 0 obj\n") + objStm(vpAt(7)) + b("\nendobj\nstartxref\n1\n%%EOF\n")))), 0.0)
        // Object stream first, then direct.
        val two = b("%PDF-1.7\n6 0 obj\n") + objStm(vpAt(7)) + b("\nendobj\n") + classic(catalog + page("5 0 R") + (5 to b(vpAt(5))))
        assertEquals(-6.5, lat(read(breakStartxref(two))), 0.0)
        // Two object streams: the later one.
        val three = classic(catalog + page("5 0 R")) + b("6 0 obj\n") + objStm(vpAt(5)) + b("\nendobj\n7 0 obj\n") + objStm(vpAt(7)) + b("\nendobj\nstartxref\n1\n%%EOF\n")
        assertEquals(-6.7, lat(read(breakStartxref(three))), 0.0)
    }

    @Test fun rebuildKeepsTheTrailerThatHasARoot() {
        // Object 9 looks like a second catalog, so the trailer decides.
        val pdf = classic(catalog + page(goodVp) + (9 to b("<< /Type /Catalog >>"))) + b("trailer\n<< /Size 3 >>\nstartxref\n1\n%%EOF\n")
        assertEquals(1, read(breakStartxref(pdf)).frames.size)
    }

    /** A stream that contains PDF text (an attached PDF) must not supply objects. */
    @Test fun rebuildDoesNotLookInsideStreams() {
        val attached = b("3 0 obj\n<< /Type /Page /MediaBox [0 0 1 1] >>\nendobj\ntrailer << /Root 9 0 R >>\n")
        val pdf = classic(catalog + page(goodVp) + (8 to stream("/Type /EmbeddedFile", attached)))
        assertEquals(-6.8, lat(read(breakStartxref(pdf))), 0.0)
    }

    @Test fun junkBeforeTheHeader() {
        val f = fixture("geopdf/iso.pdf").readBytes()
        assertEquals(iso(read(f)).gcps, iso(read(ByteArray(1000) { 88 } + f)).gcps)
    }

    @Test fun brokenStartxrefOfRealWriters() {
        for (name in listOf("iso", "ogc", "both", "iso_4326")) {
            val f = fixture("geopdf/$name.pdf").readBytes()
            PdfFile.of(breakStartxref(f)).use { pdf ->
                assertTrue(pdf.reconstructed)
                assertEquals(name, read(f).frames.size, GeoPdfReader.read(pdf, 0).frames.size)
            }
        }
    }

    /** The table parses and leads to the pages, only the page offset is stale. */
    @Test fun staleOffsetRebuildsOnFirstUse() {
        val s = String(classic(catalog + page(goodVp)), Charsets.ISO_8859_1)
        val good = Regex("\n3 1\n(\\d{10})").find(s)!!.groupValues[1]
        val stale = b(s.replace("\n3 1\n$good", "\n3 1\n0000000012"))
        PdfFile.of(stale).use { pdf ->
            assertFalse(pdf.reconstructed)
            assertEquals(1, GeoPdfReader.read(pdf, 0).frames.size)
            assertTrue(pdf.reconstructed)
        }
    }

    @Test fun encryptedIsTyped() {
        val pdf = classic(catalog + page(goodVp), "/Root 1 0 R /Encrypt << /Filter /Standard >>")
        assertThrows(PdfEncryptedException::class.java) { read(pdf) }
        assertThrows(PdfEncryptedException::class.java) { read(breakStartxref(pdf)) }
        rasterError(RasterError.ENCRYPTED) { GeoPdfRaster.read(PdfBuilder.file(pdf), 0) }
    }

    /** The trailer found first has no /Encrypt, the one found by the rebuild has. */
    @Test fun encryptIsCheckedAgainAfterARebuild() {
        val s = String(classic(catalog + page(goodVp)), Charsets.ISO_8859_1)
        val good = Regex("\n3 1\n(\\d{10})").find(s)!!.groupValues[1]
        val stale = b(s.replace("\n3 1\n$good", "\n3 1\n0000000012")) + b("trailer\n<< /Root 1 0 R /Encrypt << /Filter /Standard >> >>\nstartxref\n${PdfBuilder.startxref(b(s))}\n%%EOF\n")
        val pdf = PdfFile.of(stale)
        assertThrows(PdfEncryptedException::class.java) { GeoPdfReader.read(pdf, 0) }
    }

    // ---------------------------------------------------------------- limits

    /** A 6 MiB object stream in a file of a few KB is legitimate. */
    @Test fun smallFileWithALargeObjectStream() {
        val body = deflate(b("5 0 $goodVp"), ByteArray(6 shl 20) { 32 })
        assertEquals(1, read(build(catalog + page("5 0 R") + (4 to stream("/Type /ObjStm /N 1 /First 4 /Filter /FlateDecode", body)), mapOf(5 to (4 to 0)))).frames.size)
    }

    /** Decoded bytes of an abandoned xref chain do not count against the rebuild. */
    @Test fun rebuildStartsWithAFreshDecodeBudget() {
        val zeros = deflate(ByteArray(7 shl 20))
        var pdf = classic(catalog + page("5 0 R") + (4 to stream("/Type /ObjStm /N 1 /First 4 /Filter /FlateDecode", deflate(b("5 0 $goodVp"), ByteArray(6 shl 20) { 32 }))))
        var prev = 5 // not an xref: breaks the chain at its end
        for (i in 0 until 4) {
            val at = pdf.size
            pdf += b("${10 + i} 0 obj\n") + stream("/Type /XRef /Size 1 /W [1 4 2] /Index [0 0] /Filter /FlateDecode /Prev $prev /Root 1 0 R", zeros) + b("\nendobj\n")
            prev = at
        }
        pdf += b("startxref\n$prev\n%%EOF\n")
        PdfFile.of(pdf).use {
            assertTrue(it.reconstructed)
            assertEquals(1, GeoPdfReader.read(it, 0).frames.size)
        }
    }

    @Test fun zipBomb() {
        val bomb = deflate(b("5 0 [ ]"), *Array(100) { ByteArray(1 shl 20) })
        assertTrue(fails(build(catalog + page("5 0 R") + (4 to stream("/Type /ObjStm /N 1 /First 4 /Filter /FlateDecode", bomb)), mapOf(5 to (4 to 0)))).message!!.contains("exceeds"))
    }

    @Test fun selfReferencingObjectStream() {
        fails(build(catalog + page("5 0 R") + (4 to stream("/Type /ObjStm /N 1 /First 4", b("5 0 [ ]"))), mapOf(4 to (4 to 0), 5 to (4 to 0))))
    }

    @Test fun hugeObjectStreamCount() {
        assertTrue(fails(build(catalog + page("5 0 R") + (4 to stream("/Type /ObjStm /N 2000000000 /First 4", b("5 0 [ ]"))), mapOf(5 to (4 to 0)))).message!!.contains("/N"))
    }

    @Test fun deepNesting() {
        assertTrue(fails(build(catalog + page("5 0 R") + (5 to b("[".repeat(10_000) + "]".repeat(10_000))))).message!!.contains("nesting"))
    }

    @Test fun hugeArray() {
        assertTrue(fails(build(catalog + page("5 0 R") + (5 to b("[" + "0 ".repeat(3_000_000) + "]")))).message!!.contains("parts"))
    }

    @Test(timeout = 20_000)
    fun manyUnterminatedStringsDoNotHang() {
        fails(b("%PDF-1.4\n" + "1 0 obj (".repeat(400_000)))
        fails(b("%PDF-1.4\n" + "1 0 obj << /Length 2 0 R >> stream\n".repeat(200_000)))
    }

    @Test fun xrefStreamWithBadWidthsRecovers() {
        PdfFile.of(build(catalog + page(goodVp), wDict = "[1 4]")).use {
            assertTrue(it.reconstructed)
            assertEquals(1, GeoPdfReader.read(it, 0).frames.size)
        }
    }

    @Test fun brokenStructureIsTyped() {
        fails(b("hello world, not a pdf"))
        fails(build(mapOf(1 to b("<< /Foo 1 >>")), wDict = "[1 4]"))
        fails(build(mapOf(1 to b("<< /Type /Catalog /Pages 2 0 R >>"), 2 to b("<< /Type /Pages /Kids 7 /Count 1 >>"))))
        assertTrue(read(build(catalog + page("99999999999999999999 0 R"))).frames.isEmpty())
        rasterError(RasterError.CORRUPT) { GeoPdfRaster.read(PdfBuilder.file(build(catalog + page(goodVp))), 7) }
        rasterError(RasterError.CORRUPT) { GeoPdfRaster.read(PdfBuilder.file(b("%PDF-1.4 nothing else")), 0) }
    }

    /** Random damage to every fixture and to crafted files: a georef, or a PdfException. */
    @Test(timeout = 300_000)
    fun fuzz() {
        val corpus = listOf("iso", "ogc", "iso_margin", "ogc_margin", "both", "iso_4326", "ogc_4326").map { fixture("geopdf/$it.pdf").readBytes() } + listOf(
            build(catalog + page("5 0 R") + (4 to stream("/Type /ObjStm /N 1 /First 4 /Filter /FlateDecode", deflate(b("5 0 $goodVp")))), mapOf(5 to (4 to 0))),
            update(classic(catalog + page(vpAt(5))), mapOf(page(goodVp)), freed = listOf(9)),
        )
        val random = Random(2)
        val words = listOf("obj", "endobj", "stream", "endstream", "xref", "trailer", "startxref", "/Length 99999999", "/Prev 10", "/Kids", "<<", ">>", "[", "]", "(", "9999999999 0 R", "3 0 R", "/Filter /FlateDecode", "/Encrypt 1 0 R")
        var read = 0
        var total = 0
        for (good in corpus) repeat(400) {
            val bad = if (random.nextInt(5) == 0) good.copyOf(random.nextInt(good.size) + 1) else good.copyOf()
            repeat(1 + random.nextInt(6)) {
                val at = random.nextInt(bad.size)
                if (random.nextBoolean()) bad[at] = random.nextInt(256).toByte()
                else b(words[random.nextInt(words.size)]).forEachIndexed { i, v -> if (at + i < bad.size) bad[at + i] = v }
            }
            total++
            try {
                read(bad)
                read++
            } catch (_: PdfException) {
            }
        }
        println("fuzz: $read of $total damaged files still readable")
        assertTrue(read > total / 4)
    }

    /** The real USGS file of the spike, when it is there (not committed: 47 MB). */
    @Test fun realFile() {
        val f = System.getenv("GEOPDF_REAL")?.let { File(it) }
        org.junit.Assume.assumeTrue(f != null && f.exists())
        val good = PdfFile.open(f!!).use { GeoPdfReader.read(it, 0) }
        assertEquals(3, good.frames.size)
        // gdalinfo of that file: corner of the 4.064 m grid and the neatline (spikes/geopdf/data/real).
        val (main, place) = GeoPdfRaster.choose(good, TestCrs, null, ArrayList())
        assertEquals(32613, place.epsg)
        val neat = main.neatline.map { place.toCrs.apply(it) }
        for ((x, y) in listOf(466105.881186 to 4425900.298687, 466106.186847 to 4443167.751684, 480581.560540 to 4443167.598706, 480580.992121 to 4425900.847512)) {
            val d = neat.minOf { Math.hypot(it.x - x, it.y - y) }
            assertTrue("$x,$y: $d m", d < 1.0)
        }
        val rebuilt = PdfFile.of(breakStartxref(f.readBytes())).use { GeoPdfReader.read(it, 0) }
        assertEquals(good.frames.map { it.area }, rebuilt.frames.map { it.area })
    }
}
