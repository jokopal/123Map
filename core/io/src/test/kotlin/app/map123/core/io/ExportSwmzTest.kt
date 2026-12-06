package app.map123.core.io

import android.database.sqlite.SQLiteDatabase
import app.map123.core.io.imports.ImportFormat
import app.map123.core.io.imports.ImportWarningKind
import app.map123.core.io.imports.ImportedGeometry
import app.map123.core.io.imports.Importer
import app.map123.core.io.imports.ProjectImporter
import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import app.map123.core.model.ProjectAttributeType
import app.map123.core.storage.MEDIA_DIR
import app.map123.core.storage.ProjectStore
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

/** E-02: SW Maps archives as SwMapsLib's SwmzWriter and SwMapsV2Writer write them, read back by our SwMapsReader. */
@RunWith(RobolectricTestRunner::class)
class ExportSwmzTest {
    private lateinit var root: File
    private lateinit var sample: SampleProject

    @Before fun setUp() {
        root = Files.createTempDirectory("swmz").toFile()
        sample = SampleProject(ProjectStore(File(root, "projects"), "dev"))
    }

    @After fun tearDown() {
        sample.db.close()
        root.deleteRecursively()
    }

    private fun export(options: ExportOptions = ExportOptions(includeMedia = true), dir: String = "out") =
        Exporter.export(sample.db, ExportFormat.SWMZ, options, File(root, dir))

    private fun entries(f: File) = ZipFile(f).use { z -> z.entries().asSequence().map { it.name }.toList() }

    /** The database inside, opened read-only. */
    private fun <T> database(f: File, block: (SQLiteDatabase) -> T): T {
        val copy = File(root, "copy${System.nanoTime()}.db")
        ZipFile(f).use { z -> z.getInputStream(z.entries().asSequence().first { it.name.endsWith(".swm2") }).use { i -> copy.outputStream().use { i.copyTo(it) } } }
        return SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READONLY).use(block)
    }

    private fun SQLiteDatabase.strings(sql: String): List<String> = rawQuery(sql, null).use { c -> List(c.count) { c.moveToPosition(it); c.getString(0) } }

    @Test fun oneArchiveInSwMapsLibsLayout() {
        sample.addPhotos()
        val files = export()
        assertEquals(listOf("Contoh_Ekspor.swmz"), files.map { it.name })
        assertEquals(listOf("Projects/Contoh_Ekspor.swm2", "Photos/p1.jpg", "Photos/titik1.jpg"), entries(files[0]))
        database(files[0]) { db ->
            assertEquals(115, db.version)
            val tables = db.strings("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name")
            assertEquals(
                listOf("attribute_fields", "attribute_values", "external_layers", "feature_layers", "features", "layer_style", "photos", "points", "project_attributes", "project_info", "tracks"),
                tables,
            )
            assertEquals(
                listOf("uuid", "fid", "seq", "lat", "lon", "elv", "ortho_ht", "time", "start_time", "instrument_ht", "fix_quality", "speed", "snap_id", "bearing", "accuracy_h", "accuracy_v", "pos_data", "additional_data"),
                db.strings("SELECT name FROM pragma_table_info('points')"),
            )
            assertEquals(listOf("4"), db.strings("SELECT fix_quality FROM points WHERE fid = (SELECT uuid FROM features WHERE name = 'P1')"))
            assertEquals(listOf("701.5"), db.strings("SELECT value FROM attribute_values v JOIN attribute_fields f ON f.uuid = v.field_id WHERE f.field_name = 'Tinggi' AND v.item_id = (SELECT uuid FROM features WHERE name = 'P1')"))
            assertEquals(listOf("titik1.jpg"), db.strings("SELECT photo_path FROM photos"))
            assertEquals("deleted rows stay out", listOf("Bidang Tanah", "Jalan", "Patok Batas"), db.strings("SELECT name FROM feature_layers ORDER BY name"))
            assertEquals(listOf("0", "1", "2"), db.strings("SELECT seq FROM points WHERE fid = (SELECT uuid FROM features WHERE name = 'Ruas 1') ORDER BY seq"))
        }
    }

    @Test fun readBackByOurReaderAndIntoAProject() {
        sample.addPhotos()
        val file = export().single()
        val r = Importer.read(file, file.name)
        assertEquals(ImportFormat.SWMAPS, r.format)
        assertEquals(listOf("Patok Batas", "Jalan", "Bidang Tanah", "Photo points", "Tracks"), r.layers.map { it.name }.sortedBy { listOf("Patok Batas", "Jalan", "Bidang Tanah", "Photo points", "Tracks").indexOf(it) })
        fun layer(name: String) = r.layers.single { it.name == name }
        val patok = layer("Patok Batas")
        assertEquals(0xFF4A1F5E.toInt(), patok.color)
        assertEquals(listOf("Kode Patok", "Tinggi", "Foto", "Keterangan Panjang", "Keterangan Pendek"), patok.fields.take(5).map { it.name })
        assertEquals(listOf(AttributeType.TEXT, AttributeType.NUMERIC, AttributeType.PHOTO), patok.fields.take(3).map { it.type })
        assertEquals(listOf("P1", "P2", "P3"), patok.features.map { it.name })
        val p1 = patok.features[0]
        assertEquals("dekat \"pagar\", sisi utara", p1.remarks)
        assertEquals("BPN-01", p1.attributes["Kode Patok"])
        assertEquals("701.5", p1.attributes["Tinggi"])
        assertEquals("p1.jpg", p1.attributes["Foto"])
        assertEquals("Batas desa Cibiru – Cileunyi", p1.attributes["Keterangan Panjang"])
        assertEquals("4 (RTK Fix)", p1.attributes["fix_quality"])
        assertEquals("687.245", p1.attributes["ortho_ht"])
        assertEquals("1.8", p1.attributes["instrument_ht"])
        assertEquals("2025-11-28T03:20:00Z", p1.attributes["time"])
        val point = (p1.geometry as ImportedGeometry.Points).points.single()
        // Bit for bit what the project holds.
        assertEquals(-6.9147 - 1e-4, point.lat, 0.0)
        assertEquals(107.6098 + 1e-4, point.lon, 0.0)
        assertEquals("elv is the ellipsoidal height", 712.345, point.height!!, 0.0)
        val jalan = layer("Jalan")
        assertEquals(3, (jalan.features.single().geometry as ImportedGeometry.Lines).lines.single().size)
        assertEquals(mapOf("Lebar Jalan" to "4.5"), jalan.features.single().attributes)
        val bidang = layer("Bidang Tanah")
        assertEquals(4, (bidang.features[0].geometry as ImportedGeometry.Polygons).polygons.single().single().size)
        assertEquals(1, r.warnings.filter { it.kind == ImportWarningKind.INCOMPLETE_GEOMETRY }.sumOf { it.count })
        val track = layer("Tracks").features.single()
        assertEquals("Track pagi", track.name)
        assertEquals(4, (track.geometry as ImportedGeometry.Lines).lines.single().size)
        assertEquals(0xFF1565C0.toInt(), layer("Tracks").color)
        val photo = layer("Photo points").features.single()
        assertEquals("ke arah utara", photo.remarks)
        assertEquals("titik1.jpg", photo.attributes["photo"])
        assertEquals(0, r.warnings.filter { it.kind == ImportWarningKind.MEDIA_MISSING }.sumOf { it.count })
        assertEquals(listOf("Surveyor"), r.projectAttributes.map { it.name })
        assertEquals(ProjectAttributeType.TEXT, r.projectAttributes[0].type)
        assertTrue(r.projectAttributes[0].required)
        assertEquals(40, r.projectAttributes[0].maxLength)

        // And on into another project, photos included.
        ProjectStore(File(root, "other"), "dev").create("Q").use { q ->
            ProjectImporter.import(q, r, defaultColor = 0, media = file)
            val media = File(q.file.parentFile, MEDIA_DIR)
            assertArrayEquals(byteArrayOf(-1, -40, -1, -39), File(media, "swmaps/p1.jpg").readBytes())
            assertTrue(File(media, "swmaps/titik1.jpg").isFile)
        }
    }

    @Test fun choicesAndChecklistsUseSwMapsLibsSeparator() {
        val l = sample.db.addLayer("Survei", GeometryType.POINT, 0xFF000000.toInt())
        val jenis = sample.db.addField(l.meta.uuid, "Jenis", AttributeType.OPTIONS, listOf("Sawah", "Kebun"))
        val cek = sample.db.addField(l.meta.uuid, "Cek", AttributeType.CHECKLIST, listOf("Air", "Listrik", "Jalan"))
        val f = sample.db.newFeature(l.meta.uuid, "S1")
        sample.db.appendVertex(l.meta.uuid, f.meta.uuid, sample.db.features(sample.patok.meta.uuid)[0].vertices[0])
        sample.db.setAttribute(l.meta.uuid, f.meta.uuid, jenis.meta.uuid, "Kebun")
        sample.db.setAttribute(l.meta.uuid, f.meta.uuid, cek.meta.uuid, "Air, Jalan")
        val file = export(ExportOptions(layerUuids = setOf(l.meta.uuid), includeTracks = false)).single()
        database(file) { db ->
            assertEquals(listOf("Sawah||Kebun", "Air||Listrik||Jalan"), db.strings("SELECT field_choices FROM attribute_fields ORDER BY rowid"))
            assertEquals(listOf("Kebun", "Air||Jalan"), db.strings("SELECT value FROM attribute_values ORDER BY rowid"))
            assertEquals(listOf("OPTIONS", "CHECKLIST"), db.strings("SELECT data_type FROM attribute_values ORDER BY rowid"))
        }
        val s = Importer.read(file, file.name).layers.single().features.single()
        assertEquals(mapOf("Jenis" to "Kebun", "Cek" to "Air, Jalan"), s.attributes.filterKeys { it == "Jenis" || it == "Cek" })
    }

    @Test fun namesAreUniqueWhereTheFormatSaysSo() {
        sample.db.addLayer("patok batas", GeometryType.POINT, 0)
        sample.db.startTrack("Track pagi", 0)
        // Two photos of the same name in different folders, and one whose file is gone.
        val lain = File(sample.db.file.parentFile, "$MEDIA_DIR/lain/p1.jpg").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(5)) }
        val foto = sample.db.fields(sample.patok.meta.uuid).single { it.name == "Foto" }
        val (_, p2, p3) = sample.db.features(sample.patok.meta.uuid)
        sample.db.setAttribute(sample.patok.meta.uuid, p2.meta.uuid, foto.meta.uuid, "lain/p1.jpg")
        sample.db.setAttribute(sample.patok.meta.uuid, p3.meta.uuid, foto.meta.uuid, "hilang/p1.jpg")
        val file = export().single()
        assertEquals(listOf("Projects/Contoh_Ekspor.swm2", "Photos/p1.jpg", "Photos/p1_2.jpg"), entries(file))
        assertArrayEquals(lain.readBytes(), ZipFile(file).use { z -> z.getInputStream(z.getEntry("Photos/p1_2.jpg")).readBytes() })
        database(file) { db ->
            assertEquals(listOf("Patok Batas", "patok batas_2"), db.strings("SELECT name FROM feature_layers WHERE name LIKE 'patok%' ORDER BY rowid"))
            assertEquals(listOf("Track pagi", "Track pagi_2"), db.strings("SELECT name FROM tracks ORDER BY rowid"))
        }
        val r = Importer.read(file, file.name)
        assertEquals("a missing file gets a name of its own", listOf("p1.jpg", "p1_2.jpg", "p1_3.jpg"), r.layers.single { it.name == "Patok Batas" }.features.map { it.attributes["Foto"] })
        assertEquals(1, r.warnings.filter { it.kind == ImportWarningKind.MEDIA_MISSING }.sumOf { it.count })
    }

    @Test fun optionsAreFollowed() {
        sample.addPhotos()
        val bare = export(ExportOptions(includeMedia = false, epsg = 32748), "bare")
        assertEquals("WGS84 only: no CRS note", listOf("Contoh_Ekspor.swmz"), bare.map { it.name })
        assertEquals(listOf("Projects/Contoh_Ekspor.swm2"), entries(bare[0]))
        database(bare[0]) { db -> assertEquals(listOf("p1.jpg"), db.strings("SELECT value FROM attribute_values WHERE data_type = 'PHOTO'")) }
        val some = export(ExportOptions(layerUuids = setOf(sample.jalan.meta.uuid), includeTracks = false, includePhotos = false), "some").single()
        database(some) { db ->
            assertEquals(listOf("Jalan"), db.strings("SELECT name FROM feature_layers"))
            assertEquals(listOf("0"), db.strings("SELECT count(*) FROM tracks"))
            assertEquals(listOf("0"), db.strings("SELECT count(*) FROM photos"))
        }
        val none = export(ExportOptions(from = 0, to = 1), "none").single()
        database(none) { db -> assertEquals(listOf("0"), db.strings("SELECT count(*) FROM features")) }
        assertFalse(entries(none).any { it.startsWith("Photos/") })
    }
}
