package app.map123.core.io

import android.database.sqlite.SQLiteDatabase
import app.map123.core.io.imports.ImportedGeometry
import app.map123.core.io.imports.Importer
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
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

/** C-09: photo points in every export format, as a point table "Foto". */
@RunWith(RobolectricTestRunner::class)
class ExportPhotosTest {
    private lateinit var root: File
    private lateinit var out: File
    private lateinit var sample: SampleProject

    @Before fun setUp() {
        root = Files.createTempDirectory("export").toFile()
        out = File(root, "out")
        var now = 1_764_300_000_000L
        sample = SampleProject(ProjectStore(File(root, "projects"), "dev") { now++ })
        sample.addPhotos()
    }

    @After fun tearDown() {
        sample.db.close()
        root.deleteRecursively()
    }

    private fun export(format: ExportFormat, options: ExportOptions = ExportOptions()) = Exporter.export(sample.db, format, options, out)

    @Test fun everyFileFormatGetsAPhotoTable() {
        val geojson = export(ExportFormat.GEOJSON)
        assertEquals("Foto.geojson", geojson.last().name)
        val features = JSONObject(geojson.last().readText()).getJSONArray("features")
        assertEquals(1, features.length()) // the deleted photo is not exported
        val f = features.getJSONObject(0)
        assertEquals("foto/titik1.jpg", f.getJSONObject("properties").getString("photo"))
        assertEquals("titik1.jpg", f.getJSONObject("properties").getString("name"))
        assertEquals("ke arah utara", f.getJSONObject("properties").getString("remarks"))
        assertEquals("RTK_FIX", f.getJSONObject("properties").getString("fix"))
        assertEquals(107.6105, f.getJSONObject("geometry").getJSONArray("coordinates").getDouble(0), 0.0)

        val point = Importer.read(geojson.last(), "Foto.geojson").layers.single()
        assertEquals(GeometryType.POINT, point.geometryType)
        assertEquals(-6.9152, (point.features.single().geometry as ImportedGeometry.Points).points.single().lat, 1e-12)

        assertEquals("Foto.csv", export(ExportFormat.CSV).last().name)
        assertEquals("Foto.zip", export(ExportFormat.SHAPEFILE).last().name)
        assertTrue(export(ExportFormat.GPX).single().readText().contains("<name>titik1.jpg</name>"))
        val kml = export(ExportFormat.KML).single().readText()
        assertTrue(kml.contains("<Folder><name>Foto</name>"))
        assertFalse(kml.contains("hapus.jpg"))
    }

    @Test fun kmzShowsThePhotoAndTheMediaZipHoldsIt() {
        ZipFile(export(ExportFormat.KMZ, ExportOptions(includeMedia = true)).single()).use { z ->
            assertNotNull(z.getEntry("files/foto/titik1.jpg"))
            assertTrue(z.getInputStream(z.getEntry("doc.kml")).readBytes().decodeToString().contains("<img src=\"files/foto/titik1.jpg\""))
        }
        val files = export(ExportFormat.GEOJSON, ExportOptions(layerUuids = emptySet(), includeTracks = false, includeMedia = true))
        assertEquals(listOf("Foto.geojson", "Contoh_Ekspor_media.zip"), files.map { it.name })
        ZipFile(files[1]).use { assertEquals(listOf("media/foto/titik1.jpg"), it.entries().toList().map { e -> e.name }) }
    }

    @Test fun geoPackageKeepsPhotosAsAPointLayer() {
        val g = export(ExportFormat.GEOPACKAGE).single()
        val foto = Importer.read(g, g.name).layers.single { it.name == "Foto" }
        assertEquals("foto/titik1.jpg", foto.features.single().attributes["path"])
        val none = export(ExportFormat.GEOPACKAGE, ExportOptions(includePhotos = false)).single()
        SQLiteDatabase.openDatabase(none.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT COUNT(*) FROM m123_photos", null).use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
        }
    }

    @Test fun withoutPhotosOrWithoutChoiceThereIsNoTable() {
        assertFalse(export(ExportFormat.GEOJSON, ExportOptions(includePhotos = false)).any { it.name.startsWith("Foto") })
        assertFalse(export(ExportFormat.GEOJSON, ExportOptions(to = 5)).any { it.name.startsWith("Foto") }) // time of the vertex counts
        assertTrue(export(ExportFormat.GEOJSON, ExportOptions(from = 1_764_300_000_000L)).any { it.name == "Foto.geojson" })
    }

    @Test fun nameIsUniqueNextToALayerCalledFoto() {
        sample.db.addLayer("Foto", GeometryType.POINT, 0)
        val names = export(ExportFormat.GEOJSON).map { it.name }
        assertEquals(listOf("Foto.geojson", "Foto_2.geojson"), names.filter { it.startsWith("Foto") })
        assertEquals("Foto_2", JSONObject(File(out, "Foto_2.geojson").readText()).getString("name"))
    }

    @Test fun photoOutsideTheCrsCounts() {
        val e = runCatching { export(ExportFormat.CSV, ExportOptions(epsg = 32654)) }.exceptionOrNull() as ExportException
        assertEquals(8, e.count) // 3 points, 1 line, 2 polygons, 1 track, 1 photo
    }
}
