package app.map123.core.io.imports

import app.map123.core.io.ExportFormat
import app.map123.core.io.ExportOptions
import app.map123.core.io.Exporter
import app.map123.core.io.SampleProject
import app.map123.core.model.GeometryType
import app.map123.core.storage.ProjectStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** What Exporter writes, Importer reads back. Content of the sample: see [SampleProject]. */
class ExportRoundTripTest : ImportTest() {
    private lateinit var sample: SampleProject

    @Before fun createSample() {
        sample = SampleProject(ProjectStore(File(dir, "projects"), "dev"))
    }

    @After fun closeSample() = sample.db.close()

    private fun export(format: ExportFormat, media: Boolean = false): List<File> =
        Exporter.export(sample.db, format, ExportOptions(includeMedia = media), File(dir, "out"))

    /** Every format keeps the exact positions, 1e-9 degree. */
    private fun checkPoints(l: ImportedLayer, kode: String, tinggi: String) {
        assertEquals(GeometryType.POINT, l.geometryType)
        assertEquals(listOf("P1", "P2", "P3"), l.features.map { it.name })
        assertEquals("dekat \"pagar\", sisi utara", l.features[0].remarks)
        assertEquals("", l.features[1].remarks)
        assertEquals(listOf("BPN-01", "BPN-02", "BPN-03"), l.features.map { it.attributes[kode] })
        assertEquals(listOf(701.5, 702.5, 703.5), l.features.map { it.attributes.getValue(tinggi).toDouble() })
        assertEquals("RTK_FIX", l.features[0].attributes["fix"])
        assertEquals("30", l.features[0].attributes["avg_epochs"])
        assertPoint(-6.9148, 107.6099, (l.features[0].geometry as ImportedGeometry.Points).points.single())
    }

    private fun checkLine(l: ImportedLayer) {
        assertEquals(GeometryType.LINE, l.geometryType)
        val line = (l.features.single().geometry as ImportedGeometry.Lines).lines.single()
        assertEquals(3, line.size)
        assertPoint(-6.9150, 107.6102, line[1])
        assertEquals("Ruas 1", l.features.single().name)
    }

    private fun checkPolygon(l: ImportedLayer, features: Int) {
        assertEquals(GeometryType.POLYGON, l.geometryType)
        assertEquals(features, l.features.size)
        val ring = (l.features[0].geometry as ImportedGeometry.Polygons).polygons.single().single()
        assertEquals(
            setOf(-6.9147 to 107.6098, -6.9147 to 107.6108, -6.9155 to 107.6108, -6.9155 to 107.6098),
            ring.map { it.lat to it.lon }.toSet(),
        )
    }

    private fun checkTrack(l: ImportedLayer) {
        assertEquals("Track pagi", l.features.single().name)
        assertEquals(4, (l.features.single().geometry as ImportedGeometry.Lines).lines.single().size)
    }

    @Test fun geoJson() {
        val r = export(ExportFormat.GEOJSON).map { read(it).layers.single() }
        assertEquals(listOf("Patok Batas", "Jalan", "Bidang Tanah", "Tracks"), r.map { it.name })
        checkPoints(r[0], "Kode Patok", "Tinggi")
        checkLine(r[1])
        checkPolygon(r[2], 2)
        checkTrack(r[3])
    }

    @Test fun csv() {
        val r = export(ExportFormat.CSV).map { read(it) }
        val l = r.map { it.layers.single() }
        checkPoints(l[0], "Kode Patok", "Tinggi")
        checkLine(l[1])
        checkPolygon(l[2], 2)
        checkTrack(l[3])
        assertEquals("EPSG:4326", r[0].crs)
        assertFalse(l[0].fields.any { it.name == "lat" || it.name == "lon" })
    }

    @Test fun shapefile() {
        val l = export(ExportFormat.SHAPEFILE).map { read(it).layers.single() }
        checkPoints(l[0], "Kode_Patok", "Tinggi")
        checkLine(l[1])
        checkPolygon(l[2], 2)
        checkTrack(l[3])
        assertEquals("Batas desa Cibiru – Cileunyi", l[0].features[0].attributes["Keterangan"])
    }

    @Test fun kmlAndKmz() {
        for (format in listOf(ExportFormat.KML, ExportFormat.KMZ)) {
            val r = read(export(format, media = format == ExportFormat.KMZ).single { it.extension != "zip" })
            assertEquals(listOf("Patok Batas", "Jalan", "Bidang Tanah", "Tracks"), r.layers.map { it.name })
            checkPoints(r.layers[0], "Kode Patok", "Tinggi")
            checkLine(r.layers[1])
            checkPolygon(r.layers[2], 1) // KML leaves the incomplete one out
            checkTrack(r.layers[3])
            assertEquals(listOf(0xFF4A1F5E.toInt(), 0xFFE5A50A.toInt(), 0xFF2E7D32.toInt(), 0xFF1565C0.toInt()), r.layers.map { it.color })
            assertEquals(if (format == ExportFormat.KMZ) 1 else 0, r.warned(ImportWarningKind.MEDIA_MISSING))
            assertFalse(r.layers[0].fields.any { it.name == "remarks" || it.name == "name" })
        }
    }

    @Test fun gpx() {
        val r = read(export(ExportFormat.GPX).single())
        assertEquals(listOf("Patok Batas", "Jalan", "Bidang Tanah", "Tracks"), r.layers.map { it.name })
        checkPoints(r.layers[0], "Kode_Patok", "Tinggi")
        checkLine(r.layers[1])
        checkPolygon(r.layers[2], 1)
        checkTrack(r.layers[3])
        assertEquals(687.245, (r.layers[0].features[0].geometry as ImportedGeometry.Points).points.single().height!!, 0.0)
    }

    @Test fun geoPackage() {
        val r = read(export(ExportFormat.GEOPACKAGE).single())
        assertEquals(setOf("Patok Batas", "Jalan", "Bidang Tanah", "Tracks"), r.layers.map { it.name }.toSet())
        val patok = r.layer("Patok Batas")
        assertEquals(listOf("Kode Patok", "Tinggi", "Foto", "Keterangan Panjang", "Keterangan Pendek"), patok.fields.map { it.name })
        assertEquals(listOf("P1", "P2", "P3"), patok.features.map { it.name })
        assertEquals("701.5", patok.features[0].attributes["Tinggi"])
        assertEquals("foto/p1.jpg", patok.features[0].attributes["Foto"])
        assertEquals(1, r.warned(ImportWarningKind.MEDIA_MISSING))
        assertEquals(0xFF4A1F5E.toInt(), patok.color)
        checkLine(r.layer("Jalan"))
        checkPolygon(r.layer("Bidang Tanah"), 2)
        checkTrack(r.layer("Tracks"))
    }

    /** DXF holds no CRS: it is asked for, and with the one written the positions come back to 0.1 mm. */
    @Test fun dxf() {
        val f = Exporter.export(sample.db, ExportFormat.DXF, ExportOptions(epsg = 32748), File(dir, "out")).first()
        assertEquals(ImportError.CRS_NEEDED, error(f).error)
        val r = read(f, ImportOptions(epsg = 32748))
        assertEquals(ImportFormat.DXF, r.format)
        fun near(lat: Double, lon: Double, p: ImportedPoint) = assertPoint(lat, lon, p, 1e-8)
        val patok = r.layer("PATOK_BATAS")
        val marks = patok.features.filter { it.attributes["entity"] == "POINT" }.map { (it.geometry as ImportedGeometry.Points).points.single() }
        assertEquals(3, marks.size)
        near(-6.9148, 107.6099, marks[0])
        assertEquals(687.245, marks[0].height!!, 1e-9)
        assertEquals(listOf("P1", "P2", "P3"), patok.features.filter { it.attributes["entity"] == "TEXT" }.map { it.name })
        val jalan = (r.layer("JALAN_line").features.single().geometry as ImportedGeometry.Lines).lines.single()
        assertEquals(3, jalan.size)
        near(-6.9150, 107.6102, jalan[1])
        assertEquals(listOf("Ruas 1"), r.layer("JALAN_point").features.map { it.name })
        val ring = (r.layer("BIDANG_TANAH_polygon").features.single().geometry as ImportedGeometry.Polygons).polygons.single().single()
        val corners = listOf(-6.9147 to 107.6098, -6.9147 to 107.6108, -6.9155 to 107.6108, -6.9155 to 107.6098)
        assertEquals(4, ring.size)
        for (p in ring) assertTrue(corners.any { (lat, lon) -> kotlin.math.abs(p.lat - lat) < 1e-8 && kotlin.math.abs(p.lon - lon) < 1e-8 })
        assertEquals(4, (r.layer("TRACKS_line").features.single().geometry as ImportedGeometry.Lines).lines.single().size)
    }

    /** The project file itself, with soft-deleted rows, as a user might pick it from a backup. */
    @Test fun rawProjectFileHidesDeletedRows() {
        sample.db.checkpoint()
        val f = File(dir, "project.gpkg").apply { writeBytes(sample.db.file.readBytes()) }
        val r = read(f)
        assertFalse(r.layers.any { it.name == "Layer Dihapus" })
        assertEquals(listOf("P1", "P2", "P3"), r.layer("Patok Batas").features.map { it.name })
    }

    /** Import into a new project and export again gives the same GeoJSON geometry. */
    @Test fun throughAProjectAndBack() {
        val source = read(export(ExportFormat.GEOPACKAGE).single())
        ProjectStore(File(dir, "lain"), "dev").create("Lain").use { db ->
            assertEquals(emptyList<ImportWarning>(), ProjectImporter.import(db, source, defaultColor = 1))
            val again = Exporter.export(db, ExportFormat.GEOPACKAGE, ExportOptions(includeTracks = false), File(dir, "out2")).single()
            val back = read(again)
            assertEquals(source.layers.map { it.name }.toSet(), back.layers.map { it.name }.toSet())
            for (l in source.layers) {
                val b = back.layer(l.name)
                assertEquals(l.features, b.features)
                assertEquals(l.fields, b.fields)
                assertEquals(l.color ?: 0xFF000001.toInt(), b.color) // tracks have no layer colour
            }
        }
        assertTrue(source.layers.size == 4)
    }
}
