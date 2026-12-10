package app.map123.core.io

import android.database.sqlite.SQLiteDatabase
import app.map123.core.model.GeometryType
import app.map123.core.storage.ProjectStore
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
class ExporterTest {
    private lateinit var root: File
    private lateinit var out: File
    private lateinit var sample: SampleProject

    @Before fun setUp() {
        root = Files.createTempDirectory("export").toFile()
        out = File(root, "out")
        var now = 1_764_300_000_000L
        sample = SampleProject(ProjectStore(File(root, "projects"), "dev") { now++ })
    }

    @After fun tearDown() {
        sample.db.close()
        root.deleteRecursively()
    }

    private fun export(format: ExportFormat, options: ExportOptions = ExportOptions()) = Exporter.export(sample.db, format, options, out)

    private fun xmlDoc(bytes: ByteArray): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(bytes.inputStream())

    private fun Document.all(tag: String): List<Element> =
        getElementsByTagNameNS("*", tag).let { nl -> List(nl.length) { nl.item(it) as Element } }

    private fun Element.child(tag: String): String? = getElementsByTagNameNS("*", tag).item(0)?.textContent

    @Test fun geoJsonPerLayerWithMetadata() {
        val files = export(ExportFormat.GEOJSON)
        assertEquals(listOf("Patok_Batas.geojson", "Jalan.geojson", "Bidang_Tanah.geojson", "Tracks.geojson"), files.map { it.name })
        val patok = JSONObject(files[0].readText())
        assertEquals("Patok Batas", patok.getString("name"))
        val features = patok.getJSONArray("features")
        assertEquals(3, features.length()) // deleted point excluded
        val p1 = features.getJSONObject(0)
        assertEquals("Point", p1.getJSONObject("geometry").getString("type"))
        val coords = p1.getJSONObject("geometry").getJSONArray("coordinates")
        assertEquals(107.6099, coords.getDouble(0), 1e-12)
        assertEquals(-6.9148, coords.getDouble(1), 1e-12)
        val props = p1.getJSONObject("properties")
        assertEquals("BPN-01", props.getString("Kode Patok"))
        assertEquals(701.5, props.getDouble("Tinggi"), 0.0) // "701,5" exported as a number
        assertEquals("foto/p1.jpg", props.getString("Foto"))
        assertEquals("RTK_FIX", props.getString("fix"))
        assertEquals(0.012, props.getDouble("acc_h"), 0.0)
        assertEquals(30, props.getInt("avg_epochs"))
        assertEquals(22, props.getInt("sats"))
        assertEquals("2025-11-28T03:20:00Z", props.getString("time"))
        assertEquals("dekat \"pagar\", sisi utara", props.getString("remarks"))

        val jalan = JSONObject(files[1].readText()).getJSONArray("features").getJSONObject(0)
        assertEquals(3, jalan.getJSONObject("geometry").getJSONArray("coordinates").length()) // deleted vertex excluded
        val vertices = jalan.getJSONObject("properties").getJSONArray("vertices")
        assertEquals(3, vertices.length())
        assertEquals("RTK_FLOAT", vertices.getJSONObject(0).getString("fix"))

        val bidang = JSONObject(files[2].readText()).getJSONArray("features")
        val ring = bidang.getJSONObject(0).getJSONObject("geometry").getJSONArray("coordinates").getJSONArray(0)
        assertEquals(5, ring.length())
        assertEquals(ring.getJSONArray(0).toString(), ring.getJSONArray(4).toString())
        // RFC 7946 exterior ring is counterclockwise (the sample is drawn clockwise)
        val shoelace = (0 until 4).sumOf { i ->
            val a = ring.getJSONArray(i); val b = ring.getJSONArray(i + 1)
            a.getDouble(0) * b.getDouble(1) - b.getDouble(0) * a.getDouble(1)
        }
        assertTrue(shoelace > 0)
        assertTrue(bidang.getJSONObject(1).isNull("geometry")) // incomplete polygon kept with null geometry
        assertTrue(bidang.getJSONObject(0).getJSONObject("properties").getDouble("area_m2") > 7000)

        val tracks = JSONObject(files[3].readText()).getJSONArray("features")
        assertEquals(1, tracks.length())
        assertEquals(4, tracks.getJSONObject(0).getJSONObject("properties").getInt("n_vertices"))
    }

    @Test fun csvPointsAndWkt() {
        val files = export(ExportFormat.CSV, ExportOptions(includeTracks = false))
        assertEquals(3, files.size)
        val patok = files[0].readText().removePrefix("\uFEFF").split("\r\n").filter { it.isNotEmpty() }
        assertEquals(4, patok.size)
        val header = patok[0].split(",")
        assertTrue(header.containsAll(listOf("lat", "lon", "ellips_h", "ortho_h", "acc_h", "fix", "Kode Patok")))
        assertTrue(patok[1].contains("\"dekat \"\"pagar\"\", sisi utara\""))
        val bidang = files[2].readText().split("\r\n")
        assertTrue(bidang[0].endsWith(",WKT"))
        assertTrue(bidang[1].endsWith("\"POLYGON ((107.6098 -6.9147, 107.6108 -6.9147, 107.6108 -6.9155, 107.6098 -6.9155, 107.6098 -6.9147))\""))
        assertTrue(bidang[2].endsWith(",")) // incomplete: empty WKT
    }

    @Test fun gpxWaypointsAndTracks() {
        val gpx = xmlDoc(export(ExportFormat.GPX).single().readBytes())
        assertEquals("1.1", gpx.documentElement.getAttribute("version"))
        val wpts = gpx.all("wpt")
        assertEquals(3, wpts.size)
        assertEquals("P1", wpts[0].child("name"))
        assertEquals("687.245", wpts[0].child("ele"))
        assertEquals("dgps", wpts[0].child("fix"))
        assertEquals("RTK_FIX", wpts[0].getElementsByTagNameNS(GpxWriter.NS, "fix").item(0).textContent)
        assertEquals("0.012", wpts[0].getElementsByTagNameNS(GpxWriter.NS, "acc_h").item(0).textContent)
        assertEquals("BPN-01", wpts[0].getElementsByTagNameNS(GpxWriter.NS, "Kode_Patok").item(0).textContent)
        val trks = gpx.all("trk")
        assertEquals(3, trks.size) // line, complete polygon, track
        assertEquals(listOf(3, 5, 4), trks.map { it.getElementsByTagNameNS("*", "trkpt").length })
        val firstTrkpt = trks[0].getElementsByTagNameNS("*", "trkpt").item(0) as Element
        assertEquals("RTK_FLOAT", firstTrkpt.getElementsByTagNameNS(GpxWriter.NS, "fix").item(0).textContent)
    }

    @Test fun kmlStylesAndKmzPhotos() {
        val kml = xmlDoc(export(ExportFormat.KML).single().readBytes())
        assertEquals(4, kml.all("Folder").size)
        assertEquals(3 + 1 + 1 + 1, kml.all("Placemark").size)
        val style = kml.all("Style").first { it.getAttribute("id") == "s0" }
        assertEquals("ff5e1f4a", style.getElementsByTagNameNS("*", "IconStyle").item(0).textContent)
        assertEquals("66327d2e", kml.all("Style").first { it.getAttribute("id") == "s2" }.child("PolyStyle"))
        assertFalse(kml.all("Placemark")[0].child("description")!!.contains("<img")) // no media in plain KML

        val kmz = export(ExportFormat.KMZ, ExportOptions(includeMedia = true)).single()
        ZipFile(kmz).use { z ->
            assertEquals("doc.kml", z.entries().nextElement().name)
            assertNotNull(z.getEntry("files/foto/p1.jpg"))
            val doc = xmlDoc(z.getInputStream(z.getEntry("doc.kml")).readBytes())
            assertTrue(doc.all("Placemark")[0].child("description")!!.contains("<img src=\"files/foto/p1.jpg\""))
        }
    }

    @Test fun shapefileStructure() {
        val zips = export(ExportFormat.SHAPEFILE)
        assertEquals(listOf("Patok_Batas.zip", "Jalan.zip", "Bidang_Tanah.zip", "Tracks.zip"), zips.map { it.name })
        ZipFile(zips[2]).use { z ->
            assertEquals(
                listOf("shp", "shx", "dbf", "prj", "cpg").map { "Bidang_Tanah.$it" },
                z.entries().toList().map { it.name },
            )
            val shp = ByteBuffer.wrap(z.getInputStream(z.getEntry("Bidang_Tanah.shp")).readBytes())
            val shx = ByteBuffer.wrap(z.getInputStream(z.getEntry("Bidang_Tanah.shx")).readBytes())
            assertEquals(9994, shp.order(ByteOrder.BIG_ENDIAN).getInt(0))
            assertEquals(shp.capacity(), shp.order(ByteOrder.BIG_ENDIAN).getInt(24) * 2)
            assertEquals(shx.capacity(), shx.order(ByteOrder.BIG_ENDIAN).getInt(24) * 2)
            assertEquals(5, shp.order(ByteOrder.LITTLE_ENDIAN).getInt(32))
            assertEquals(1000, shp.order(ByteOrder.LITTLE_ENDIAN).getInt(28))
            assertEquals(116, shx.capacity()) // 100 + 2 records
            // record 1: polygon, 1 part, 5 points, clockwise ring
            val off1 = shx.order(ByteOrder.BIG_ENDIAN).getInt(100) * 2
            assertEquals(100, off1)
            assertEquals(1, shp.order(ByteOrder.BIG_ENDIAN).getInt(off1))
            assertEquals(5, shp.order(ByteOrder.LITTLE_ENDIAN).getInt(off1 + 8))
            assertEquals(5, shp.order(ByteOrder.LITTLE_ENDIAN).getInt(off1 + 8 + 4 + 32 + 4))
            val pts = off1 + 8 + 4 + 32 + 4 + 4 + 4
            val y0 = shp.getDouble(pts + 8)
            val y1 = shp.getDouble(pts + 24)
            assertEquals(y0, -6.9147, 0.0)
            assertEquals(y1, -6.9147, 0.0) // clockwise: east first, as drawn
            // record 2: null shape
            val off2 = shx.order(ByteOrder.BIG_ENDIAN).getInt(108) * 2
            assertEquals(2, shx.order(ByteOrder.BIG_ENDIAN).getInt(112))
            assertEquals(0, shp.order(ByteOrder.LITTLE_ENDIAN).getInt(off2 + 8))
            assertEquals("UTF-8", z.getInputStream(z.getEntry("Bidang_Tanah.cpg")).readBytes().decodeToString())
            assertTrue(z.getInputStream(z.getEntry("Bidang_Tanah.prj")).readBytes().decodeToString().startsWith("GEOGCS[\"GCS_WGS_1984\""))
        }
        ZipFile(zips[0]).use { z ->
            val dbf = ByteBuffer.wrap(z.getInputStream(z.getEntry("Patok_Batas.dbf")).readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(3, dbf.getInt(4))
            val headerLength = dbf.getShort(8).toInt()
            val recordLength = dbf.getShort(10).toInt()
            assertEquals(dbf.capacity(), headerLength + 3 * recordLength + 1)
            val names = (0 until (headerLength - 33) / 32).map { i ->
                val b = ByteArray(11).also { dbf.position(32 + i * 32); dbf.get(it) }
                b.decodeToString().trimEnd('\u0000')
            }
            assertTrue(names.all { it.length <= 10 })
            assertEquals(names.size, names.map { it.lowercase() }.toSet().size)
            assertTrue(names.containsAll(listOf("Keterangan", "Keterang_2", "Kode_Patok", "acc_h", "avg_epochs")))
            // the long UTF-8 value (with an en dash) survives
            val all = dbf.array().decodeToString()
            assertTrue(all.contains("Batas desa Cibiru – Cileunyi"))
        }
    }

    @Test fun geoPackageCopyAndMediaZip() {
        val files = export(ExportFormat.GEOPACKAGE, ExportOptions(layerUuids = setOf(sample.patok.meta.uuid), includeTracks = false, includeMedia = true))
        assertEquals(listOf("Contoh_Ekspor.gpkg", "Contoh_Ekspor_media.zip"), files.map { it.name })
        SQLiteDatabase.openDatabase(files[0].path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT COUNT(*) FROM Patok_Batas", null).use { it.moveToFirst(); assertEquals(3, it.getInt(0)) }
            db.rawQuery("SELECT COUNT(*) FROM gpkg_contents WHERE data_type = 'features'", null).use { it.moveToFirst(); assertEquals(3, it.getInt(0)) } // layer + empty tracks and photo tables
        }
        ZipFile(files[1]).use { assertNotNull(it.getEntry("media/foto/p1.jpg")) }
    }

    @Test fun layerChoiceAndNoMediaZipWithoutMedia() {
        val files = export(ExportFormat.GEOJSON, ExportOptions(layerUuids = setOf(sample.jalan.meta.uuid), includeTracks = false, includeMedia = true))
        assertEquals(listOf("Jalan.geojson"), files.map { it.name }) // no media referenced by Jalan
        assertFalse(File(out, "Contoh_Ekspor_media.zip").exists())
    }

    @Test fun pdfReportIsAValidPdfWithEveryFeature() {
        val files = export(ExportFormat.PDF, ExportOptions(epsg = 32748))
        assertEquals(listOf("Contoh_Ekspor.pdf"), files.map { it.name }) // no CRS note: the report names it
        val bytes = files.single().readBytes()
        val text = String(bytes, Charsets.ISO_8859_1)
        assertTrue(text.startsWith("%PDF-1.4\n"))
        assertTrue(text.endsWith("%%EOF\n"))
        // Every xref entry points at its "n 0 obj", and startxref at the table.
        val startxref = Regex("startxref\n(\\d+)").find(text)!!.groupValues[1].toInt()
        assertTrue(text.startsWith("xref\n", startxref))
        val entries = Regex("(\\d{10}) 00000 n ").findAll(text.substring(startxref)).map { it.groupValues[1].toInt() }.toList()
        entries.forEachIndexed { i, off -> assertTrue("object ${i + 1}", text.startsWith("${i + 1} 0 obj", off)) }
        // Stream lengths are exact.
        Regex("<< /Length (\\d+) >>\nstream\n").findAll(text).forEach { m ->
            val start = m.range.last + 1
            assertTrue(text.startsWith("\nendstream", start + m.groupValues[1].toInt()))
        }
        for (s in listOf("Contoh Ekspor", "Patok Batas", "Jalan", "Bidang Tanah", "EPSG:32748")) assertTrue(s, text.contains(s))
    }

    @Test fun longPdfTablesBreakAcrossPagesWithTheirHeader() {
        val cols = listOf(Column("name", Kind.TEXT), Column("remarks", Kind.TEXT), Column("uuid", Kind.TEXT), Column("created", Kind.TEXT), Column("n_vertices", Kind.INT), Column("length_m", Kind.REAL))
        val rows = List(150) { ExportRow("R$it", "", listOf("R$it", "", "u", "c", 2, 1.0), emptyList(), emptyList()) }
        val layer = sample.jalan
        val bytes = java.io.ByteArrayOutputStream().also { PdfReportWriter.write("P", listOf(ExportTable("Panjang", GeometryType.LINE, layer, cols, rows)), 4326, 0L, java.time.ZoneOffset.UTC, it) }.toByteArray()
        val text = String(bytes, Charsets.ISO_8859_1)
        val pages = Regex("/Count (\\d+)").find(text)!!.groupValues[1].toInt()
        assertTrue(pages >= 3)
        assertTrue(text.contains("(123Map \\267 P \\267 $pages / $pages)"))
        assertEquals(pages - 1, text.split("(Panjang \\(cont.\\))").size - 1)
        assertTrue(text.contains("(R149)"))
        // Nothing is drawn below the bottom margin, except the footer.
        val ys = Regex(" Tf [\\d.]+ ([\\d.]+) Td").findAll(text).map { it.groupValues[1].toFloat() }.toList()
        assertTrue(ys.filter { it < 36f }.all { it == 18f })
    }

    @Test fun pdfTextOutsideWindows1252BecomesAQuestionMark() {
        val t = ExportTable("Layer (1)", GeometryType.LINE, null, listOf(Column("name", Kind.TEXT), Column("remarks", Kind.TEXT), Column("uuid", Kind.TEXT), Column("created", Kind.TEXT), Column("n_vertices", Kind.INT), Column("length_m", Kind.REAL)),
            listOf(ExportRow("Désa 中", "", listOf("Désa 中", "", "u", "c", 2, 12.5), emptyList(), emptyList())))
        val bytes = java.io.ByteArrayOutputStream().also { PdfReportWriter.write("P\\x", listOf(t), 4326, 0L, java.time.ZoneOffset.UTC, it) }.toByteArray()
        val text = String(bytes, Charsets.ISO_8859_1)
        assertTrue(text.contains("(D\\351sa ?)")) // é as WinAnsi octal, the CJK character replaced
        assertTrue(text.contains("Layer \\(1\\)")) // parentheses escaped
        assertTrue(text.contains("(P\\\\x)")) // backslash escaped in the title
    }

    @Test fun dbfNamesAreShortAndUnique() {
        assertEquals(
            listOf("Keterangan", "Keterang_2", "name", "NAME_2", "f_lt_ch", "field"),
            ShapefileWriter.dbfNames(listOf("Keterangan Panjang", "Keterangan Pendek", "name", "NAME", "f lt ch", "")),
        )
    }

    @Test fun jsonEscapesControlCharacters() {
        assertEquals("\"a\\\"b\\\\c\\n\\u0001\"", GeoJsonWriter.json("a\"b\\c\n\u0001"))
        assertEquals("1.5", GeoJsonWriter.json(1.5))
        assertEquals("0.00001", GeoJsonWriter.json(1e-5))
        assertEquals("null", GeoJsonWriter.json(Double.NaN))
    }

    @Test fun kmlColourIsAabbggrr() {
        assertEquals("ff5e1f4a", KmlWriter.kmlColor(0xFF4A1F5E.toInt()))
    }

    /** Writes every format to build/export-sample for scripts/verify-export.sh (GDAL checks). */
    @Test fun writeSamplesForGdal() {
        val dir = File("build/export-sample").apply { deleteRecursively(); mkdirs() }
        sample.addPhotos()
        for (format in ExportFormat.entries) {
            val epsg = if (format == ExportFormat.DXF) 32748 else 4326 // DXF needs a projected CRS
            Exporter.export(sample.db, format, ExportOptions(includeMedia = format == ExportFormat.KMZ, epsg = epsg), File(dir, format.name.lowercase()))
        }
        for (epsg in listOf(32748, 32749, 23834, 23878, 9489, 9470, 4755, 3857)) {
            for (format in listOf(ExportFormat.SHAPEFILE, ExportFormat.CSV, ExportFormat.GEOPACKAGE)) {
                Exporter.export(sample.db, format, ExportOptions(epsg = epsg), File(dir, "crs/$epsg/${format.name.lowercase()}"))
            }
        }
        // Text that DXF must escape, for GDAL to decode.
        val teks = sample.db.addLayer("Teks", GeometryType.POINT, 0).meta.uuid
        val f = sample.db.newFeature(teks, "Tugu é – ^J \\P 100%").meta.uuid
        sample.db.appendVertex(teks, f, sample.db.features(sample.patok.meta.uuid)[0].vertices[0])
        Exporter.export(sample.db, ExportFormat.DXF, ExportOptions(layerUuids = setOf(teks), includeTracks = false, includePhotos = false, epsg = 32748), File(dir, "dxf-text"))
        assertTrue(File(dir, "geopackage/Contoh_Ekspor.gpkg").isFile)
    }
}
