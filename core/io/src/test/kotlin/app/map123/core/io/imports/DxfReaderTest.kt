package app.map123.core.io.imports

import app.map123.core.geo.Crs
import app.map123.core.model.GeometryType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import kotlin.math.hypot

/** I-03: DXF, read as untrusted input. */
class DxfReaderTest : ImportTest() {
    /** Group code and value pairs, one per line each. */
    private fun g(vararg p: Any) = p.toList().chunked(2).joinToString("") { (c, v) -> "$c\n$v\n" }

    private fun section(name: String, body: String) = g(0, "SECTION", 2, name) + body + g(0, "ENDSEC")

    private fun doc(entities: String, header: String = "", tables: String = "", blocks: String = "") =
        (if (header.isEmpty()) "" else section("HEADER", header)) + tables + (if (blocks.isEmpty()) "" else section("BLOCKS", blocks)) +
            section("ENTITIES", entities) + g(0, "EOF")

    private fun layerTable(vararg layers: Pair<String, Int>) =
        section("TABLES", g(0, "TABLE", 2, "LAYER", 70, layers.size) + layers.joinToString("") { g(0, "LAYER", 2, it.first, 70, 0, 62, it.second) } + g(0, "ENDTAB"))

    /** Coordinates as degrees, so expectations read directly: lon = x, lat = y. */
    private val deg = ImportOptions(epsg = 4326)

    private fun dxf(entities: String, name: String = "a.dxf") = file(name, doc(entities))

    private fun points(l: ImportedLayer) = l.features.map { (it.geometry as ImportedGeometry.Points).points.single() }

    private fun line(f: ImportedFeature) = (f.geometry as ImportedGeometry.Lines).lines.single()

    private fun ring(f: ImportedFeature) = (f.geometry as ImportedGeometry.Polygons).polygons.single().single()

    private fun xy(p: ImportedPoint) = p.lon to p.lat

    private fun ImportResult.unsupported(detail: String) = warnings.filter { it.kind == ImportWarningKind.UNSUPPORTED_CONTENT && it.detail == detail }.sumOf { it.count }

    @Test fun foundByContentUnderAnyName() {
        val text = g(999, "dibuat oleh tes") + doc(g(0, "POINT", 8, "A", 10, 107.6, 20, -6.9, 30, 0))
        assertEquals(ImportFormat.DXF, Importer.detect(file("x.dxf", text), "x.dxf"))
        assertEquals(ImportFormat.DXF, Importer.detect(file("y", text.replace("\n", "\r\n")), "lampiran"))
        val binary = file("b.dxf", "AutoCAD Binary DXF\r\n\u001a\u0000".toByteArray(Charsets.ISO_8859_1) + ByteArray(40))
        assertEquals(ImportFormat.DXF, Importer.detect(binary, "b.dxf"))
        assertEquals(ImportError.VERSION_UNSUPPORTED, error(binary).error)
    }

    @Test fun crsIsAlwaysAsked() {
        // Even coordinates that look like degrees: DXF has no CRS of its own.
        val e = error(dxf(g(0, "POINT", 8, "A", 10, 107.6, 20, -6.9) + g(0, "POINT", 8, "A", 10, 0.5, 20, 0.25)))
        assertEquals(ImportError.CRS_NEEDED, e.error)
        assertEquals(107.6, e.sampleX!!, 0.0)
        assertEquals(-6.9, e.sampleY!!, 0.0)
        val r = read(dxf(g(0, "POINT", 8, "A", 10, 790000, 20, 9235000, 30, 701.5), "b.dxf"), ImportOptions(epsg = 32748))
        val p = points(r.layers.single()).single()
        val ref = Crs.toWgs84(32748, 790000.0, 9235000.0)!!
        assertPoint(ref.lat, ref.lon, p)
        assertEquals(701.5, p.height!!, 0.0)
    }

    @Test fun entitiesBecomeFeatures() {
        val e = g(0, "POINT", 8, "Patok", 10, 107.6, 20, -6.9, 30, 0) +
            g(0, "LINE", 8, "Jalan", 10, 107.0, 20, -6.0, 30, 0, 11, 107.1, 21, -6.1, 31, 0) +
            // bulge 1 on the second edge: a counter-clockwise half circle through (3, 1)
            g(0, "LWPOLYLINE", 8, "Bidang", 90, 4, 70, 1, 10, 0, 20, 0, 10, 2, 20, 0, 42, 1, 10, 2, 20, 2, 10, 0, 20, 2) +
            g(0, "LWPOLYLINE", 8, "Jalan", 90, 2, 70, 0, 10, 1, 20, 1, 10, 3, 20, 1) +
            g(0, "POLYLINE", 8, "Jalan", 66, 1, 70, 0, 10, 0, 20, 0, 30, 0) + g(0, "VERTEX", 8, "Jalan", 10, 5, 20, 5) +
            g(0, "VERTEX", 8, "Jalan", 10, 6, 20, 5) + g(0, "VERTEX", 8, "Jalan", 70, 16, 10, 9, 20, 9) + // spline frame: not drawn
            g(0, "VERTEX", 8, "Jalan", 10, 7, 20, 6) + g(0, "SEQEND", 8, "Jalan") +
            g(0, "CIRCLE", 8, "Bidang", 10, 10, 20, 10, 30, 0, 40, 1) +
            g(0, "ARC", 8, "Jalan", 10, 0, 20, 0, 30, 0, 40, 2, 50, 0, 51, 90) +
            g(0, "TEXT", 8, "Patok", 10, 1.5, 20, 1.5, 30, 0, 40, 1, 1, "P1") +
            g(0, "MTEXT", 8, "Patok", 10, 2.5, 20, 2.5, 30, 0, 40, 1, 3, "{\\fArial|b1;Batas}\\P", 1, "Utara")
        val r = read(dxf(e), deg)
        assertEquals(ImportFormat.DXF, r.format)
        assertEquals(listOf("Patok", "Jalan", "Bidang"), r.layers.map { it.name })

        val patok = r.layer("Patok")
        assertEquals(listOf("", "P1", "Batas Utara"), patok.features.map { it.name })
        assertEquals(listOf("POINT", "TEXT", "MTEXT"), patok.features.map { it.attributes["entity"] })
        assertEquals(107.6 to -6.9, xy(points(patok)[0]))
        assertNull("z 0 is no height", points(patok)[0].height)
        assertEquals(2.5 to 2.5, xy(points(patok)[2]))

        val jalan = r.layer("Jalan")
        assertEquals(listOf("LINE", "LWPOLYLINE", "POLYLINE", "ARC"), jalan.features.map { it.attributes["entity"] })
        assertEquals(listOf(107.0 to -6.0, 107.1 to -6.1), line(jalan.features[0]).map { xy(it) })
        assertEquals(listOf(5.0 to 5.0, 6.0 to 5.0, 7.0 to 6.0), line(jalan.features[2]).map { xy(it) })
        val arc = line(jalan.features[3])
        assertEquals(2.0, arc.first().lon, 1e-12)
        assertEquals(2.0, arc.last().lat, 1e-12)
        assertTrue(arc.size > 10 && arc.all { abs(hypot(it.lon, it.lat) - 2) < 1e-9 })

        val bidang = r.layer("Bidang")
        assertEquals(GeometryType.POLYGON, bidang.geometryType)
        val lw = ring(bidang.features[0])
        assertEquals(listOf(0.0 to 0.0, 2.0 to 0.0), lw.take(2).map { xy(it) })
        assertEquals(listOf(2.0 to 2.0, 0.0 to 2.0), lw.takeLast(2).map { xy(it) })
        val bulge = lw.subList(2, lw.size - 2)
        assertTrue(bulge.isNotEmpty() && bulge.all { abs(hypot(it.lon - 2, it.lat - 1) - 1) < 1e-9 })
        assertEquals(3.0, lw.maxOf { it.lon }, 1e-9)
        val circle = ring(bidang.features[1])
        assertTrue(circle.size >= 32 && circle.all { abs(hypot(it.lon - 10, it.lat - 10) - 1) < 1e-9 })
    }

    /** Written by GDAL's DXF driver (R2004 header, handles, subclass markers): see scripts/make_import_fixtures.py. */
    @Test fun drawingOfAnotherWriter() {
        val f = fixture("gambar_32748.dxf")
        assertEquals(ImportError.CRS_NEEDED, error(f).error)
        val r = read(f, ImportOptions(epsg = 32748))
        assertEquals(listOf("PATOK", "JALAN"), r.layers.map { it.name })
        val patok = r.layer("PATOK")
        assertEquals(listOf("", "P1", "", "P2", "", "Désa 3"), patok.features.map { it.name })
        val p = points(patok)
        assertPoint(-6.9147, 107.6098, p[0], 1e-7)
        assertPoint(-6.9147, 107.6098, p[1], 1e-7)
        assertPoint(-6.9153, 107.6105, p[5], 1e-7)
        val jalan = line(r.layer("JALAN").features.single())
        assertEquals(3, jalan.size)
        assertPoint(-6.92, 107.61, jalan[1], 1e-7)
        // GDAL writes polygons as HATCH, which is not read.
        assertEquals(1, r.unsupported("HATCH"))
    }

    @Test fun layersTakeTheirColourAndSplitByKind() {
        val text = layerTable("Patok" to 1, "Jalan" to -5, "0" to 7) + section("ENTITIES", g(0, "POINT", 8, "Patok", 10, 1, 20, 1) +
            g(0, "LINE", 8, "Patok", 10, 1, 20, 1, 11, 2, 21, 2) + g(0, "LINE", 8, "jalan", 10, 1, 20, 1, 11, 2, 21, 2) + g(0, "POINT", 8, "0", 10, 2, 20, 2)) + g(0, "EOF")
        val r = read(file("Gambar.dxf", text), deg)
        assertEquals(listOf("Patok_point", "Patok_line", "jalan", "Gambar"), r.layers.map { it.name })
        assertEquals(0xFFFF0000.toInt(), r.layer("Patok_point").color)
        assertEquals(0xFFFF0000.toInt(), r.layer("Patok_line").color)
        assertEquals("names are not case sensitive; a layer that is off still has a colour", 0xFF0000FF.toInt(), r.layer("jalan").color)
        assertEquals("7 is black on a light map", 0xFF000000.toInt(), r.layer("Gambar").color)
    }

    @Test fun insertsAreExpandedOneLevel() {
        val blocks = g(0, "BLOCK", 8, "0", 2, "PATOK", 70, 0, 10, 1, 20, 1, 30, 0) +
            g(0, "LINE", 8, "0", 10, 1, 20, 1, 30, 0, 11, 2, 21, 1, 31, 0) + // layer 0: takes the layer of the insert
            g(0, "POINT", 8, "Simbol", 10, 1, 20, 1, 30, 0) +
            g(0, "INSERT", 8, "0", 2, "PATOK", 10, 0, 20, 0) + // nested, even into itself: left out
            g(0, "ATTDEF", 8, "0", 10, 0, 20, 0, 1, "", 2, "KODE", 3, "Kode?", 70, 0) +
            g(0, "ENDBLK", 8, "0")
        val entities = g(0, "INSERT", 8, "Batas", 66, 1, 2, "PATOK", 10, 10, 20, 20, 30, 0, 41, 2, 42, 2, 43, 1, 50, 90) +
            g(0, "ATTRIB", 8, "Batas", 10, 10, 20, 20, 1, "BPN-01", 2, "KODE", 70, 0) + g(0, "SEQEND", 8, "Batas") +
            g(0, "INSERT", 8, "Batas", 2, "TIDAK_ADA", 10, 0, 20, 0)
        val r = read(file("a.dxf", doc(entities, blocks = blocks)), deg)
        val batas = r.layer("Batas").features.single()
        // (2, 1) - base (1, 1) = (1, 0), scaled by 2, turned 90° and moved to (10, 20)
        assertEquals(10.0 to 20.0, xy(line(batas)[0]))
        assertEquals(10.0, line(batas)[1].lon, 1e-12)
        assertEquals(22.0, line(batas)[1].lat, 1e-12)
        assertEquals(mapOf("KODE" to "BPN-01", "block" to "PATOK", "entity" to "LINE"), batas.attributes)
        assertEquals(10.0 to 20.0, xy(points(r.layer("Simbol")).single()))
        assertEquals(1, r.unsupported("nested INSERT"))
        assertEquals(1, r.unsupported("unknown block"))
    }

    @Test fun mirroredExtrusionIsReadAndOthersAreLeftOut() {
        val e = g(0, "CIRCLE", 8, "A", 10, 5, 20, 5, 30, 0, 40, 1, 210, 0, 220, 0, 230, -1) +
            g(0, "LWPOLYLINE", 8, "B", 90, 2, 70, 0, 10, 1, 20, 1, 10, 2, 20, 1, 210, 0, 220, 0, 230, -1) +
            g(0, "CIRCLE", 8, "C", 10, 5, 20, 5, 30, 0, 40, 1, 210, 0, 220, 1, 230, 0)
        val r = read(dxf(e), deg)
        assertEquals(listOf("A", "B"), r.layers.map { it.name })
        assertTrue(ring(r.layer("A").features.single()).all { abs(hypot(it.lon + 5, it.lat - 5) - 1) < 1e-9 })
        assertEquals(listOf(-1.0 to 1.0, -2.0 to 1.0), line(r.layer("B").features.single()).map { xy(it) })
        assertEquals(1, r.unsupported("extrusion"))
    }

    @Test fun unsupportedContentAndPaperSpaceAreCounted() {
        val e = g(0, "SPLINE", 8, "A", 10, 1, 20, 1, 10, 2, 20, 2) + g(0, "SPLINE", 8, "A", 10, 1, 20, 1) + g(0, "HATCH", 8, "A", 10, 0, 20, 0) +
            g(0, "POINT", 8, "A", 67, 1, 10, 3, 20, 3) + g(0, "POINT", 8, "A", 10, 4, 20, 4)
        val r = read(dxf(e), deg)
        assertEquals(1, r.layers.single().features.size)
        assertEquals(2, r.unsupported("SPLINE"))
        assertEquals(1, r.unsupported("HATCH"))
        assertEquals(1, r.unsupported("paper space"))
    }

    @Test fun encodingsAndTextCodes() {
        val head = g(9, "\$ACADVER", 1, "AC1018", 9, "\$DWGCODEPAGE", 3, "ANSI_1252")
        val text = "Désa 50%%d %%%%%%d ^ x\\U+2013 a\\Pb"
        val ansi = doc(g(0, "TEXT", 8, "Café", 10, 1, 20, 1, 1, text), header = head).toByteArray(Charset.forName("windows-1252"))
        val r = read(file("a.dxf", ansi), deg)
        assertEquals("Café", r.layers.single().name)
        assertEquals("TEXT keeps its backslashes", "Désa 50° %%d ^x– a\\Pb", r.layers.single().features.single().name)

        val utf8 = doc(g(0, "TEXT", 8, "Ŝ", 10, 1, 20, 1, 1, "Désa"), header = g(9, "\$ACADVER", 1, "AC1021")).toByteArray(Charsets.UTF_8)
        val u = read(file("b.dxf", utf8), deg)
        assertEquals("Ŝ" to "Désa", u.layers.single().let { it.name to it.features.single().name })
    }

    @Test fun badFilesGiveAnImportException() {
        fun err(text: String) = error(file("x.dxf", text), deg).error
        assertEquals(ImportError.CORRUPT, err(g(0, "SECTION", 2, "ENTITIES", 0, "TEXT") + "1\n" + "x".repeat(200_000) + "\n"))
        assertEquals("truncated: no EOF", ImportError.CORRUPT, err(g(0, "SECTION", 2, "ENTITIES", 0, "POINT", 10, 1, 20, 1)))
        assertEquals("odd number of lines", ImportError.CORRUPT, err(g(0, "SECTION", 2, "ENTITIES", 0, "POINT") + "10\n"))
        assertEquals(ImportError.CORRUPT, err(g(0, "SECTION", 2, "ENTITIES", 0, "POINT", "abc", 1) + g(0, "ENDSEC", 0, "EOF")))
        assertEquals(ImportError.EMPTY, err(doc("", header = g(9, "\$ACADVER", 1, "AC1009"))))
        val valid = doc(
            g(0, "POINT", 8, "A", 10, 1, 20, 1) + g(0, "LWPOLYLINE", 8, "B", 90, 3, 70, 1, 10, 0, 20, 0, 42, 0.5, 10, 2, 20, 0, 10, 2, 20, 2) +
                g(0, "INSERT", 8, "C", 2, "X", 10, 1, 20, 1) + g(0, "MTEXT", 8, "A", 10, 1, 20, 1, 1, "\\S1/2;{\\H2x;x}"),
            blocks = g(0, "BLOCK", 2, "X", 10, 0, 20, 0) + g(0, "CIRCLE", 8, "0", 10, 0, 20, 0, 40, 1) + g(0, "ENDBLK"),
        )
        fuzz(valid.toByteArray(), "f.dxf")
    }

    @Test fun limitsHoldForUntrustedFiles() {
        fun tooLarge(f: File, limits: Limits) =
            assertEquals(ImportError.TOO_LARGE, assertThrows(ImportException::class.java) { Importer.read(f, f.name, deg, limits) }.error)
        val many = dxf((1..50).joinToString("") { g(0, "POINT", 8, "A", 10, it * 0.01, 20, 0) })
        tooLarge(many, Limits(maxFeatures = 49))
        tooLarge(many, Limits(maxVertices = 49))
        tooLarge(many, Limits(maxBytes = 100))
        assertEquals(50, Importer.read(many, "a.dxf", deg, Limits(maxFeatures = 50, maxVertices = 50)).layers.single().features.size)
        tooLarge(dxf(g(0, "POINT", 8, "A", 10, 1, 20, 1) + g(0, "POINT", 8, "B", 10, 1, 20, 1) + g(0, "POINT", 8, "C", 10, 1, 20, 1), "l.dxf"), Limits(maxLayers = 2))
        // One small block inserted many times: every copy counts.
        val block = g(0, "BLOCK", 2, "X", 10, 0, 20, 0) + (1..100).joinToString("") { g(0, "POINT", 8, "0", 10, it, 20, 0) } + g(0, "ENDBLK")
        val bomb = file("bomb.dxf", doc((1..100).joinToString("") { g(0, "INSERT", 8, "A", 2, "X", 10, it, 20, 0) }, blocks = block))
        tooLarge(bomb, Limits(maxFeatures = 5_000))
        // Bulges become at most a few dozen vertices per edge.
        val wild = dxf(g(0, "LWPOLYLINE", 8, "A", 90, 3, 70, 0, 10, 790000, 20, 9235000, 42, 50, 10, 790001, 20, 9235000, 42, "nan", 10, 790002, 20, 9235000), "w.dxf")
        assertTrue(line(read(wild, ImportOptions(epsg = 32748)).layers.single().features.single()).size in 70..100)
    }

    private fun abs(d: Double) = kotlin.math.abs(d)
}
