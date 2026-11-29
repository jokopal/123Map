package app.map123.core.storage

import android.database.sqlite.SQLiteDatabase
import app.map123.core.model.AttributeType
import app.map123.core.model.CoordinateSource
import app.map123.core.model.FixQuality
import app.map123.core.model.GeometryType
import app.map123.core.model.HeightSource
import app.map123.core.model.LatLon
import app.map123.core.model.SyncMeta
import app.map123.core.model.Vertex
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
class ProjectStoreTest {
    private lateinit var root: File
    private var now = 1_764_300_000_000L
    private lateinit var store: ProjectStore

    @Before fun setUp() {
        root = Files.createTempDirectory("projects").toFile()
        store = ProjectStore(root, "device-A") { now++ }
    }

    @After fun tearDown() {
        root.deleteRecursively()
    }

    private fun v(lat: Double, lon: Double, fix: FixQuality = FixQuality.RTK_FIX) = Vertex(
        meta = SyncMeta("ignored", 0, 0, "x"), featureUuid = "ignored", seq = -1, lat = lat, lon = lon,
        ellipsoidHeight = 712.3, geoidSeparation = 25.1, orthoHeight = 687.2, heightSource = HeightSource.RECEIVER,
        speed = 0.1, bearing = 90.0, time = now, startTime = null, accuracyH = 0.012, accuracyV = 0.021, fixQuality = fix,
        antennaHeight = 1.8, satellites = 22, hdop = 0.6, pdop = 1.1, source = CoordinateSource.GNSS,
        frame = "SRGI2013", epoch = 2012.0, rawPosition = "\$GNGGA,...",
    )

    @Test fun createListOpenDelete() {
        val p = store.create("Batas Desa Cibiru", "uji")
        val uuid = p.project.meta.uuid
        assertEquals("Batas Desa Cibiru", p.project.name)
        assertEquals(SCHEMA_VERSION, p.schemaVersion)
        p.close()
        store.create("Kedua").close()
        assertEquals(listOf("Kedua", "Batas Desa Cibiru"), store.list().map { it.name })
        store.open(uuid).use { assertEquals("uji", it.project.description) }
        assertTrue(store.delete(uuid))
        assertEquals(listOf("Kedua"), store.list().map { it.name })
        assertThrows(java.io.IOException::class.java) { store.open(uuid) }
    }

    @Test fun fileIsAGeoPackage() {
        val p = store.create("P")
        val db = p.db
        db.rawQuery("PRAGMA application_id", null).use { it.moveToFirst(); assertEquals(0x47504B47, it.getInt(0)) }
        assertEquals(10400, db.version)
        db.rawQuery("PRAGMA journal_mode", null).use { it.moveToFirst(); assertEquals("wal", it.getString(0)) }
        db.rawQuery("SELECT COUNT(*) FROM gpkg_spatial_ref_sys WHERE srs_id IN (-1, 0, 4326)", null).use { it.moveToFirst(); assertEquals(3, it.getInt(0)) }
        p.close()
    }

    @Test fun layersFeaturesVerticesAndGeometry() {
        store.create("P").use { p ->
            val line = p.addLayer("Jalan Desa", GeometryType.LINE, 0xFF4A1F5E.toInt())
            val f = p.newFeature(line.meta.uuid, "Ruas 1")
            assertNull(geom(p, "Jalan_Desa", f.meta.uuid)) // no vertices yet
            p.appendVertex(line.meta.uuid, f.meta.uuid, v(-6.9147, 107.6098))
            assertNull(geom(p, "Jalan_Desa", f.meta.uuid)) // one vertex is not a line
            val second = p.appendVertex(line.meta.uuid, f.meta.uuid, v(-6.9150, 107.6102, FixQuality.RTK_FLOAT))
            assertEquals(1, second.seq)
            assertEquals(
                GeometryType.LINE to listOf(LatLon(-6.9147, 107.6098), LatLon(-6.9150, 107.6102)),
                GpkgGeometry.decode(geom(p, "Jalan_Desa", f.meta.uuid)),
            )
            val loaded = p.features(line.meta.uuid).single()
            assertEquals("Ruas 1", loaded.name)
            assertEquals(listOf(0, 1), loaded.vertices.map { it.seq })
            val first = loaded.vertices[0]
            assertEquals("SRGI2013", first.frame) // receiver frame kept as sent (K-05)
            assertEquals(2012.0, first.epoch!!, 0.0)
            assertEquals(0.012, first.accuracyH!!, 0.0)
            assertEquals(FixQuality.RTK_FLOAT, loaded.vertices[1].fixQuality)
            // Undo last point: geometry falls back to NULL.
            p.deleteVertex(line.meta.uuid, f.meta.uuid, second.meta.uuid)
            assertNull(geom(p, "Jalan_Desa", f.meta.uuid))
            assertEquals(1, p.features(line.meta.uuid).single().vertices.size)
        }
    }

    @Test fun layerTableNamesAreUniqueAndSafe() {
        store.create("P").use { p ->
            val a = p.addLayer("Patok", GeometryType.POINT, 0)
            val b = p.addLayer("patok", GeometryType.POINT, 0)
            val c = p.addLayer("tracks", GeometryType.LINE, 0)
            val d = p.addLayer("'; DROP TABLE m123_project; --", GeometryType.POLYGON, 0)
            val tables = p.db.rawQuery("SELECT table_name FROM m123_layers ORDER BY fid", null).use { cur ->
                generateSequence { if (cur.moveToNext()) cur.getString(0) else null }.toList()
            }
            assertEquals(listOf("Patok", "patok_2", "tracks_2", "DROP_TABLE_m123_project"), tables)
            assertEquals(4, p.layers().size)
            assertEquals("P", p.project.name) // nothing was dropped
            listOf(a, b, c, d).forEach { p.newFeature(it.meta.uuid) }
        }
    }

    @Test(timeout = 20_000) fun layerNamesWithAReservedPrefix() {
        store.create("P").use { p ->
            for (name in listOf("m123_vertices", "GPKG_contents", "sqlite_x", "rtree_a", "m123", "m123_vertices")) p.addLayer(name, GeometryType.POINT, 0)
            val tables = p.db.rawQuery("SELECT table_name FROM m123_layers ORDER BY fid", null).use { c ->
                generateSequence { if (c.moveToNext()) c.getString(0) else null }.toList()
            }
            assertEquals(listOf("layer_m123_vertices", "layer_GPKG_contents", "layer_sqlite_x", "layer_rtree_a", "layer_m123", "layer_m123_vertices_2"), tables)
            assertEquals("m123_vertices", p.layers().first().name)
        }
    }

    @Test fun attributesAreStoredAndMirroredToColumns() {
        store.create("P").use { p ->
            val layer = p.addLayer("Patok", GeometryType.POINT, 0)
            val kode = p.addField(layer.meta.uuid, "Kode Patok", AttributeType.TEXT)
            val tinggi = p.addField(layer.meta.uuid, "Tinggi", AttributeType.NUMERIC)
            val clash = p.addField(layer.meta.uuid, "name", AttributeType.TEXT) // collides with a core column
            val f = p.newFeature(layer.meta.uuid, "P1")
            p.setAttribute(layer.meta.uuid, f.meta.uuid, kode.meta.uuid, "BPN-01")
            p.setAttribute(layer.meta.uuid, f.meta.uuid, tinggi.meta.uuid, "1,25")
            p.setAttribute(layer.meta.uuid, f.meta.uuid, kode.meta.uuid, "BPN-02") // update, not duplicate
            p.setAttribute(layer.meta.uuid, f.meta.uuid, clash.meta.uuid, "x")
            p.db.rawQuery("SELECT \"Kode_Patok\", \"Tinggi\", \"name_2\", name FROM \"Patok\"", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("BPN-02", c.getString(0))
                assertEquals(1.25, c.getDouble(1), 0.0)
                assertEquals("x", c.getString(2))
                assertEquals("P1", c.getString(3))
            }
            val values = p.features(layer.meta.uuid).single().attributes.associate { it.fieldUuid to it.value }
            assertEquals(mapOf(kode.meta.uuid to "BPN-02", tinggi.meta.uuid to "1,25", clash.meta.uuid to "x"), values)
            assertEquals(listOf("Kode Patok", "Tinggi", "name"), p.fields(layer.meta.uuid).map { it.name })
        }
    }

    @Test fun softDeleteHidesButKeepsRows() {
        store.create("P").use { p ->
            val layer = p.addLayer("Patok", GeometryType.POINT, 0)
            val f = p.newFeature(layer.meta.uuid)
            p.appendVertex(layer.meta.uuid, f.meta.uuid, v(-6.9, 107.6))
            p.deleteFeature(layer.meta.uuid, f.meta.uuid)
            assertTrue(p.features(layer.meta.uuid).isEmpty())
            p.db.rawQuery("SELECT deleted FROM \"Patok\"", null).use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
            p.deleteLayer(layer.meta.uuid)
            assertTrue(p.layers().isEmpty())
        }
    }

    @Test fun tracksRecordAsLines() {
        store.create("P").use { p ->
            val t = p.startTrack("Track 1", 0xFF4A1F5E.toInt())
            repeat(5) { i -> p.appendTrackVertex(t.meta.uuid, v(-6.9 - i * 1e-4, 107.6)) }
            val loaded = p.tracks().single()
            assertEquals(5, loaded.vertices.size)
            val g = p.db.rawQuery("SELECT geom FROM tracks", null).use { it.moveToFirst(); it.getBlob(0) }
            assertEquals(5, GpkgGeometry.decode(g)!!.second.size)
        }
    }

    /** Process death: copy db + WAL while the connection is still open, as a kill would leave them. */
    @Test fun committedVerticesSurviveProcessDeath() {
        val p = store.create("P")
        val layer = p.addLayer("Patok", GeometryType.LINE, 0)
        val f = p.newFeature(layer.meta.uuid)
        repeat(50) { i -> p.appendVertex(layer.meta.uuid, f.meta.uuid, v(-6.9 + i * 1e-5, 107.6)) }
        val crash = Files.createTempDirectory("crash").toFile()
        for (suffix in listOf("", "-wal", "-shm")) {
            val src = File(p.file.path + suffix)
            if (src.exists()) src.copyTo(File(crash, PROJECT_FILE + suffix))
        }
        assertTrue("WAL holds the recent commits", File(crash, "$PROJECT_FILE-wal").length() > 0)
        SQLiteDatabase.openDatabase(File(crash, PROJECT_FILE).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.rawQuery("SELECT COUNT(*) FROM m123_vertices WHERE deleted = 0", null).use { it.moveToFirst(); assertEquals(50, it.getInt(0)) }
            db.rawQuery("PRAGMA integrity_check", null).use { it.moveToFirst(); assertEquals("ok", it.getString(0)) }
        }
        p.close()
        crash.deleteRecursively()
    }

    @Test fun backupIsSelfContained() {
        store.create("P").use { p ->
            val layer = p.addLayer("Patok", GeometryType.POINT, 0)
            val f = p.newFeature(layer.meta.uuid)
            p.appendVertex(layer.meta.uuid, f.meta.uuid, v(-6.9, 107.6))
            File(p.file.parentFile, "$MEDIA_DIR/foto/a.jpg").apply { parentFile!!.mkdirs(); writeText("jpg") }
            val zip = File(root, "backup.zip")
            store.backup(p, zip)
            // still writable after the backup
            p.appendVertex(layer.meta.uuid, f.meta.uuid, v(-6.8, 107.6))
            val out = Files.createTempDirectory("restore").toFile()
            ZipFile(zip).use { z ->
                assertNotNull(z.getEntry("media/foto/a.jpg"))
                z.getInputStream(z.getEntry(PROJECT_FILE)).use { input -> File(out, PROJECT_FILE).outputStream().use { input.copyTo(it) } }
            }
            SQLiteDatabase.openDatabase(File(out, PROJECT_FILE).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("PRAGMA journal_mode", null).use { it.moveToFirst(); assertEquals("delete", it.getString(0)) }
                db.rawQuery("SELECT COUNT(*) FROM m123_vertices", null).use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
            }
            assertFalse(File(out, "$PROJECT_FILE-wal").exists())
            out.deleteRecursively()
        }
    }

    @Test fun newerSchemaIsRefused() {
        val uuid = store.create("P").use { p ->
            p.db.execSQL("UPDATE m123_project SET schema_version = ${SCHEMA_VERSION + 1}")
            p.project.meta.uuid
        }
        assertThrows(ProjectTooNewException::class.java) { store.open(uuid) }
    }

    @Test fun deleteRejectsPathTricks() {
        assertThrows(IllegalArgumentException::class.java) { store.delete("../x") }
        assertThrows(IllegalArgumentException::class.java) { store.delete("..") }
    }

    /** Writes a realistic project to build/gpkg-sample for checking with GDAL (scripts/verify-gpkg.sh). */
    @Test fun writeSampleForGdal() {
        val outDir = File("build/gpkg-sample").apply { mkdirs() }
        store.create("Contoh 123Map").use { p ->
            val patok = p.addLayer("Patok Batas", GeometryType.POINT, 0xFF4A1F5E.toInt())
            val kode = p.addField(patok.meta.uuid, "Kode", AttributeType.TEXT)
            val tinggi = p.addField(patok.meta.uuid, "Tinggi", AttributeType.NUMERIC)
            for (i in 1..3) {
                val f = p.newFeature(patok.meta.uuid, "P$i")
                p.appendVertex(patok.meta.uuid, f.meta.uuid, v(-6.9147 - i * 1e-4, 107.6098 + i * 1e-4))
                p.setAttribute(patok.meta.uuid, f.meta.uuid, kode.meta.uuid, "BPN-0$i")
                p.setAttribute(patok.meta.uuid, f.meta.uuid, tinggi.meta.uuid, "${700 + i}.5")
            }
            val jalan = p.addLayer("Jalan", GeometryType.LINE, 0)
            p.newFeature(jalan.meta.uuid, "Ruas").let { f ->
                listOf(-6.9147 to 107.6098, -6.9150 to 107.6102, -6.9153 to 107.6100).forEach { (la, lo) -> p.appendVertex(jalan.meta.uuid, f.meta.uuid, v(la, lo)) }
            }
            val bidang = p.addLayer("Bidang Tanah", GeometryType.POLYGON, 0)
            p.newFeature(bidang.meta.uuid, "Bidang 1").let { f ->
                listOf(-6.9147 to 107.6098, -6.9150 to 107.6102, -6.9155 to 107.6095).forEach { (la, lo) -> p.appendVertex(bidang.meta.uuid, f.meta.uuid, v(la, lo)) }
            }
            p.newFeature(bidang.meta.uuid, "Belum lengkap").let { f -> p.appendVertex(bidang.meta.uuid, f.meta.uuid, v(-6.91, 107.61)) }
            val t = p.startTrack("Track pagi", 0)
            repeat(4) { i -> p.appendTrackVertex(t.meta.uuid, v(-6.914 - i * 1e-4, 107.609)) }
            store.backup(p, File(outDir, "sample.zip"))
        }
        ZipFile(File(outDir, "sample.zip")).use { z ->
            z.getInputStream(z.getEntry(PROJECT_FILE)).use { input -> File(outDir, "sample.gpkg").outputStream().use { input.copyTo(it) } }
        }
        assertTrue(File(outDir, "sample.gpkg").length() > 0)
    }

    private fun geom(p: ProjectDb, table: String, uuid: String): ByteArray? =
        p.db.rawQuery("SELECT geom FROM \"$table\" WHERE uuid = ?", arrayOf(uuid)).use { c ->
            c.moveToFirst(); if (c.isNull(0)) null else c.getBlob(0)
        }
}
