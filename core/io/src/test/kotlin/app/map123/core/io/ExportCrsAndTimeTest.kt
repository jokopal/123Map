package app.map123.core.io

import android.database.sqlite.SQLiteDatabase
import app.map123.core.io.imports.ImportFormat
import app.map123.core.io.imports.ImportedGeometry
import app.map123.core.io.imports.ImportedPoint
import app.map123.core.io.imports.Importer
import app.map123.core.model.GeometryType
import app.map123.core.storage.ProjectStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipFile

/** E-03: target CRS and time range. GDAL checks the same files in scripts/verify-export.sh. */
@RunWith(RobolectricTestRunner::class)
class ExportCrsAndTimeTest {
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

    private fun export(format: ExportFormat, options: ExportOptions) = Exporter.export(sample.db, format, options, out)

    private fun rows(f: File) = f.readText().removePrefix("﻿").split("\r\n").filter { it.isNotEmpty() }

    // ---- CRS ----

    @Test fun csvGetsTargetColumnsAndKeepsLatLon() {
        val files = export(ExportFormat.CSV, ExportOptions(includeTracks = false, epsg = 32748))
        assertEquals(listOf("Patok_Batas.csv", "Jalan.csv", "Bidang_Tanah.csv", "Contoh_Ekspor_crs.txt"), files.map { it.name })
        val patok = rows(files[0])
        assertTrue(patok[0].endsWith(",x_32748,y_32748"))
        assertTrue(patok[0].contains(",lat,lon,"))
        assertTrue(patok[1], patok[1].endsWith(",788415.6219,9234878.4224")) // cs2cs, 107.6099 -6.9148
        assertTrue(patok[1], Regex(""",-6\.9148\d*,107\.6099\d*,""").containsMatchIn(patok[1]))
        val bidang = rows(files[2])
        assertTrue(bidang[0].endsWith(",WKT,wkt_32748"))
        assertTrue(bidang[1], Regex("""POLYGON \(\(107\.6098 -6\.9147, .*POLYGON \(\(788404\.6243 9234889\.5489, .*, 788404\.6243 9234889\.5489\)\)"$""").containsMatchIn(bidang[1]))
        assertTrue(bidang[2].endsWith(",,")) // incomplete: both empty
        assertTrue(files[3].readText().startsWith("EPSG:32748 WGS 84 / UTM zone 48S\n"))
    }

    @Test fun geographicTargetAndDatumNote() {
        val files = export(ExportFormat.CSV, ExportOptions(layerUuids = setOf(sample.patok.meta.uuid), includeTracks = false, epsg = 4755))
        assertTrue(rows(files[0])[1].endsWith(",107.609900000,-6.914800000"))
        assertTrue(files[1].readText().contains("no datum or epoch transformation"))
        assertFalse(export(ExportFormat.CSV, ExportOptions(epsg = 32748)).last().readText().contains("no datum"))
    }

    @Test fun csvColumnNameClashIsResolved() {
        sample.db.addField(sample.patok.meta.uuid, "X_32748", app.map123.core.model.AttributeType.TEXT)
        val header = rows(export(ExportFormat.CSV, ExportOptions(epsg = 32748))[0])[0]
        assertTrue(header, header.endsWith(",x_32748_2,y_32748"))
    }

    @Test fun shapefileInTm3() {
        val zips = export(ExportFormat.SHAPEFILE, ExportOptions(epsg = 23834))
        assertEquals("Contoh_Ekspor_crs.txt", zips.last().name)
        ZipFile(zips[2]).use { z ->
            val prj = z.getInputStream(z.getEntry("Bidang_Tanah.prj")).readBytes().decodeToString()
            assertTrue(prj, prj.startsWith("PROJCS[\"DGN_1995_Indonesia_TM-3_Zone_48.2\",GEOGCS[\"GCS_DGN_1995\""))
            val shp = ByteBuffer.wrap(z.getInputStream(z.getEntry("Bidang_Tanah.shp")).readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            val box = (0..3).map { shp.getDouble(36 + 8 * it) }
            assertTrue("$box", box[0] in 322_000.0..323_000.0 && box[1] in 735_000.0..736_000.0)
            assertTrue(box[2] - box[0] in 110.0..111.5 && box[3] - box[1] in 88.0..89.5) // 0.001° and 0.0008°
            // The ring is clockwise on the projected plane as well.
            val start = 100 + 8 + 44 + 4
            val ring = (0 until 5).map { shp.getDouble(start + 16 * it) to shp.getDouble(start + 16 * it + 8) }
            assertEquals(ring.first(), ring.last())
            assertTrue((0 until 4).sumOf { (ring[it + 1].first - ring[it].first) * (ring[it + 1].second + ring[it].second - 1_470_000.0) } > 0)
        }
    }

    /** What is written in every CRS comes back to the same place. */
    @Test fun importerReadsProjectedShapefilesAndGeoPackagesBack() {
        for (epsg in listOf(32748, 23834, 23878, 9489, 9470, 4755, 3857)) {
            for (f in export(ExportFormat.SHAPEFILE, ExportOptions(epsg = epsg, includeTracks = false)).filter { it.extension == "zip" }) {
                check(epsg, Importer.read(f, f.name).also { assertEquals(ImportFormat.SHAPEFILE, it.format) }.layers.single().features[0].geometry!!)
            }
            val g = export(ExportFormat.GEOPACKAGE, ExportOptions(epsg = epsg)).single()
            val layers = Importer.read(g, g.name).layers
            assertEquals(4, layers.size)
            val (tracks, others) = layers.partition { it.name.equals("tracks", ignoreCase = true) }
            others.forEach { check(epsg, it.features[0].geometry!!) }
            val start = (tracks.single().features.single().geometry as ImportedGeometry.Lines).lines[0][0]
            assertEquals(-6.914, start.lat, 1e-10)
            assertEquals(107.609, start.lon, 1e-10)
        }
    }

    private fun check(epsg: Int, g: ImportedGeometry) {
        val p: ImportedPoint = when (g) {
            is ImportedGeometry.Points -> g.points[0]
            is ImportedGeometry.Lines -> g.lines[0][0]
            is ImportedGeometry.Polygons -> g.polygons[0][0].minBy { (it.lat + 6.9147) * (it.lat + 6.9147) + (it.lon - 107.6098) * (it.lon - 107.6098) }
        }
        val (lat, lon) = if (g is ImportedGeometry.Points) -6.9148 to 107.6099 else -6.9147 to 107.6098
        assertEquals("EPSG:$epsg $g", lat, p.lat, 1e-10)
        assertEquals("EPSG:$epsg $g", lon, p.lon, 1e-10)
    }

    @Test fun geoPackageDeclaresTheCrs() {
        val f = export(ExportFormat.GEOPACKAGE, ExportOptions(epsg = 9489)).single() // the note is inside
        SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT DISTINCT srs_id FROM gpkg_geometry_columns", null).use { c -> assertEquals(1, c.count); c.moveToFirst(); assertEquals(9489, c.getInt(0)) }
            db.rawQuery("SELECT definition FROM gpkg_spatial_ref_sys WHERE srs_id = 9489", null).use { c -> c.moveToFirst(); assertTrue(c.getString(0).contains("SRGI2013 / UTM zone 49S")) }
        }
    }

    @Test fun wgs84FormatsIgnoreTheCrs() {
        for (format in listOf(ExportFormat.GEOJSON, ExportFormat.GPX, ExportFormat.KML)) {
            val plain = export(format, ExportOptions()).map { it.name to it.readText() }
            assertEquals(plain, export(format, ExportOptions(epsg = 32748)).map { it.name to it.readText() })
        }
    }

    @Test fun unusableCrsIsATypedErrorAndWritesNothing() {
        for (format in listOf(ExportFormat.SHAPEFILE, ExportFormat.CSV, ExportFormat.GEOPACKAGE)) {
            val unknown = assertThrows(ExportException::class.java) { export(format, ExportOptions(epsg = 23888)) }
            assertEquals(ExportError.CRS_UNSUPPORTED, unknown.error)
            val far = assertThrows(ExportException::class.java) { export(format, ExportOptions(epsg = 32654)) }
            assertEquals(ExportError.OUTSIDE_CRS, far.error)
            assertEquals(7, far.count) // 3 points, 1 line, 2 polygons, 1 track
            assertTrue(IOException::class.java.isInstance(far))
            assertFalse(out.exists())
        }
        // Only what is exported counts.
        sample.db.newFeature(sample.jalan.meta.uuid, "jauh").let { f ->
            sample.db.appendVertex(sample.jalan.meta.uuid, f.meta.uuid, sample.db.features(sample.patok.meta.uuid)[0].vertices[0].copy(lon = 140.0))
        }
        export(ExportFormat.CSV, ExportOptions(layerUuids = setOf(sample.patok.meta.uuid), epsg = 32748))
        assertEquals(1, assertThrows(ExportException::class.java) { export(ExportFormat.CSV, ExportOptions(epsg = 32748)) }.count)
    }

    // ---- time ----

    private fun timed(layer: String, name: String, vararg times: Long) {
        val f = sample.db.newFeature(layer, name).meta.uuid
        val v = sample.db.features(sample.patok.meta.uuid)[0].vertices[0]
        times.forEachIndexed { i, t -> sample.db.appendVertex(layer, f, v.copy(time = t, lat = v.lat + i * 1e-4)) }
    }

    @Test fun timeRangeIsTheSameInEveryFormat() {
        val titik = sample.db.addLayer("Waktu", GeometryType.POINT, 0).meta.uuid
        timed(titik, "a", 999)
        timed(titik, "b", 1000)
        timed(titik, "c", 2000)
        timed(titik, "d", 2001)
        val garis = sample.db.addLayer("Garis", GeometryType.LINE, 0).meta.uuid
        timed(garis, "masuk", 1500, 9000) // whole, although it ends outside
        timed(garis, "keluar", 500, 1500)
        val t = sample.db.startTrack("Track uji", 0).meta.uuid
        val v = sample.db.features(sample.patok.meta.uuid)[0].vertices[0]
        for (time in listOf(1000L, 5000L, 9000L)) sample.db.appendTrackVertex(t, v.copy(time = time, lat = v.lat + time * 1e-7))
        val options = ExportOptions(from = 1000, to = 2000)
        val expected = mapOf("Waktu" to listOf("b", "c"), "Garis" to listOf("masuk"), "Tracks" to listOf("Track uji"), "tracks" to listOf("Track uji"))

        for (format in listOf(ExportFormat.GEOJSON, ExportFormat.SHAPEFILE, ExportFormat.CSV, ExportFormat.GEOPACKAGE)) {
            val found = HashMap<String, List<String>>()
            for (f in export(format, options)) {
                val layers = runCatching { Importer.read(f, f.name).layers }.getOrDefault(emptyList()) // a layer may be empty now
                for (l in layers) found[l.name] = l.features.map { it.name }
                layers.firstOrNull { it.name.equals("tracks", ignoreCase = true) }?.let {
                    assertEquals("$format", 3, (it.features.single().geometry as ImportedGeometry.Lines).lines.single().size)
                }
            }
            val nonEmpty = found.filterValues { it.isNotEmpty() }
            assertEquals("$format $nonEmpty", expected.filterKeys { it in nonEmpty }, nonEmpty)
            assertEquals("$format", 3, nonEmpty.size)
        }
        for (format in listOf(ExportFormat.GPX, ExportFormat.KML)) {
            val text = export(format, options).single().readText()
            for (name in listOf("b", "c", "masuk", "Track uji")) assertTrue("$format $name", text.contains("<name>$name</name>"))
            for (name in listOf("a", "d", "keluar", "Track pagi", "P1")) assertFalse("$format $name", text.contains("<name>$name</name>"))
        }
    }

    @Test fun mediaOfFilteredFeaturesIsNotExported() {
        val all = export(ExportFormat.GEOPACKAGE, ExportOptions(includeMedia = true))
        assertEquals(2, all.size)
        assertEquals(1, export(ExportFormat.GEOPACKAGE, ExportOptions(includeMedia = true, to = 5)).size)
        assertEquals(0, export(ExportFormat.CSV, ExportOptions(includeMedia = true, to = 5)).count { it.name.endsWith("_media.zip") })
    }
}
