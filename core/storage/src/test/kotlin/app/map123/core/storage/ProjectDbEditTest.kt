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
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

/** Edit operations added for collection (C-06) and the clean export copy (E-01). */
@RunWith(RobolectricTestRunner::class)
class ProjectDbEditTest {
    private lateinit var root: File
    private var now = 1_764_300_000_000L
    private lateinit var store: ProjectStore
    private lateinit var p: ProjectDb

    @Before fun setUp() {
        root = Files.createTempDirectory("projects").toFile()
        store = ProjectStore(root, "device-A") { now++ }
        p = store.create("P")
    }

    @After fun tearDown() {
        p.close()
        root.deleteRecursively()
    }

    private fun v(lat: Double, lon: Double, epochs: Int? = null) = Vertex(
        meta = SyncMeta("ignored", 0, 0, "x"), featureUuid = "ignored", seq = -1, lat = lat, lon = lon,
        ellipsoidHeight = 700.0, geoidSeparation = 25.0, orthoHeight = 675.0, heightSource = HeightSource.RECEIVER,
        speed = null, bearing = null, time = now, startTime = null, accuracyH = 0.01, accuracyV = 0.02,
        fixQuality = FixQuality.RTK_FIX, antennaHeight = 1.8, satellites = 20, hdop = 0.7, pdop = 1.2,
        source = CoordinateSource.GNSS, averagedEpochs = epochs,
    )

    private fun geom(table: String, uuid: String): List<LatLon>? =
        p.db.rawQuery("SELECT geom FROM \"$table\" WHERE uuid = ?", arrayOf(uuid)).use { c ->
            c.moveToFirst(); if (c.isNull(0)) null else GpkgGeometry.decode(c.getBlob(0))!!.second
        }

    @Test fun averagedEpochsRoundTrip() {
        val layer = p.addLayer("Patok", GeometryType.POINT, 0)
        val f = p.newFeature(layer.meta.uuid)
        p.appendVertex(layer.meta.uuid, f.meta.uuid, v(-6.9, 107.6, epochs = 30))
        assertEquals(30, p.vertices(f.meta.uuid).single().averagedEpochs)
    }

    @Test fun insertVertexAtIndexShiftsOrderAndGeometry() {
        val layer = p.addLayer("Jalan", GeometryType.LINE, 0)
        val f = p.newFeature(layer.meta.uuid)
        val a = p.appendVertex(layer.meta.uuid, f.meta.uuid, v(0.0, 0.0))
        val b = p.appendVertex(layer.meta.uuid, f.meta.uuid, v(0.0, 2.0))
        p.deleteVertex(layer.meta.uuid, f.meta.uuid, b.meta.uuid)
        p.appendVertex(layer.meta.uuid, f.meta.uuid, v(0.0, 3.0))
        val mid = p.insertVertex(layer.meta.uuid, f.meta.uuid, 1, v(0.0, 1.0))
        assertEquals(listOf(0.0, 1.0, 3.0), p.vertices(f.meta.uuid).map { it.lon })
        assertEquals(listOf(0.0, 1.0, 3.0), geom("Jalan", f.meta.uuid)!!.map { it.lon })
        // A restored vertex returns to the slot it had among the vertices that existed when it was deleted
        // (right after 0.0); seqs never clash.
        p.restoreVertex(layer.meta.uuid, f.meta.uuid, b.meta.uuid)
        assertEquals(listOf(0.0, 2.0, 1.0, 3.0), p.vertices(f.meta.uuid).map { it.lon })
        assertEquals(4, p.vertices(f.meta.uuid).map { it.seq }.toSet().size)
        p.deleteVertex(layer.meta.uuid, f.meta.uuid, b.meta.uuid)
        // Insert at the front and at the end.
        p.insertVertex(layer.meta.uuid, f.meta.uuid, 0, v(0.0, -1.0))
        p.insertVertex(layer.meta.uuid, f.meta.uuid, 4, v(0.0, 4.0))
        assertEquals(listOf(-1.0, 0.0, 1.0, 3.0, 4.0), geom("Jalan", f.meta.uuid)!!.map { it.lon })
        assertEquals(a.meta.uuid, p.vertices(f.meta.uuid)[1].meta.uuid)
        assertEquals(mid.meta.uuid, p.vertices(f.meta.uuid)[2].meta.uuid)
        assertThrows(IllegalArgumentException::class.java) { p.insertVertex(layer.meta.uuid, f.meta.uuid, 9, v(0.0, 9.0)) }
    }

    @Test fun updateVertexKeepsIdentityAndRewritesGeometry() {
        val layer = p.addLayer("Patok", GeometryType.POINT, 0)
        val f = p.newFeature(layer.meta.uuid)
        val stored = p.appendVertex(layer.meta.uuid, f.meta.uuid, v(-6.9, 107.6))
        val moved = v(-6.95, 107.65).copy(source = CoordinateSource.MANUAL, fixQuality = FixQuality.MANUAL)
        val updated = p.updateVertex(layer.meta.uuid, f.meta.uuid, stored.meta.uuid, moved)
        val reloaded = p.vertices(f.meta.uuid).single()
        assertEquals(stored.meta.uuid, reloaded.meta.uuid)
        assertEquals(stored.meta.createdAt, reloaded.meta.createdAt)
        assertTrue(reloaded.meta.updatedAt > stored.meta.updatedAt)
        assertEquals(updated, reloaded)
        assertEquals(CoordinateSource.MANUAL, reloaded.source)
        assertEquals(listOf(LatLon(-6.95, 107.65)), geom("Patok", f.meta.uuid))
        val other = p.newFeature(layer.meta.uuid)
        assertThrows(IllegalArgumentException::class.java) { p.updateVertex(layer.meta.uuid, other.meta.uuid, stored.meta.uuid, moved) }
    }

    @Test fun restoreFeatureUndoesDelete() {
        val layer = p.addLayer("Patok", GeometryType.POINT, 0)
        val f = p.newFeature(layer.meta.uuid, "P1")
        p.appendVertex(layer.meta.uuid, f.meta.uuid, v(-6.9, 107.6))
        p.deleteFeature(layer.meta.uuid, f.meta.uuid)
        assertTrue(p.features(layer.meta.uuid).isEmpty())
        p.restoreFeature(layer.meta.uuid, f.meta.uuid)
        assertEquals("P1", p.features(layer.meta.uuid).single().name)
        assertEquals(1, p.features(layer.meta.uuid).single().vertices.size)
    }

    @Test fun cleanCopyDropsDeletedRowsAndUnchosenLayers() {
        val patok = p.addLayer("Patok", GeometryType.POINT, 0)
        val kode = p.addField(patok.meta.uuid, "Kode", AttributeType.TEXT)
        val keep = p.newFeature(patok.meta.uuid, "keep")
        p.appendVertex(patok.meta.uuid, keep.meta.uuid, v(-6.9, 107.6))
        p.setAttribute(patok.meta.uuid, keep.meta.uuid, kode.meta.uuid, "A")
        val gone = p.newFeature(patok.meta.uuid, "gone")
        p.appendVertex(patok.meta.uuid, gone.meta.uuid, v(-6.8, 107.6))
        p.setAttribute(patok.meta.uuid, gone.meta.uuid, kode.meta.uuid, "B")
        p.deleteFeature(patok.meta.uuid, gone.meta.uuid)
        val jalan = p.addLayer("Jalan", GeometryType.LINE, 0)
        p.newFeature(jalan.meta.uuid).let { f -> p.appendVertex(jalan.meta.uuid, f.meta.uuid, v(0.0, 0.0)) }
        val dropped = p.addLayer("Dihapus", GeometryType.POLYGON, 0)
        p.deleteLayer(dropped.meta.uuid)
        val t = p.startTrack("T", 0)
        p.appendTrackVertex(t.meta.uuid, v(0.0, 0.0))

        val out = File(root, "clean.gpkg")
        p.writeCleanCopy(out, layerUuids = setOf(patok.meta.uuid, dropped.meta.uuid), includeTracks = false)
        // the live project is untouched
        assertEquals(2, p.layers().size)
        assertEquals(1, p.tracks().size)

        SQLiteDatabase.openDatabase(out.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            fun count(sql: String) = db.rawQuery(sql, null).use { it.moveToFirst(); it.getInt(0) }
            assertEquals(listOf("Patok"), db.rawQuery("SELECT table_name FROM m123_layers", null).use { c ->
                generateSequence { if (c.moveToNext()) c.getString(0) else null }.toList()
            })
            assertEquals(0, count("SELECT COUNT(*) FROM gpkg_contents WHERE table_name IN ('Jalan', 'Dihapus')"))
            assertEquals(0, count("SELECT COUNT(*) FROM sqlite_master WHERE name IN ('Jalan', 'Dihapus')"))
            assertEquals(1, count("SELECT COUNT(*) FROM Patok"))
            assertEquals(1, count("SELECT COUNT(*) FROM m123_vertices"))
            assertEquals(1, count("SELECT COUNT(*) FROM m123_attribute_values"))
            assertEquals(0, count("SELECT COUNT(*) FROM tracks"))
            db.rawQuery("PRAGMA journal_mode", null).use { it.moveToFirst(); assertEquals("delete", it.getString(0)) }
        }
        assertTrue(!File(out.path + "-wal").exists())
    }

    @Test fun migratesVersion1() {
        val uuid = p.project.meta.uuid
        p.db.execSQL("ALTER TABLE m123_vertices DROP COLUMN averaged_epochs")
        p.db.execSQL("DROP TABLE m123_project_attributes")
        p.db.execSQL("DELETE FROM gpkg_contents WHERE table_name = 'm123_project_attributes'")
        p.db.execSQL("DROP TABLE m123_photos")
        p.db.execSQL("DELETE FROM gpkg_geometry_columns WHERE table_name = 'm123_photos'")
        p.db.execSQL("DELETE FROM gpkg_contents WHERE table_name = 'm123_photos'")
        p.db.execSQL("UPDATE m123_project SET schema_version = 1")
        p.close()
        p = store.open(uuid)
        assertEquals(SCHEMA_VERSION, p.schemaVersion)
        val layer = p.addLayer("Patok", GeometryType.POINT, 0)
        val f = p.newFeature(layer.meta.uuid)
        p.appendVertex(layer.meta.uuid, f.meta.uuid, v(-6.9, 107.6, epochs = 5))
        assertEquals(5, p.vertices(f.meta.uuid).single().averagedEpochs)
    }
}
